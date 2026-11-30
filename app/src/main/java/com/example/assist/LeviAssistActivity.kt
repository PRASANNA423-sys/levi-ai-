package com.example.assist

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.MainActivity
import com.example.ai.DailyRoutineVoiceAction
import com.example.ai.LeviAiService
import com.example.ai.LeviCommandIntent
import com.example.ai.UserApiKeyStore
import com.example.firebase.configureAppCheck
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassPill
import com.example.ui.theme.LeviAiTheme
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.PlatinumText
import com.example.ui.theme.SilverText
import com.example.ui.theme.TitaniumWhite
import com.example.voice.ContactMatch
import com.example.voice.DailyRoutineScheduler
import com.example.voice.DailyScheduleItem
import com.example.voice.DailyScheduleKind
import com.example.voice.DailyScheduleMath
import com.example.voice.DailyScheduleStore
import com.example.voice.FoundPhoneFile
import com.example.voice.LeviAccessibilityService
import com.example.voice.LeviBackgroundVoiceService
import com.example.voice.LeviBlindAssistService
import com.example.voice.LeviNotificationListenerService
import com.example.voice.MealAnchor
import com.example.voice.PhoneFileSearchHelper
import com.example.voice.ProductCameraCaptureHelper
import com.example.voice.RealTimeVoiceEngine
import com.example.voice.SystemAssistantHelper
import com.example.voice.SystemAutomationExecutor
import com.example.voice.TouchActionType
import com.example.voice.VoicePrintManager
import java.util.UUID
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Floating translucent overlay assistant triggered by Android's System Assistant gesture,
 * hardware button, or LeviBackgroundVoiceService without opening the main Levi AI screen.
 * Supports screen wake + Android Keyguard Fingerprint/PIN prompt handoff when locked.
 */
class LeviAssistActivity : ComponentActivity() {

    companion object {
        const val EXTRA_PENDING_COMMAND = "extra_pending_command"
        const val EXTRA_START_LISTENING = "extra_start_listening"
        const val EXTRA_FROM_WAKE = "extra_from_wake"
    }

    private var pendingCommandExtra by mutableStateOf<String?>(null)
    private var startListeningExtra by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        readExtras(intent)

        setContent {
            LeviAiTheme {
                LeviAssistOverlayScreen(
                    activity = this,
                    initialPendingCommand = pendingCommandExtra,
                    initialStartListening = startListeningExtra,
                    onConsumeInitialCommand = { pendingCommandExtra = null },
                    onDismiss = { finish() },
                    onOpenFullApp = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                        )
                        finish()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readExtras(intent)
    }

    private fun readExtras(intent: Intent?) {
        pendingCommandExtra = intent?.getStringExtra(EXTRA_PENDING_COMMAND)?.takeIf { it.isNotBlank() }
        startListeningExtra = intent?.getBooleanExtra(EXTRA_START_LISTENING, false) ?: false
    }
}

@Composable
private fun LeviAssistOverlayScreen(
    activity: ComponentActivity,
    initialPendingCommand: String?,
    initialStartListening: Boolean,
    onConsumeInitialCommand: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFullApp: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = activity.applicationContext
    val keyguardManager = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    }

    val uid = remember {
        runCatching { Firebase.auth.currentUser?.uid }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: SystemAssistantHelper.getSavedUserId(context)
    }
    val userName = remember {
        runCatching { Firebase.auth.currentUser?.displayName }.getOrNull()?.ifBlank { "Owner" } ?: "Owner"
    }
    val wakePhrase = remember { SystemAssistantHelper.getSavedWakePhrase(context) }

    val aiService = remember { LeviAiService() }
    val voicePrintManager = remember(uid) { VoicePrintManager(context, uid.ifBlank { "default_local" }) }
    val apiKeyStore = remember(uid) { UserApiKeyStore(context, uid.ifBlank { "default_local" }) }

