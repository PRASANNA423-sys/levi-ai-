package com.example.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ApiKeyStatus(
    val hasCustomKey: Boolean = false,
    val maskedKey: String = "",
    val isVerifying: Boolean = false,
    val verificationNote: String = ""
)

class UserApiKeyStore(context: Context, private val userId: String) {
    private val appCtx = context.applicationContext
    private val prefs = appCtx.getSharedPreferences("levi_ai_keys_$userId", Context.MODE_PRIVATE)
    private val sharedPrefs = appCtx.getSharedPreferences(SHARED_PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<ApiKeyStatus> = _status.asStateFlow()

    fun getApiKey(): String? {
        val perUser = prefs.getString(KEY_GEMINI, null)?.trim()?.takeIf { it.isNotEmpty() }
        if (perUser != null) return perUser
        return sharedPrefs.getString(KEY_GEMINI_GLOBAL, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun saveApiKey(rawKey: String, verificationNote: String = "") {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            clearApiKey()
            return
        }
        prefs.edit().putString(KEY_GEMINI, clean).commit()
        sharedPrefs.edit().putString(KEY_GEMINI_GLOBAL, clean).commit()
        _status.value = loadStatus(verificationNote = verificationNote)
    }

    fun setVerifying(verifying: Boolean, note: String = "") {
        _status.value = _status.value.copy(
            isVerifying = verifying,
            verificationNote = note.ifBlank { _status.value.verificationNote }
        )
    }

    fun updateVerificationNote(note: String) {
        _status.value = loadStatus(verificationNote = note)
    }

    fun clearApiKey() {
        prefs.edit().remove(KEY_GEMINI).commit()
        sharedPrefs.edit().remove(KEY_GEMINI_GLOBAL).commit()
        _status.value = ApiKeyStatus()
    }

    private fun loadStatus(verificationNote: String = ""): ApiKeyStatus {
        val current = getApiKey() ?: return ApiKeyStatus()
        val masked = if (current.length <= 10) {
            "••••${current.takeLast(4)}"
        } else {
            "${current.take(6)}••••${current.takeLast(4)}"
        }
        return ApiKeyStatus(
            hasCustomKey = true,
            maskedKey = masked,
            isVerifying = false,
            verificationNote = verificationNote.ifBlank { "Active on gemini-4-hydrogen (all features)" }
        )
    }

    companion object {
        private const val KEY_GEMINI = "custom_gemini_api_key"
        private const val SHARED_PREFS_NAME = "levi_ai_global_key_store"
        private const val KEY_GEMINI_GLOBAL = "global_gemini_api_key"

        /**
         * Shared resolver for background services (`LeviBackgroundVoiceService`,
         * `LeviBlindAssistService`, and `LeviAssistActivity`) so an activated
         * Gemini Hydrogen API key works everywhere immediately without auth timing gaps.
         */
        fun getActiveDeviceKey(context: Context, userId: String? = null): String? {
            val appCtx = context.applicationContext
            val uid = userId?.trim().orEmpty()
            if (uid.isNotBlank()) {
                val perUser = appCtx.getSharedPreferences("levi_ai_keys_$uid", Context.MODE_PRIVATE)
                    .getString(KEY_GEMINI, null)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                if (perUser != null) return perUser
            }
            return appCtx.getSharedPreferences(SHARED_PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_GEMINI_GLOBAL, null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }
    }
}
