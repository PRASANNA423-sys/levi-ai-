package com.example.voice

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import java.util.Locale

data class WakeMatchResult(
    val matchedWakePhrase: Boolean,
    val commandText: String
)

object WakePhraseMath {
    fun extractCommandAfterWakePhrase(
        rawTranscript: String,
        wakePhrase: String = "Hey Levi"
    ): WakeMatchResult {
        val cleaned = rawTranscript.trim()
        if (cleaned.isEmpty()) return WakeMatchResult(false, "")

        val candidates = buildList {
            val custom = wakePhrase.trim()
            if (custom.isNotEmpty()) add(custom)
            add("hey levi")
            add("hi levi")
            add("ok levi")
            add("okay levi")
            add("levi")
        }.distinctBy { it.lowercase(Locale.US) }

        val lower = cleaned.lowercase(Locale.US)
        for (phrase in candidates) {
            val pLower = phrase.lowercase(Locale.US)
            val idx = lower.indexOf(pLower)
            if (idx >= 0) {
                // Ensure boundary before wake phrase so words like "alleviate" don't falsely trigger "levi"
                val beforeOk = idx == 0 || !lower[idx - 1].isLetterOrDigit()
                val afterIdx = idx + phrase.length
                val afterOk = afterIdx >= lower.length || !lower[afterIdx].isLetterOrDigit()
                if (beforeOk && afterOk) {
                    val remainder = cleaned.substring(afterIdx)
                        .trimStart(',', '.', '!', '?', ':', ' ')
                        .trim()
                    return WakeMatchResult(matchedWakePhrase = true, commandText = remainder)
                }
            }
        }
        return WakeMatchResult(matchedWakePhrase = false, commandText = cleaned)
    }
}

object SystemAssistantHelper {
    private const val TAG = "SystemAssistantHelper"
    private const val PREFS_NAME = "levi_system_assistant_prefs"
    private const val KEY_SETUP_DONE = "initial_setup_done"
    private const val KEY_BG_WAKE_ENABLED = "background_wake_enabled"
    private const val KEY_BLIND_ASSIST_ENABLED = "blind_assist_enabled"
    private const val KEY_BLIND_DUAL_CAMERA = "blind_assist_dual_camera"
    private const val KEY_WAKE_PHRASE = "wake_phrase"
    private const val KEY_ACTIVE_UID = "active_user_id"
    private const val KEY_SAF_FOLDERS = "saf_folder_uris"

    fun requiredCorePermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.CAMERA)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    fun hasMicPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun hasAnswerCallsPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasPostNotificationsPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun hasAllCorePermissions(context: Context): Boolean =
        hasMicPermission(context) &&
            hasCameraPermission(context) &&
            ContactLookupHelper.hasContactsPermission(context) &&
            ContactLookupHelper.hasCallPhonePermission(context) &&
            hasAnswerCallsPermission(context) &&
            hasPostNotificationsPermission(context)

    fun isDefaultAssistant(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, "assistant")
        }.getOrNull().orEmpty()
        return flat.contains(context.packageName, ignoreCase = true)
    }

    fun createDefaultAssistantIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java)
            if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
            }
        }
        return Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
    }

    fun isAccessibilityTouchEnabled(context: Context): Boolean {
        if (LeviAccessibilityService.isConnected.value) return true
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                ?: return false
            val expected = ComponentName(context, LeviAccessibilityService::class.java).flattenToString()
            val enabledList = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            if (enabledList.any { it.resolveInfo?.serviceInfo?.let { si -> ComponentName(si.packageName, si.name).flattenToString() == expected || si.packageName == context.packageName } == true }) {
                return true
            }
            val setting = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            setting.contains(expected, ignoreCase = true) ||
                setting.contains("${context.packageName}/.voice.LeviAccessibilityService", ignoreCase = true)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to inspect accessibility state: ${e.message}")
            false
        }
    }

    fun openAccessibilitySettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening Accessibility Settings", e)
            false
        }
    }

    fun isInitialSetupCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SETUP_DONE, false)

    fun markInitialSetupCompleted(context: Context, completed: Boolean = true) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SETUP_DONE, completed)
            .apply()
    }

    fun isBackgroundWakeEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BG_WAKE_ENABLED, false)

    fun setBackgroundWakeEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BG_WAKE_ENABLED, enabled)
            .apply()
    }

    fun isBlindAssistEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BLIND_ASSIST_ENABLED, true)

    fun setBlindAssistEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BLIND_ASSIST_ENABLED, enabled)
            .apply()
    }

    fun isBlindDualCameraEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BLIND_DUAL_CAMERA, false)

    fun setBlindDualCameraEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BLIND_DUAL_CAMERA, enabled)
            .apply()
    }

    fun getFileSearchFolderUris(context: Context): Set<String> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_SAF_FOLDERS, emptySet())
            ?.toSet()
            ?: emptySet()

    fun addFileSearchFolderUri(context: Context, uriString: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = (prefs.getStringSet(KEY_SAF_FOLDERS, emptySet()) ?: emptySet()).toMutableSet()
        updated.add(uriString)
        prefs.edit().putStringSet(KEY_SAF_FOLDERS, updated).apply()
    }

    fun clearFileSearchFolders(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SAF_FOLDERS)
            .apply()
    }

    fun saveRuntimeContext(context: Context, userId: String, wakePhrase: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_UID, userId)
            .putString(KEY_WAKE_PHRASE, wakePhrase.ifBlank { "Hey Levi" })
            .apply()
    }

    fun getSavedWakePhrase(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_WAKE_PHRASE, "Hey Levi") ?: "Hey Levi"

    fun getSavedUserId(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_UID, "") ?: ""
}