    var statusLine by remember { mutableStateOf("Say a command or ask Levi") }
    var responseText by remember { mutableStateOf("") }
    var actionBadge by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var awaitingUnlockCmd by remember { mutableStateOf<String?>(null) }
    var typedInput by remember { mutableStateOf("") }
    val contactChoices = remember { mutableStateListOf<ContactMatch>() }
    val overlayFoundFiles = remember { mutableStateListOf<FoundPhoneFile>() }
    var contactChoiceIsWhatsApp by remember { mutableStateOf(false) }
    var contactChoiceMessage by remember { mutableStateOf<String?>(null) }
    var contactChoiceFile by remember { mutableStateOf<FoundPhoneFile?>(null) }

    lateinit var engine: RealTimeVoiceEngine

    fun requiresDeviceUnlock(intent: LeviCommandIntent): Boolean = when (intent) {
        is LeviCommandIntent.DialPhone,
        is LeviCommandIntent.OpenAppOrUrl,
        is LeviCommandIntent.SetAlarm,
        is LeviCommandIntent.SetTimer,
        is LeviCommandIntent.TouchControl,
        is LeviCommandIntent.SearchFiles,
        is LeviCommandIntent.GenerateMedia,
        is LeviCommandIntent.AnalyzeProduct -> true
        is LeviCommandIntent.BlindAssistCommand -> intent.start
        else -> false
    }

