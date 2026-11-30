package com.example.voice

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.KeyEvent

enum class MusicProvider(
    val label: String,
    val packages: List<String>,
    val webSearchBase: String,
    val webHomeUrl: String
) {
    SPOTIFY(
        label = "Spotify",
        packages = listOf("com.spotify.music"),
        webSearchBase = "https://open.spotify.com/search/",
        webHomeUrl = "https://open.spotify.com"
    ),
    AMAZON_MUSIC(
        label = "Amazon Music",
        packages = listOf("com.amazon.mp3"),
        webSearchBase = "https://music.amazon.com/search/",
        webHomeUrl = "https://music.amazon.com"
    ),
    ANY(
        label = "Music",
        packages = listOf("com.spotify.music", "com.amazon.mp3"),
        webSearchBase = "https://open.spotify.com/search/",
        webHomeUrl = "https://open.spotify.com"
    )
}

enum class MusicPlaybackAction(val label: String) {
    PLAY_PAUSE("Play / Pause"),
    PAUSE("Pause"),
    RESUME("Resume"),
    NEXT("Next Track"),
    PREVIOUS("Previous Track"),
    STOP("Stop Music")
}

data class AutomationExecResult(
    val launchedSystemIntent: Boolean,
    val summary: String,
    val requiresContactsPermission: Boolean = false,
    val ambiguousContacts: List<ContactMatch> = emptyList(),
    val resolvedContactName: String? = null
)

object SystemAutomationExecutor {
    private const val TAG = "SystemAutomation"

    fun vibratePulse(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(45L)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration unavailable: ${e.message}")
        }
    }

    fun setAlarm(context: Context, hour: Int, minute: Int, label: String): AutomationExecResult {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, safeHour)
            putExtra(AlarmClock.EXTRA_MINUTES, safeMinute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = true,
                summary = String.format("Alarm set for %02d:%02d (%s)", safeHour, safeMinute, label)
            )
        } catch (_: ActivityNotFoundException) {
            AutomationExecResult(
                launchedSystemIntent = false,
                summary = String.format("No Clock app found to set alarm for %02d:%02d (%s).", safeHour, safeMinute, label)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set alarm", e)
            AutomationExecResult(false, "Could not launch system alarm: ${e.localizedMessage}")
        }
    }

    fun setTimer(context: Context, seconds: Int, label: String): AutomationExecResult {
        val safeSeconds = seconds.coerceIn(5, 86400)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSeconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label.take(60))
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val formatted = if (safeSeconds >= 60) {
            "${safeSeconds / 60}m ${safeSeconds % 60}s"
        } else {
            "${safeSeconds}s"
        }
        return try {
            context.startActivity(intent)
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = true,
                summary = "Timer started for $formatted ($label)"
            )
        } catch (_: ActivityNotFoundException) {
            AutomationExecResult(
                launchedSystemIntent = false,
                summary = "No Clock app found to start timer for $formatted ($label)."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start timer", e)
            AutomationExecResult(false, "Could not start timer: ${e.localizedMessage}")
        }
    }

    /**
     * Resolves contact names from Android Contacts when needed and initiates a phone call
     * (via ACTION_CALL when CALL_PHONE is granted, or pre-filled ACTION_DIAL otherwise).
     */
    fun dialPhone(
        context: Context,
        phoneOrQuery: String,
        contactLabel: String,
        preferDirectCall: Boolean = true
    ): AutomationExecResult {
        var resolvedNumber = ContactPhoneMath.normalizeDialNumber(phoneOrQuery)
        var resolvedName = contactLabel.trim().ifBlank { "Phone" }

        if (resolvedNumber.isBlank()) {
            val lookupName = contactLabel.trim()
            if (lookupName.isNotBlank() && !lookupName.equals("Phone", ignoreCase = true) && !lookupName.equals("Phone Call", ignoreCase = true)) {
                if (!ContactLookupHelper.hasContactsPermission(context)) {
                    return AutomationExecResult(
                        launchedSystemIntent = false,
                        summary = "Grant Contacts permission so Levi can look up \"$lookupName\" and place the call.",
                        requiresContactsPermission = true
                    )
                }
                val matches = ContactLookupHelper.findMatchingContacts(context, lookupName)
                if (matches.isEmpty()) {
                    return AutomationExecResult(
                        launchedSystemIntent = false,
                        summary = "I couldn't find \"$lookupName\" in your phone or Google/Gmail contacts."
                    )
                }
                val callableMatches = matches.filter { it.phoneNumber.isNotBlank() }
                if (callableMatches.isEmpty()) {
                    val emailContact = matches.first()
                    return AutomationExecResult(
                        launchedSystemIntent = false,
                        summary = "Found ${emailContact.displayName} in Gmail (${emailContact.emailAddress}), but they don't have a phone number saved."
                    )
                }
                if (callableMatches.size > 1 && callableMatches.first().score < 100) {
                    return AutomationExecResult(
                        launchedSystemIntent = false,
                        summary = "Found ${callableMatches.size} contacts matching \"$lookupName\". Tap who you want to call.",
                        ambiguousContacts = callableMatches
                    )
                }
                val chosen = callableMatches.first()
                resolvedNumber = chosen.phoneNumber
                resolvedName = chosen.displayName
            }
        }

        if (resolvedNumber.isBlank()) {
            return try {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                vibratePulse(context)
                AutomationExecResult(
                    launchedSystemIntent = true,
                    summary = "Opened Phone dialer — say or pick a contact name to call"
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open dialer", e)
                AutomationExecResult(false, "Unable to open Phone dialer on this device.")
            }
        }

        val uri = Uri.parse("tel:$resolvedNumber")
        if (preferDirectCall && ContactLookupHelper.hasCallPhonePermission(context)) {
            try {
                val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(callIntent)
                vibratePulse(context)
                return AutomationExecResult(
                    launchedSystemIntent = true,
                    summary = "Calling $resolvedName ($resolvedNumber)",
                    resolvedContactName = resolvedName
                )
            } catch (se: SecurityException) {
                Log.w(TAG, "CALL_PHONE rejected at runtime; falling back to ACTION_DIAL", se)
            } catch (e: Exception) {
                Log.w(TAG, "ACTION_CALL failed; falling back to ACTION_DIAL: ${e.message}")
            }
        }

        return try {
            val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = true,
                summary = "Opened dialer with $resolvedName ($resolvedNumber) — tap Call, or allow Phone permission for direct calling",
                resolvedContactName = resolvedName
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open dialer", e)
            AutomationExecResult(false, "Unable to open Phone dialer on this device.")
        }
    }

    /**
     * Opens a specific contact's WhatsApp chat directly using Android Contacts + official WhatsApp deep link.
     */
    fun openWhatsAppChat(
        context: Context,
        recipientQuery: String? = null,
        explicitPhone: String? = null,
        message: String? = null
    ): AutomationExecResult {
        var waDigits = explicitPhone?.let { ContactPhoneMath.toWhatsAppDigits(it) }.orEmpty()
        var resolvedName = recipientQuery?.trim().orEmpty()

        if (waDigits.isBlank() && resolvedName.isNotBlank()) {
            if (!ContactLookupHelper.hasContactsPermission(context)) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Grant Contacts permission so Levi can open your WhatsApp chat with \"$resolvedName\".",
                    requiresContactsPermission = true
                )
            }
            val matches = ContactLookupHelper.findMatchingContacts(context, resolvedName)
            if (matches.isEmpty()) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "I couldn't find \"$resolvedName\" in your phone or Google/Gmail contacts."
                )
            }
            val phoneMatches = matches.filter { it.whatsappDigits.isNotBlank() }
            if (phoneMatches.isEmpty()) {
                val gmailMatch = matches.first()
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Found ${gmailMatch.displayName} in Gmail (${gmailMatch.emailAddress}), but WhatsApp needs a saved phone number."
                )
            }
            if (phoneMatches.size > 1 && phoneMatches.first().score < 100) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Found ${phoneMatches.size} contacts matching \"$resolvedName\". Tap who to message on WhatsApp.",
                    ambiguousContacts = phoneMatches
                )
            }
            val chosen = phoneMatches.first()
            waDigits = chosen.whatsappDigits
            resolvedName = chosen.displayName
        }

        val encodedMsg = message?.trim()?.takeIf { it.isNotEmpty() }?.let { Uri.encode(it) }
        val targetUrl = when {
            waDigits.isNotBlank() && encodedMsg != null ->
                "https://api.whatsapp.com/send?phone=$waDigits&text=$encodedMsg"
            waDigits.isNotBlank() ->
                "https://api.whatsapp.com/send?phone=$waDigits"
            encodedMsg != null ->
                "https://api.whatsapp.com/send?text=$encodedMsg"
            else -> null
        }

        if (targetUrl == null) {
            return openPackageCandidates(
                context,
                listOf("com.whatsapp", "com.whatsapp.w4b"),
                "https://www.whatsapp.com",
                "WhatsApp"
            )
        }

        val preferredPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

        return try {
            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                if (preferredPkg != null) setPackage(preferredPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(waIntent)
            vibratePulse(context)
            val summary = when {
                resolvedName.isNotBlank() && !message.isNullOrBlank() ->
                    "Opened WhatsApp chat with $resolvedName — message ready: \"${message.trim()}\""
                resolvedName.isNotBlank() ->
                    "Opened WhatsApp chat with $resolvedName"
                !message.isNullOrBlank() ->
                    "Opened WhatsApp compose — pick a chat to send \"${message.trim()}\""
                else -> "Opened WhatsApp"
            }
            AutomationExecResult(
                launchedSystemIntent = true,
                summary = summary,
                resolvedContactName = resolvedName.ifBlank { null }
            )
        } catch (_: Exception) {
            try {
                val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
                vibratePulse(context)
                AutomationExecResult(
                    launchedSystemIntent = true,
                    summary = "Opened WhatsApp chat${if (resolvedName.isNotBlank()) " with $resolvedName" else ""}",
                    resolvedContactName = resolvedName.ifBlank { null }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open WhatsApp chat", e)
                AutomationExecResult(false, "Unable to open WhatsApp on this device.")
            }
        }
    }

    /**
     * Play- & Meta-Policy compliant app launcher using official Android Intents / URLs.
     * Supports WhatsApp (including specific contact chat + prefilled message), Instagram, Facebook, Messenger, YouTube, Maps, Spotify, Messages, Camera, Settings, Chrome, and URLs.
     */
    fun openAppOrUrl(
        context: Context,
        target: String,
        prefillMessage: String? = null,
        recipientQuery: String? = null,
        explicitPhone: String? = null
    ): AutomationExecResult {
        val lower = target.trim().lowercase()

        if (!lower.startsWith("http") && (lower == "camera" || lower.contains("camera"))) {
            return try {
                val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(camIntent)
                vibratePulse(context)
                AutomationExecResult(true, "Opened Camera")
            } catch (_: Exception) {
                try {
                    val fallbackCam = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallbackCam)
                    vibratePulse(context)
                    AutomationExecResult(true, "Opened Camera")
                } catch (_: Exception) {
                    AutomationExecResult(false, "Unable to open Camera on this device.")
                }
            }
        }

        if (!lower.startsWith("http") && (lower == "settings" || lower.contains("settings"))) {
            return try {
                val action = if (lower.contains("wifi")) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_SETTINGS
                val settingsIntent = Intent(action).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(settingsIntent)
                vibratePulse(context)
                AutomationExecResult(true, "Opened Settings")
            } catch (e: Exception) {
                AutomationExecResult(false, "Unable to open Settings.")
            }
        }

        if (lower.contains("whatsapp") &&
            (!recipientQuery.isNullOrBlank() || !explicitPhone.isNullOrBlank() || !prefillMessage.isNullOrBlank())
        ) {
            return openWhatsAppChat(
                context = context,
                recipientQuery = recipientQuery,
                explicitPhone = explicitPhone,
                message = prefillMessage
            )
        }

        data class AppTarget(val packages: List<String>, val fallbackUrl: String, val label: String)

        val knownApp: AppTarget? = when {
            lower.contains("whatsapp") -> AppTarget(
                listOf("com.whatsapp", "com.whatsapp.w4b"),
                "https://www.whatsapp.com",
                "WhatsApp"
            )
            lower.contains("instagram") -> AppTarget(
                listOf("com.instagram.android"),
                "https://www.instagram.com",
                "Instagram"
            )
            lower.contains("messenger") -> AppTarget(
                listOf("com.facebook.orca"),
                "https://www.messenger.com",
                "Messenger"
            )
            lower.contains("facebook") -> AppTarget(
                listOf("com.facebook.katana"),
                "https://www.facebook.com",
                "Facebook"
            )
            lower.contains("youtube") -> AppTarget(
                listOf("com.google.android.youtube"),
                "https://www.youtube.com",
                "YouTube"
            )
            lower.contains("maps") -> AppTarget(
                listOf("com.google.android.apps.maps"),
                "https://maps.google.com",
                "Google Maps"
            )
            lower.contains("spotify") -> AppTarget(
                listOf("com.spotify.music"),
                "https://open.spotify.com",
                "Spotify"
            )
            lower.contains("amazon music") || lower.contains("amazon mp3") -> AppTarget(
                listOf("com.amazon.mp3"),
                "https://music.amazon.com",
                "Amazon Music"
            )
            lower.contains("chrome") -> AppTarget(
                listOf("com.android.chrome"),
                "https://www.google.com",
                "Chrome"
            )
            lower == "messages" || lower == "sms" -> AppTarget(
                listOf("com.google.android.apps.messaging"),
                "sms:",
                "Messages"
            )
            else -> null
        }

        if (knownApp != null) {
            return openPackageCandidates(context, knownApp.packages, knownApp.fallbackUrl, knownApp.label)
        }

        val cleanTarget = target.trim()
        val normalizedUrl = when {
            cleanTarget.startsWith("http://") || cleanTarget.startsWith("https://") -> cleanTarget
            cleanTarget.contains(".") && !cleanTarget.contains(" ") -> "https://$cleanTarget"
            else -> "https://www.google.com/search?q=${Uri.encode(cleanTarget)}"
        }

        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalizedUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            vibratePulse(context)
            AutomationExecResult(true, "Opened $normalizedUrl")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open target $normalizedUrl", e)
            AutomationExecResult(false, "Unable to open $cleanTarget on this device.")
        }
    }

    private fun openPackageCandidates(
        context: Context,
        packages: List<String>,
        fallbackUrl: String,
        label: String
    ): AutomationExecResult {
        for (pkg in packages) {
            try {
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                    vibratePulse(context)
                    return AutomationExecResult(true, "Opened $label")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Launch failed for $pkg: ${e.message}")
            }
        }

        return try {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            vibratePulse(context)
            AutomationExecResult(true, "$label app not installed — opened web version")
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening fallback $label", e)
            AutomationExecResult(false, "Unable to open $label on this device.")
        }
    }

    fun answerIncomingCall(context: Context): AutomationExecResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return AutomationExecResult(false, "Voice call answering requires Android 8 or newer.")
        }
        if (!SystemAssistantHelper.hasAnswerCallsPermission(context)) {
            return AutomationExecResult(false, "Grant Answer Phone Calls permission in Settings so Levi can pick up calls by voice.")
        }
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return AutomationExecResult(false, "Phone call service unavailable.")
            @Suppress("DEPRECATION")
            tm.acceptRingingCall()
            vibratePulse(context)
            AutomationExecResult(false, "Picked up the incoming call.")
        } catch (se: SecurityException) {
            AutomationExecResult(false, "Phone call answer permission was denied.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed answering incoming call", e)
            AutomationExecResult(false, "No ringing call found or device blocked answering.")
        }
    }

    fun endActiveCall(context: Context): AutomationExecResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return AutomationExecResult(false, "Ending calls by voice requires Android 9 or newer.")
        }
        if (!SystemAssistantHelper.hasAnswerCallsPermission(context)) {
            return AutomationExecResult(false, "Grant Answer Phone Calls permission in Settings so Levi can end calls by voice.")
        }
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return AutomationExecResult(false, "Phone call service unavailable.")
            @Suppress("DEPRECATION")
            val ended = tm.endCall()
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = false,
                summary = if (ended) "Ended the phone call." else "No active call found to end."
            )
        } catch (se: SecurityException) {
            AutomationExecResult(false, "Phone call permission was denied.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed ending call", e)
            AutomationExecResult(false, "Could not end the call: ${e.localizedMessage}")
        }
    }

    fun openPhoneFile(
        context: Context,
        fileUri: Uri,
        mimeType: String,
        fileName: String
    ): AutomationExecResult {
        return try {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(fileUri, mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(viewIntent)
            vibratePulse(context)
            AutomationExecResult(true, "Opened $fileName")
        } catch (_: ActivityNotFoundException) {
            AutomationExecResult(false, "No app installed on this phone can preview $fileName.")
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening file $fileName", e)
            AutomationExecResult(false, "Could not open $fileName: ${e.localizedMessage}")
        }
    }

    fun sendFileToWhatsApp(
        context: Context,
        fileUri: Uri,
        mimeType: String,
        fileName: String,
        recipientQuery: String? = null,
        explicitPhone: String? = null,
        message: String? = null
    ): AutomationExecResult {
        var waDigits = explicitPhone?.let { ContactPhoneMath.toWhatsAppDigits(it) }.orEmpty()
        var resolvedName = recipientQuery?.trim().orEmpty()

        if (waDigits.isBlank() && resolvedName.isNotBlank()) {
            if (!ContactLookupHelper.hasContactsPermission(context)) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Grant Contacts permission so Levi can send $fileName to \"$resolvedName\".",
                    requiresContactsPermission = true
                )
            }
            val matches = ContactLookupHelper.findMatchingContacts(context, resolvedName)
                .filter { it.whatsappDigits.isNotBlank() }
            if (matches.isEmpty()) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "I couldn't find \"$resolvedName\" with a phone number in your phone or Google contacts."
                )
            }
            if (matches.size > 1 && matches.first().score < 100) {
                return AutomationExecResult(
                    launchedSystemIntent = false,
                    summary = "Found ${matches.size} contacts matching \"$resolvedName\". Pick who to send $fileName to.",
                    ambiguousContacts = matches
                )
            }
            val chosen = matches.first()
            waDigits = chosen.whatsappDigits
            resolvedName = chosen.displayName
        }

        val preferredPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

        return try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType.ifBlank { "*/*" }
                putExtra(Intent.EXTRA_STREAM, fileUri)
                if (!message.isNullOrBlank()) {
                    putExtra(Intent.EXTRA_TEXT, message.trim())
                }
                if (waDigits.isNotBlank()) {
                    putExtra("jid", "$waDigits@s.whatsapp.net")
                }
                if (preferredPkg != null) {
                    setPackage(preferredPkg)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(sendIntent)
            vibratePulse(context)
            val summary = when {
                resolvedName.isNotBlank() && !message.isNullOrBlank() ->
                    "Opened WhatsApp with $fileName and text for $resolvedName — tap Send."
                resolvedName.isNotBlank() ->
                    "Opened WhatsApp for $resolvedName with $fileName attached — tap Send."
                else ->
                    "Opened WhatsApp with $fileName attached — pick a chat and tap Send."
            }
            AutomationExecResult(true, summary, resolvedContactName = resolvedName.ifBlank { null })
        } catch (e: Exception) {
            Log.e(TAG, "WhatsApp file send failed, trying system sharesheet", e)
            try {
                val chooser = Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = mimeType.ifBlank { "*/*" }
                        putExtra(Intent.EXTRA_STREAM, fileUri)
                        if (!message.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, message.trim())
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Send $fileName"
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(chooser)
                AutomationExecResult(true, "Opened share sheet with $fileName.")
            } catch (ex: Exception) {
                AutomationExecResult(false, "Could not share $fileName: ${ex.localizedMessage}")
            }
        }
    }

    fun playMusic(
        context: Context,
        provider: MusicProvider,
        searchQuery: String,
        songTitle: String? = null,
        artist: String? = null
    ): AutomationExecResult {
        val cleanQuery = searchQuery.trim().ifBlank { songTitle?.trim().orEmpty() }.ifBlank { "top hits" }
        val installedPkg = provider.packages.firstOrNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

        val resolvedProvider = when {
            installedPkg == "com.amazon.mp3" -> MusicProvider.AMAZON_MUSIC
            installedPkg == "com.spotify.music" -> MusicProvider.SPOTIFY
            provider != MusicProvider.ANY -> provider
            else -> MusicProvider.SPOTIFY
        }

        // 1. Official Android voice-search playback intent (auto-plays top match in Spotify & Amazon Music)
        if (installedPkg != null) {
            try {
                val playIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                    setPackage(installedPkg)
                    putExtra(SearchManager.QUERY, cleanQuery)
                    putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio")
                    if (!songTitle.isNullOrBlank()) {
                        putExtra(MediaStore.EXTRA_MEDIA_TITLE, songTitle.trim())
                    }
                    if (!artist.isNullOrBlank()) {
                        putExtra(MediaStore.EXTRA_MEDIA_ARTIST, artist.trim())
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(playIntent)
                vibratePulse(context)
                val trackLabel = listOfNotNull(
                    songTitle?.takeIf { it.isNotBlank() },
                    artist?.takeIf { it.isNotBlank() }
                ).joinToString(" by ").ifBlank { cleanQuery }
                return AutomationExecResult(
                    launchedSystemIntent = true,
                    summary = "Playing \"$trackLabel\" on ${resolvedProvider.label}"
                )
            } catch (e: Exception) {
                Log.w(TAG, "Targeted MEDIA_PLAY_FROM_SEARCH failed for $installedPkg: ${e.message}")
            }

            // 2. Spotify URI deep link if Spotify search-play action wasn't exposed on older build
            if (resolvedProvider == MusicProvider.SPOTIFY) {
                try {
                    val uriIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("spotify:search:${Uri.encode(cleanQuery)}")
                    ).apply {
                        setPackage("com.spotify.music")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(uriIntent)
                    vibratePulse(context)
                    return AutomationExecResult(
                        launchedSystemIntent = true,
                        summary = "Opened Spotify for \"$cleanQuery\""
                    )
                } catch (_: Exception) {
                }
            }

            // 3. Fallback to launching the installed music app directly
            openPackageCandidates(
                context = context,
                packages = listOf(installedPkg),
                fallbackUrl = resolvedProvider.webSearchBase + Uri.encode(cleanQuery),
                label = resolvedProvider.label
            ).also {
                if (it.launchedSystemIntent) {
                    return AutomationExecResult(
                        launchedSystemIntent = true,
                        summary = "Opened ${resolvedProvider.label} for \"$cleanQuery\""
                    )
                }
            }
        }

        // 4. System-wide MEDIA_PLAY_FROM_SEARCH or web player fallback when app isn't installed
        return try {
            val webUrl = resolvedProvider.webSearchBase + Uri.encode(cleanQuery)
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(webUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = true,
                summary = "${resolvedProvider.label} app not installed — opened ${resolvedProvider.label} web search for \"$cleanQuery\""
            )
        } catch (e: Exception) {
            Log.e(TAG, "Music playback launch failed", e)
            AutomationExecResult(false, "Unable to open ${resolvedProvider.label} on this device.")
        }
    }

    fun controlMusicPlayback(
        context: Context,
        action: MusicPlaybackAction
    ): AutomationExecResult {
        val keyCode = when (action) {
            MusicPlaybackAction.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MusicPlaybackAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MusicPlaybackAction.RESUME -> KeyEvent.KEYCODE_MEDIA_PLAY
            MusicPlaybackAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MusicPlaybackAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            MusicPlaybackAction.STOP -> KeyEvent.KEYCODE_MEDIA_STOP
        }
        return try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return AutomationExecResult(false, "Audio service unavailable on this device.")
            val down = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val up = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            audioManager.dispatchMediaKeyEvent(down)
            audioManager.dispatchMediaKeyEvent(up)
            vibratePulse(context)
            AutomationExecResult(
                launchedSystemIntent = false,
                summary = "Sent ${action.label} command to your active music player."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed dispatching media key $action", e)
            AutomationExecResult(false, "Could not control active music playback.")
        }
    }

    fun openNotificationAccessSettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not open Notification Access settings", e)
            false
        }
    }
}