    fun executeCommandText(rawCmd: String, afterUnlock: Boolean = false) {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return
        if (LeviBlindAssistService.isActive.value) {
            val lower = cmd.lowercase()
            if (lower == "stop" || lower == "stop guidance" || lower == "stop blind assist" ||
                lower.contains("நிறுத்து") || lower.contains("niruthu")
            ) {
                LeviBlindAssistService.stop(context)
                actionBadge = "Blind Assist (Tamil)"
                statusLine = "Stopped"
                responseText = "Stopped Tamil live camera guidance."
                engine.speak(responseText)
                return
            }
        }
        scope.launch {
            isWorking = true
            contactChoices.clear()
            overlayFoundFiles.clear()
            contactChoiceFile = null
            statusLine = "\"$cmd\""
            responseText = ""
            actionBadge = null

            try {
                val intent = aiService.interpretCommand(
                    userCommand = cmd,
                    wakePhrase = wakePhrase,
                    automations = emptyList(),
                    familyName = null,
                    familyItems = emptyList(),
                    userApiKey = apiKeyStore.getApiKey()
                )

                val isLocked = keyguardManager.isKeyguardLocked
                if (isLocked && !afterUnlock && requiresDeviceUnlock(intent)) {
                    isWorking = false
                    awaitingUnlockCmd = cmd
                    statusLine = "Unlock once to run: \"$cmd\""
                    responseText = "Confirm with Fingerprint, Face, or PIN so Levi can run this action securely."
                    engine.speak("Please unlock with your fingerprint or PIN to run that.")

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        keyguardManager.requestDismissKeyguard(
                            activity,
                            object : KeyguardManager.KeyguardDismissCallback() {
                                override fun onDismissSucceeded() {
                                    awaitingUnlockCmd = null
                                    executeCommandText(cmd, afterUnlock = true)
                                }

                                override fun onDismissCancelled() {
                                    statusLine = "Unlock cancelled"
                                    responseText = "Tap Unlock & Run whenever you're ready."
                                }
                            }
                        )
                    }
                    return@launch
                }

                when (intent) {
                    is LeviCommandIntent.DialPhone -> {
                        val exec = SystemAutomationExecutor.dialPhone(context, intent.phoneNumber, intent.contactLabel)
                        if (exec.ambiguousContacts.isNotEmpty()) {
                            contactChoiceIsWhatsApp = false
                            contactChoiceMessage = null
                            contactChoices.addAll(exec.ambiguousContacts)
                        }
                        actionBadge = "Phone Dialer"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.OpenAppOrUrl -> {
                        val exec = SystemAutomationExecutor.openAppOrUrl(
                            context = context,
                            target = intent.target,
                            prefillMessage = intent.prefillMessage,
                            recipientQuery = intent.recipientQuery
                        )
                        if (exec.ambiguousContacts.isNotEmpty()) {
                            contactChoiceIsWhatsApp = intent.target.contains("whatsapp", ignoreCase = true)
                            contactChoiceMessage = intent.prefillMessage
                            contactChoices.addAll(exec.ambiguousContacts)
                        }
                        actionBadge = intent.label
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.TouchControl -> {
                        val exec = LeviAccessibilityService.executeTouchAction(intent.action, intent.targetText)
                        actionBadge = "Touch • ${intent.action.label}"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.SetAlarm -> {
                        val exec = SystemAutomationExecutor.setAlarm(context, intent.hour, intent.minute, intent.label)
                        actionBadge = "Alarm"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.SetTimer -> {
                        val exec = SystemAutomationExecutor.setTimer(context, intent.seconds, intent.label)
                        actionBadge = "Timer"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.ReadMessages -> {
                        val msgs = LeviNotificationListenerService.recentMessages.value.let { all ->
                            val filter = intent.appFilter
                            if (filter.isNullOrBlank()) all else all.filter { it.appName.contains(filter, ignoreCase = true) }
                        }
                        val screenSnapshot = LeviAccessibilityService.captureVisibleScreenSummary()
                        val reply = when {
                            msgs.isNotEmpty() -> {
                                msgs.take(4).joinToString(" ") { "On ${it.appName}, ${it.sender}: ${it.body}." }
                            }
                            screenSnapshot != null -> {
                                aiService.summarizeScreenContent(
                                    packageName = screenSnapshot.packageName,
                                    visibleText = screenSnapshot.visibleText,
                                    userPrompt = intent.appFilter?.let { "Read the $it messages visible on screen." }
                                        ?: "Read the messages visible on screen.",
                                    userApiKey = apiKeyStore.getApiKey()
                                )
                            }
                            !LeviNotificationListenerService.isPermissionGranted(context) -> {
                                "Enable Notification Access or Voice Touch Control in Settings to read incoming messages."
                            }
                            else -> "No recent buffered messages or readable screen text found."
                        }
                        actionBadge = "Message Reader"
                        responseText = reply
                        engine.speak(reply)
                    }
                    is LeviCommandIntent.PhoneCallControl -> {
                        val exec = if (intent.answerCall) {
                            SystemAutomationExecutor.answerIncomingCall(context)
                        } else {
                            SystemAutomationExecutor.endActiveCall(context)
                        }
                        actionBadge = if (intent.answerCall) "Answer Call" else "End Call"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.MuteMedia -> {
                        val exec = LeviAccessibilityService.muteActiveReelOrMedia(context, intent.unmute)
                        actionBadge = if (intent.unmute) "Unmute Audio" else "Mute Audio"
                        responseText = exec.summary
                        engine.speak(exec.summary)
                    }
                    is LeviCommandIntent.ReadScreen -> {
                        val snapshot = LeviAccessibilityService.captureVisibleScreenSummary()
                        val reply = if (snapshot == null) {
                            "Enable Voice Touch Control in Settings so Levi can read this screen."
                        } else {
                            aiService.summarizeScreenContent(
                                packageName = snapshot.packageName,
                                visibleText = snapshot.visibleText,
                                userPrompt = intent.userPrompt,
                                userApiKey = apiKeyStore.getApiKey()
                            )
                        }
                        actionBadge = "Screen Reader"
                        responseText = reply
                        engine.speak(reply)
                    }
                    is LeviCommandIntent.SearchFiles -> {
                        val results = withContext(Dispatchers.IO) {
                            PhoneFileSearchHelper.searchFiles(context, intent.query)
                        }
                        overlayFoundFiles.addAll(results.take(5))
                        actionBadge = "File Finder"
                        if (results.isEmpty()) {
                            responseText = if (!PhoneFileSearchHelper.hasLinkedFolders(context)) {
                                "Open Levi AI Studio and tap Link Phone Folder to search Downloads and Documents."
                            } else {
                                "No files matched \"${intent.query}\"."
                            }
                            engine.speak(responseText)
                        } else if (!intent.sendRecipient.isNullOrBlank()) {
                            val top = results.first()
                            val exec = SystemAutomationExecutor.sendFileToWhatsApp(
                                context = context,
                                fileUri = top.uri,
                                mimeType = top.mimeType,
                                fileName = top.displayName,
                                recipientQuery = intent.sendRecipient,
                                message = intent.sendMessage
                            )
                            if (exec.ambiguousContacts.isNotEmpty()) {
                                contactChoiceIsWhatsApp = true
                                contactChoiceMessage = intent.sendMessage
                                contactChoiceFile = top
                                contactChoices.addAll(exec.ambiguousContacts)
                            }
                            responseText = exec.summary
                            engine.speak(exec.summary)
                        } else {
                            responseText = "Found ${results.size} file(s): ${results.take(3).joinToString(", ") { it.displayName }}. Tap a file below to open."
                            engine.speak(responseText)
                        }
                    }
                    is LeviCommandIntent.BlindAssistCommand -> {
                        actionBadge = "Blind Assist (Tamil)"
                        if (!intent.start) {
                            LeviBlindAssistService.stop(context)
                            responseText = "Stopped Tamil live camera guidance."
                            engine.speak(responseText)
                        } else {
                            engine.stopListening()
                            engine.stopSpeaking()
                            val started = LeviBlindAssistService.start(
                                context = context,
                                destination = intent.destination,
                                useFrontCamera = intent.useFrontCamera,
                                dualCamera = intent.dualCamera || SystemAssistantHelper.isBlindDualCameraEnabled(context)
                            )
                            responseText = if (started) {
                                "Started silent Tamil live guidance without opening camera on screen. Say Stop anytime."
                            } else {
                                "Grant Camera and Microphone permissions in Levi AI to use Tamil live guidance."
                            }
                            if (!started) engine.speak(responseText)
                        }
                    }
                    is LeviCommandIntent.GenerateMedia -> {
                        actionBadge = if (intent.isVideo) "AI Video Studio" else "AI Image Studio"
                        responseText = "Opening Levi AI Studio to generate \"${intent.prompt}\"…"
                        onOpenFullApp()
                    }
                    is LeviCommandIntent.AnalyzeProduct -> {
                        val effectiveUid = uid.ifBlank { "default_local" }
                        val store = DailyScheduleStore(context, effectiveUid)
                        val useTamil = intent.inTamil || store.load().tamilEnabled
                        actionBadge = if (useTamil) "Product AI (தமிழ்)" else "Product & Tablet AI"
                        val hasCam = SystemAssistantHelper.hasCameraPermission(context)
                        val bmp = if (intent.useLiveCamera && hasCam) {
                            statusLine = "Scanning live camera…"
                            ProductCameraCaptureHelper.captureLiveCameraFrame(context).getOrNull()
                        } else null

                        if (bmp == null && intent.queryHint.isBlank()) {
                            responseText = "Open Levi AI Studio to grant Camera or pick a tablet photo to analyze."
                            engine.speak(responseText)
                        } else {
                            statusLine = "Researching online in background…"
                            val (summary, _) = aiService.researchProductOrTablet(
                                bitmap = bmp,
                                queryHint = intent.queryHint,
                                inTamil = useTamil,
                                userApiKey = apiKeyStore.getApiKey()
                            )
                            val finalMsg = summary.ifBlank { "Could not clearly read that product. Hold closer to camera." }
                            responseText = finalMsg
                            engine.speak(finalMsg, useTamil = useTamil)
                        }
                    }
                    is LeviCommandIntent.ManageDailyRoutine -> {
                        val effectiveUid = uid.ifBlank { "default_local" }
                        val store = DailyScheduleStore(context, effectiveUid)
                        val cur = store.load()
                        val (updated, replyText) = when (intent.action) {
                            DailyRoutineVoiceAction.ENABLE -> {
                                val nextItems = cur.items.ifEmpty {
                                    DailyScheduleMath.defaultMealItems(cur.breakfastMinutes, cur.lunchMinutes, cur.dinnerMinutes)
                                }
                                cur.copy(isEnabled = true, items = nextItems) to
                                    "Daily meal & tablet schedule enabled using your phone's real time."
                            }
                            DailyRoutineVoiceAction.DISABLE -> {
                                cur.copy(isEnabled = false) to "Daily meal & tablet schedule turned off."
                            }
                            DailyRoutineVoiceAction.SET_TAMIL -> {
                                val nextTamil = intent.tamilToggle ?: !cur.tamilEnabled
                                cur.copy(tamilEnabled = nextTamil) to if (nextTamil) {
                                    "தினசரி நினைவூட்டல் மற்றும் ப்ராடக்ட் தகவல்கள் இனி தமிழ்ல பேசப்படும்."
                                } else {
                                    "Daily reminders switched to English."
                                }
                            }
                            DailyRoutineVoiceAction.SET_MEAL_TIME -> {
                                val mins = (intent.fixedHour ?: 8) * 60 + (intent.fixedMinute ?: 0)
                                val title = intent.itemTitle ?: "Breakfast"
                                val base = cur.items.ifEmpty {
                                    DailyScheduleMath.defaultMealItems(cur.breakfastMinutes, cur.lunchMinutes, cur.dinnerMinutes)
                                }
                                val nextCfg = when {
                                    title.contains("breakfast", ignoreCase = true) -> cur.copy(
                                        breakfastMinutes = mins,
                                        items = base.map { if (it.id == "meal_breakfast") it.copy(fixedMinutes = mins) else it }
                                    )
                                    title.contains("lunch", ignoreCase = true) -> cur.copy(
                                        lunchMinutes = mins,
                                        items = base.map { if (it.id == "meal_lunch") it.copy(fixedMinutes = mins) else it }
                                    )
                                    else -> cur.copy(
                                        dinnerMinutes = mins,
                                        items = base.map { if (it.id == "meal_dinner") it.copy(fixedMinutes = mins) else it }
                                    )
                                }
                                val f = DailyScheduleMath.formatMinutesOfDay(mins, nextCfg.tamilEnabled)
                                nextCfg to "Updated $title time to $f and synced dependent tablet reminders."
                            }
                            DailyRoutineVoiceAction.ADD_OR_UPDATE -> {
                                val base = cur.items.ifEmpty {
                                    DailyScheduleMath.defaultMealItems(cur.breakfastMinutes, cur.lunchMinutes, cur.dinnerMinutes)
                                }
                                val newItem = DailyScheduleItem(
                                    id = "item_${UUID.randomUUID().toString().take(8)}",
                                    title = intent.itemTitle ?: "Daily Tablet",
                                    kind = intent.kind ?: DailyScheduleKind.TABLET,
                                    anchor = intent.anchor ?: MealAnchor.AFTER_BREAKFAST,
                                    offsetMinutes = intent.offsetMinutes ?: 20,
                                    fixedMinutes = (intent.fixedHour ?: 8) * 60 + (intent.fixedMinute ?: 30),
                                    enabled = true
                                )
                                val nextCfg = cur.copy(isEnabled = true, items = base + newItem)
                                val t = DailyScheduleMath.formatMinutesOfDay(
                                    DailyScheduleMath.resolveTriggerMinutes(newItem, nextCfg),
                                    nextCfg.tamilEnabled
                                )
                                nextCfg to "Scheduled ${newItem.title} at $t."
                            }
                            DailyRoutineVoiceAction.LIST_TODAY -> {
                                val txt = if (!cur.isEnabled) {
                                    "Your opt-in daily meal & tablet schedule is currently off."
                                } else {
                                    cur.items.filter { it.enabled }.joinToString(", ") { item ->
                                        "${item.title} at ${DailyScheduleMath.formatMinutesOfDay(DailyScheduleMath.resolveTriggerMinutes(item, cur), cur.tamilEnabled)}"
                                    }.ifBlank { "No active items." }
                                }
                                cur to txt
                            }
                        }
                        store.save(updated)
                        if (updated.isEnabled) {
                            DailyRoutineScheduler.rescheduleAll(context, effectiveUid)
                        } else {
                            DailyRoutineScheduler.cancelAll(context, effectiveUid)
                        }
                        actionBadge = if (updated.tamilEnabled) "Daily Routine (தமிழ்)" else "Daily Routine"
                        responseText = replyText
                        engine.speak(replyText, useTamil = updated.tamilEnabled)
                    }
                    is LeviCommandIntent.LocalReply -> {
                        responseText = intent.reply
                        engine.speak(intent.reply)
                    }
                    is LeviCommandIntent.GeneralChat -> {
                        val accumulated = StringBuilder()
                        aiService.streamGroundedAssistantReply(
                            prompt = intent.promptToStream,
                            userName = userName,
                            familyName = null,
                            familyItems = emptyList(),
                            automations = emptyList(),
                            recentMessages = LeviNotificationListenerService.recentMessages.value,
                            recentHistory = emptyList(),
                            userApiKey = apiKeyStore.getApiKey()
                        ).collect { chunk ->
                            accumulated.clear()
                            accumulated.append(chunk.accumulatedText)
                            responseText = chunk.accumulatedText
                        }
                        val finalMsg = accumulated.toString().trim()
                        if (finalMsg.isNotEmpty()) {
                            engine.speak(finalMsg)
                        }
                    }
                    else -> {
                        responseText = "Open the full Levi AI app to manage routines or family items."
                        engine.speak(responseText)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                responseText = LeviAiService.formatFriendlyAiError(e)
            } finally {
                isWorking = false
            }
        }
    }

    engine = remember {
        RealTimeVoiceEngine(
            context = context,
            scope = scope,
            voicePrintManager = voicePrintManager,
            onTranscriptFinalized = { transcript ->
                executeCommandText(transcript)
            },
            onAudioClipRecorded = { wav, approved, _ ->
                if (!approved) {
                    statusLine = "Owner Voice Guard blocked"
                    responseText = "Unrecognized speaker blocked."
                    engine.speak("Sorry, I only respond to my enrolled owner.")
                } else {
                    scope.launch {
                        isWorking = true
                        val transcript = runCatching {
                            aiService.transcribeAndUnderstandAudio(wav, "audio/wav", apiKeyStore.getApiKey())
                        }.getOrNull()?.trim().orEmpty()
                        isWorking = false
                        if (transcript.isNotBlank() && !transcript.equals("EMPTY", ignoreCase = true)) {
                            executeCommandText(transcript)
                        } else {
                            statusLine = "Didn't catch that — tap mic to speak"
                        }
                    }
                }
            },
            onSpeechPlaybackDone = {},
            onEngineError = { err ->
                statusLine = err
            }
        )
    }

    val isListening by engine.isListening.collectAsStateWithLifecycle()
    val partialTranscript by engine.partialTranscript.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        LeviBackgroundVoiceService.isTemporarilyPaused = true
        onDispose {
            LeviBackgroundVoiceService.isTemporarilyPaused = false
            engine.release()
        }
    }

    LaunchedEffect(initialPendingCommand, initialStartListening) {
        if (!initialPendingCommand.isNullOrBlank()) {
            val cmd = initialPendingCommand
            onConsumeInitialCommand()
            executeCommandText(cmd)
        } else if (initialStartListening && SystemAssistantHelper.hasMicPermission(context)) {
            engine.startListening()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .navigationBarsPadding()
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        GlassCard(
            containerColor = Color(0xF0101014),
            borderAlpha = 0.24f,
            shape = RoundedCornerShape(28.dp),
            contentPadding = PaddingValues(18.dp),
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = TitaniumWhite,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Levi Assistant",
                        style = MaterialTheme.typography.titleMedium,
                        color = TitaniumWhite
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onOpenFullApp) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open full Levi AI",
                            tint = SilverText
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close overlay",
                            tint = SilverText
                        )
                    }
                }
            }

            if (actionBadge != null) {
                Spacer(Modifier.height(4.dp))
                GlassPill(containerColor = Color.White.copy(alpha = 0.08f)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = TitaniumWhite,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = actionBadge.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlatinumText
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = when {
                    partialTranscript.isNotBlank() -> "\"$partialTranscript\""
                    isListening -> "Listening…"
                    isWorking -> "Working on it…"
                    else -> statusLine
                },
                style = MaterialTheme.typography.bodyLarge,
                color = TitaniumWhite
            )

            if (responseText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = responseText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlatinumText,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (awaitingUnlockCmd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val pending = awaitingUnlockCmd!!
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        keyguardManager.requestDismissKeyguard(
                            activity,
                            object : KeyguardManager.KeyguardDismissCallback() {
                                override fun onDismissSucceeded() {
                                    awaitingUnlockCmd = null
                                    executeCommandText(pending, afterUnlock = true)
                                }
                            }
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TitaniumWhite,
                        contentColor = ObsidianBlack
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Unlock & Run Task", fontWeight = FontWeight.SemiBold)
                }
            }

            if (overlayFoundFiles.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    overlayFoundFiles.forEach { file ->
                        GlassPill(
                            containerColor = Color.White.copy(alpha = 0.12f),
                            borderColor = Color.White.copy(alpha = 0.24f),
                            onClick = {
                                val exec = SystemAutomationExecutor.openPhoneFile(
                                    context,
                                    file.uri,
                                    file.mimeType,
                                    file.displayName
                                )
                                responseText = exec.summary
                            }
                        ) {
                            Text(
                                text = "${file.displayName} (${file.formattedSize})",
                                style = MaterialTheme.typography.labelSmall,
                                color = TitaniumWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (contactChoices.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    contactChoices.forEach { contact ->
                        GlassPill(
                            containerColor = TitaniumWhite,
                            borderColor = TitaniumWhite,
                            onClick = {
                                val selectedFile = contactChoiceFile
                                contactChoices.clear()
                                contactChoiceFile = null
                                val exec = if (selectedFile != null) {
                                    SystemAutomationExecutor.sendFileToWhatsApp(
                                        context = context,
                                        fileUri = selectedFile.uri,
                                        mimeType = selectedFile.mimeType,
                                        fileName = selectedFile.displayName,
                                        recipientQuery = contact.displayName,
                                        explicitPhone = contact.phoneNumber,
                                        message = contactChoiceMessage
                                    )
                                } else if (contactChoiceIsWhatsApp) {
                                    SystemAutomationExecutor.openWhatsAppChat(
                                        context,
                                        contact.displayName,
                                        contact.phoneNumber,
                                        contactChoiceMessage
                                    )
                                } else {
                                    SystemAutomationExecutor.dialPhone(
                                        context,
                                        contact.phoneNumber,
                                        contact.displayName
                                    )
                                }
                                responseText = exec.summary
                                engine.speak(exec.summary)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (contactChoiceIsWhatsApp) Icons.Rounded.Person else Icons.Rounded.Call,
                                    contentDescription = null,
                                    tint = ObsidianBlack,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "${contact.displayName} • ${contact.phoneNumber} (${contact.sourceLabel})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ObsidianBlack
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = typedInput,
                    onValueChange = { typedInput = it },
                    placeholder = { Text("Command Levi…") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (typedInput.isNotBlank() && !isWorking) {
                                val txt = typedInput
                                typedInput = ""
                                executeCommandText(txt)
                            }
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(TitaniumWhite)
                        .clickable {
                            if (isListening) {
                                engine.stopListening()
                            } else if (SystemAssistantHelper.hasMicPermission(context)) {
                                engine.startListening()
                            } else {
                                statusLine = "Open Levi AI to grant Microphone permission first"
                            }
                        }
                        .testTag("assist_overlay_mic_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isWorking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = ObsidianBlack
                        )
                    } else {
                        Icon(
                            imageVector = if (isListening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Speak command",
                            tint = ObsidianBlack
                        )
                    }
                }
            }
        }
    }
}
