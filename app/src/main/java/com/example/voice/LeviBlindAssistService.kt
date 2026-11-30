package com.example.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.example.MainActivity
import com.example.R
import com.example.ai.BlindVideoCallAnalysis
import com.example.ai.LeviAiService
import com.example.ai.UserApiKeyStore
import com.example.firebase.ensureAppCheckConfiguredForService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

enum class BlindAssistLanguageMode(val label: String) {
    AUTO("Auto"),
    TAMIL("தமிழ்"),
    ENGLISH("English")
}

data class BlindCallTurn(
    val id: String = UUID.randomUUID().toString(),
    val question: String?,
    val tamilReply: String,
    val englishReply: String,
    val seenItems: List<String>,
    val cue: String,
    val isHazard: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

private data class QueuedVisionQuestion(
    val textQuestion: String? = null,
    val audioBytes: ByteArray? = null,
    val deferred: CompletableDeferred<BlindVideoCallAnalysis?> = CompletableDeferred()
)

/**
 * Play-compliant Foreground Service (camera|microphone) powering both:
 * 1. Gemini Video Call AI Visual Assistant (live camera viewport, object/item identification, interactive Q&A, Tamil & English guidance).
 * 2. Screen-off / minimized pocket guidance for blind & low-vision users using CameraX YUV ImageAnalysis.
 * Immediately stops when the user says "stop" / "நிறுத்து" or taps End Call / Stop.
 */
class LeviBlindAssistService : Service(), LifecycleOwner {

    companion object {
        private const val TAG = "LeviBlindAssist"
        private const val CHANNEL_ID = "levi_blind_assist"
        private const val NOTIFICATION_ID = 4209

        const val ACTION_START = "com.example.voice.ACTION_START_BLIND_ASSIST"
        const val ACTION_STOP = "com.example.voice.ACTION_STOP_BLIND_ASSIST"
        const val ACTION_SWITCH_CAMERA = "com.example.voice.ACTION_SWITCH_BLIND_CAMERA"
        const val ACTION_SCAN_NOW = "com.example.voice.ACTION_SCAN_NOW"
        const val EXTRA_DESTINATION = "extra_destination"
        const val EXTRA_USE_FRONT = "extra_use_front"
        const val EXTRA_DUAL_CAMERA = "extra_dual_camera"
        const val EXTRA_OPEN_VIDEO_CALL = "extra_open_video_call"
        const val EXTRA_PREFER_ENGLISH = "extra_prefer_english"
        const val EXTRA_INITIAL_QUESTION = "extra_initial_question"

        private val _isActive = MutableStateFlow(false)
        val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

        private val _isVideoCallOpen = MutableStateFlow(false)
        val isVideoCallOpen: StateFlow<Boolean> = _isVideoCallOpen.asStateFlow()

        private val _targetDestination = MutableStateFlow("")
        val targetDestination: StateFlow<String> = _targetDestination.asStateFlow()

        private val _latestTamilInstruction = MutableStateFlow("")
        val latestTamilInstruction: StateFlow<String> = _latestTamilInstruction.asStateFlow()

        private val _latestEnglishInstruction = MutableStateFlow("")
        val latestEnglishInstruction: StateFlow<String> = _latestEnglishInstruction.asStateFlow()

        private val _latestSeenItems = MutableStateFlow<List<String>>(emptyList())
        val latestSeenItems: StateFlow<List<String>> = _latestSeenItems.asStateFlow()

        private val _navigationCue = MutableStateFlow("Connecting")
        val navigationCue: StateFlow<String> = _navigationCue.asStateFlow()

        private val _isHazardWarning = MutableStateFlow(false)
        val isHazardWarning: StateFlow<Boolean> = _isHazardWarning.asStateFlow()

        private val _latestPreviewBitmap = MutableStateFlow<Bitmap?>(null)
        val latestPreviewBitmap: StateFlow<Bitmap?> = _latestPreviewBitmap.asStateFlow()

        private val _callHistory = MutableStateFlow<List<BlindCallTurn>>(emptyList())
        val callHistory: StateFlow<List<BlindCallTurn>> = _callHistory.asStateFlow()

        private val _currentCameraFacing = MutableStateFlow(CameraSelector.LENS_FACING_BACK)
        val currentCameraFacing: StateFlow<Int> = _currentCameraFacing.asStateFlow()

        private val _dualCameraAlternating = MutableStateFlow(false)
        val dualCameraAlternating: StateFlow<Boolean> = _dualCameraAlternating.asStateFlow()

        private val _languageMode = MutableStateFlow(BlindAssistLanguageMode.AUTO)
        val languageMode: StateFlow<BlindAssistLanguageMode> = _languageMode.asStateFlow()

        private val _tamilTtsSupported = MutableStateFlow(false)
        val tamilTtsSupported: StateFlow<Boolean> = _tamilTtsSupported.asStateFlow()

        private val _isAnalyzingQuestion = MutableStateFlow(false)
        val isAnalyzingQuestion: StateFlow<Boolean> = _isAnalyzingQuestion.asStateFlow()

        private val _statusNote = MutableStateFlow("Ready")
        val statusNote: StateFlow<String> = _statusNote.asStateFlow()

        @Volatile
        private var externalMicPaused = false

        @Volatile
        private var activeInstance: LeviBlindAssistService? = null

        private val queuedQuestionRef = AtomicReference<QueuedVisionQuestion?>(null)

        fun start(
            context: Context,
            destination: String = "",
            useFrontCamera: Boolean = false,
            dualCamera: Boolean = SystemAssistantHelper.isBlindDualCameraEnabled(context),
            openVideoCallUi: Boolean = true,
            preferEnglish: Boolean = false,
            initialQuestion: String? = null
        ): Boolean {
            if (!SystemAssistantHelper.hasCameraPermission(context) ||
                !SystemAssistantHelper.hasMicPermission(context)
            ) {
                Log.w(TAG, "Cannot start Blind Assist without CAMERA and RECORD_AUDIO")
                return false
            }
            if (openVideoCallUi) {
                _isVideoCallOpen.value = true
            }
            if (preferEnglish) {
                _languageMode.value = BlindAssistLanguageMode.ENGLISH
            }
            val intent = Intent(context, LeviBlindAssistService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DESTINATION, destination.trim())
                putExtra(EXTRA_USE_FRONT, useFrontCamera)
                putExtra(EXTRA_DUAL_CAMERA, dualCamera)
                putExtra(EXTRA_OPEN_VIDEO_CALL, openVideoCallUi)
                putExtra(EXTRA_PREFER_ENGLISH, preferEnglish)
                if (!initialQuestion.isNullOrBlank()) {
                    putExtra(EXTRA_INITIAL_QUESTION, initialQuestion.trim())
                }
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting Blind Assist service", e)
                false
            }
        }

        fun stop(context: Context) {
            _isActive.value = false
            _isVideoCallOpen.value = false
            _isAnalyzingQuestion.value = false
            _latestPreviewBitmap.value = null
            runCatching {
                context.stopService(Intent(context, LeviBlindAssistService::class.java))
            }
        }

        fun setVideoCallOpen(open: Boolean) {
            _isVideoCallOpen.value = open
        }

        fun setLanguageMode(mode: BlindAssistLanguageMode) {
            _languageMode.value = mode
        }

        fun updateDestination(destination: String) {
            _targetDestination.value = destination.trim()
        }

        fun setDualCameraAlternating(enabled: Boolean) {
            _dualCameraAlternating.value = enabled
        }

        fun switchCamera(context: Context, useFront: Boolean) {
            val facing = if (useFront) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
            _dualCameraAlternating.value = false
            _currentCameraFacing.value = facing
            if (_isActive.value) {
                runCatching {
                    context.startService(
                        Intent(context, LeviBlindAssistService::class.java).apply {
                            action = ACTION_SWITCH_CAMERA
                            putExtra(EXTRA_USE_FRONT, useFront)
                        }
                    )
                }
            }
        }

        fun setExternalMicPaused(paused: Boolean) {
            externalMicPaused = paused
            activeInstance?.onExternalMicPauseChanged(paused)
        }

        suspend fun askCameraQuestion(
            questionText: String? = null,
            audioBytes: ByteArray? = null
        ): BlindVideoCallAnalysis? {
            if (!_isActive.value) return null
            val q = QueuedVisionQuestion(
                textQuestion = questionText?.trim()?.takeIf { it.isNotBlank() },
                audioBytes = audioBytes
            )
            queuedQuestionRef.getAndSet(q)?.deferred?.complete(null)
            _isAnalyzingQuestion.value = true
            activeInstance?.interruptWaitAndProcessQuestion()
            return q.deferred.await()
        }

        fun triggerScanNow(context: Context) {
            if (!_isActive.value) return
            queuedQuestionRef.compareAndSet(null, QueuedVisionQuestion())
            runCatching {
                context.startService(
                    Intent(context, LeviBlindAssistService::class.java).apply {
                        action = ACTION_SCAN_NOW
                    }
                )
            }
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    private var serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cameraExecutor = Executors.newSingleThreadExecutor()
    private val aiService by lazy { LeviAiService() }
    private val latestFrameRef = AtomicReference<Bitmap?>(null)

    private var cameraProvider: ProcessCameraProvider? = null
    private var visionJob: Job? = null
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var ttsAvailable = true
    @Volatile
    private var pendingSpeechText: String? = null
    @Volatile
    private var pendingSpeechTamil: Boolean = false
    @Volatile
    private var isSpeaking = false
    @Volatile
    private var speakingStartedAtMs: Long = 0L
    @Volatile
    private var lastFrameAtMs: Long = 0L
    @Volatile
    private var lastUiPreviewEmittedAtMs: Long = 0L
    @Volatile
    private var loopStartedAtMs: Long = 0L
    @Volatile
    private var cameraRebindAttempted = false
    @Volatile
    private var interruptSignal = false
    private var consecutiveRecognizerErrors = 0
    private var stopSpeechRecognizer: SpeechRecognizer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureActiveWorkers() {
        if (!serviceScope.isActive) {
            serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
        if (cameraExecutor.isShutdown || cameraExecutor.isTerminated) {
            cameraExecutor = Executors.newSingleThreadExecutor()
        }
        if (tts == null && ttsAvailable) {
            initTtsEngine()
        }
    }

    private fun setLifecycleStateMain(targetState: Lifecycle.State) {
        ContextCompat.getMainExecutor(this).execute {
            runCatching {
                if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
                    lifecycleRegistry.currentState = targetState
                }
            }.onFailure { err ->
                Log.w(TAG, "Lifecycle state transition to $targetState failed: ${err.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureAppCheckConfiguredForService(applicationContext)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        createNotificationChannel()
        initTtsEngine()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeInstance = this
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownAssist()
                return START_NOT_STICKY
            }
            ACTION_SWITCH_CAMERA -> {
                ensureActiveWorkers()
                val front = intent.getBooleanExtra(EXTRA_USE_FRONT, false)
                _currentCameraFacing.value = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                bindCameraAnalysis(_currentCameraFacing.value)
                speakSmart(
                    tamilText = if (front) "முன்னாடி கேமரா ஆன் பண்ணியாச்சு." else "பின்னாடி கேமரா ஆன் பண்ணியாச்சு.",
                    englishText = if (front) "Switched to front camera." else "Switched to rear camera."
                )
                interruptSignal = true
                return START_NOT_STICKY
            }
            ACTION_SCAN_NOW -> {
                interruptSignal = true
                return START_NOT_STICKY
            }
        }

        if (!SystemAssistantHelper.hasCameraPermission(this) ||
            !SystemAssistantHelper.hasMicPermission(this)
        ) {
            _statusNote.value = "Camera & Microphone permissions required."
            shutdownAssist()
            return START_NOT_STICKY
        }

        ensureActiveWorkers()
        val wasAlreadyActive = _isActive.value
        val previousFacing = _currentCameraFacing.value

        val dest = intent?.getStringExtra(EXTRA_DESTINATION)?.trim().orEmpty()
        val front = intent?.getBooleanExtra(EXTRA_USE_FRONT, false) ?: false
        val dual = intent?.getBooleanExtra(EXTRA_DUAL_CAMERA, false) ?: false
        val openUi = intent?.getBooleanExtra(EXTRA_OPEN_VIDEO_CALL, true) ?: true
        val preferEng = intent?.getBooleanExtra(EXTRA_PREFER_ENGLISH, false) ?: false
        val initQuestion = intent?.getStringExtra(EXTRA_INITIAL_QUESTION)?.trim()
        val desiredFacing = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK

        _targetDestination.value = dest
        _currentCameraFacing.value = desiredFacing
        _dualCameraAlternating.value = dual
        _isVideoCallOpen.value = openUi
        if (preferEng) {
            _languageMode.value = BlindAssistLanguageMode.ENGLISH
        }
        if (!initQuestion.isNullOrBlank()) {
            queuedQuestionRef.set(QueuedVisionQuestion(textQuestion = initQuestion))
        }

        val titleDest = if (dest.isNotBlank()) "Guiding to $dest" else "Gemini 4 Live Camera Assistant"
        val notification = buildNotification("$titleDest (Say \"Stop\" anytime)")
        if (!wasAlreadyActive) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (e: Exception) {
                Log.e(TAG, "startForeground failed for Blind Assist", e)
                shutdownAssist()
                return START_NOT_STICKY
            }

            LeviBackgroundVoiceService.isTemporarilyPaused = true

            _isActive.value = true
            _callHistory.value = emptyList()
            _latestSeenItems.value = emptyList()
            _navigationCue.value = "Looking"
            _isHazardWarning.value = false
            _statusNote.value = if (dest.isNotBlank()) "Guiding to $dest" else "Live Camera Vision active"
            lastFrameAtMs = 0L
            cameraRebindAttempted = false
            consecutiveRecognizerErrors = 0
            setLifecycleStateMain(Lifecycle.State.RESUMED)

            bindCameraAnalysis(_currentCameraFacing.value)
            startStopCommandListener()

            val greetingTamil = if (dest.isNotBlank()) {
                "$dest பக்கம் போக வழிகாட்ட ஆரம்பிக்கிறேன். நிறுத்தணும்னா ஸ்டாப்னு சொல்லுங்க."
            } else {
                "கேமரா ஆன் பண்ணியாச்சு, முன்னாடி என்ன இருக்குனு பார்த்து சொல்றேன்."
            }
            val greetingEnglish = if (dest.isNotBlank()) {
                "Video call assistant started. Guiding you toward $dest. Say stop anytime."
            } else {
                "Camera is live. Looking at what is in front of you now."
            }
            _latestTamilInstruction.value = greetingTamil
            _latestEnglishInstruction.value = greetingEnglish
            speakSmart(greetingTamil, greetingEnglish)
        } else {
            val mgr = getSystemService(NotificationManager::class.java)
            mgr?.notify(NOTIFICATION_ID, notification)
            setLifecycleStateMain(Lifecycle.State.RESUMED)
            _statusNote.value = if (dest.isNotBlank()) "Guiding to $dest" else "Live Camera Vision active"
            if (previousFacing != desiredFacing) {
                bindCameraAnalysis(desiredFacing)
            }
            if (dest.isNotBlank()) {
                val updateTamil = "சரி, இப்போ $dest பக்கம் வழிகாட்டுறேன்."
                val updateEng = "Now guiding you toward $dest."
                _latestTamilInstruction.value = updateTamil
                _latestEnglishInstruction.value = updateEng
                speakSmart(updateTamil, updateEng)
            }
            if (!initQuestion.isNullOrBlank()) {
                interruptSignal = true
            }
        }

        if (visionJob?.isActive != true) {
            visionJob = serviceScope.launch {
                runGuidanceLoop()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance === this) activeInstance = null
        shutdownAssistResourcesOnly()
        runCatching {
            if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
                lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }

    private fun shutdownAssist() {
        _isActive.value = false
        _isVideoCallOpen.value = false
        _isAnalyzingQuestion.value = false
        shutdownAssistResourcesOnly()
        stopForegroundCompat()
        stopSelf()
    }

    private fun shutdownAssistResourcesOnly() {
        _isActive.value = false
        _isVideoCallOpen.value = false
        _isAnalyzingQuestion.value = false
        isSpeaking = false
        speakingStartedAtMs = 0L
        pendingSpeechText = null
        externalMicPaused = false
        queuedQuestionRef.getAndSet(null)?.deferred?.complete(null)
        visionJob?.cancel()
        visionJob = null
        LeviBackgroundVoiceService.isTemporarilyPaused = false
        setLifecycleStateMain(Lifecycle.State.CREATED)
        ContextCompat.getMainExecutor(this).execute {
            runCatching { cameraProvider?.unbindAll() }
            runCatching { stopSpeechRecognizer?.destroy() }
            stopSpeechRecognizer = null
        }
        runCatching { cameraExecutor.shutdown() }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        latestFrameRef.set(null)
        _latestPreviewBitmap.value = null
        runCatching { serviceScope.cancel() }
    }

    private fun onExternalMicPauseChanged(paused: Boolean) {
        ContextCompat.getMainExecutor(this).execute {
            if (paused) {
                runCatching {
                    stopSpeechRecognizer?.cancel()
                    stopSpeechRecognizer?.destroy()
                }
                stopSpeechRecognizer = null
                runCatching { tts?.stop() }
                isSpeaking = false
            } else if (_isActive.value && !isSpeaking) {
                restartStopListenerIfIdle()
            }
        }
    }

    private fun interruptWaitAndProcessQuestion() {
        interruptSignal = true
        ContextCompat.getMainExecutor(this).execute {
            runCatching { tts?.stop() }
            isSpeaking = false
            speakingStartedAtMs = 0L
        }
    }

    private fun initTtsEngine() {
        ttsReady = false
        ttsAvailable = true
        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val taIn = Locale("ta", "IN")
                var taRes = tts?.isLanguageAvailable(taIn) ?: TextToSpeech.LANG_NOT_SUPPORTED
                if (taRes < TextToSpeech.LANG_AVAILABLE) {
                    taRes = tts?.isLanguageAvailable(Locale("ta")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                }
                val hasTamilVoice = taRes >= TextToSpeech.LANG_AVAILABLE
                _tamilTtsSupported.value = hasTamilVoice

                if (hasTamilVoice) {
                    tts?.setLanguage(taIn)
                } else {
                    _statusNote.value = "Using English voice + Tamil captions (install Tamil TTS voice for Tamil audio)"
                    tts?.setLanguage(Locale.US)
                }
                tts?.setSpeechRate(0.98f)
                ttsReady = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isSpeaking = true
                        speakingStartedAtMs = System.currentTimeMillis()
                    }

                    override fun onDone(utteranceId: String?) {
                        isSpeaking = false
                        speakingStartedAtMs = 0L
                        if (_isActive.value && !externalMicPaused) {
                            serviceScope.launch(Dispatchers.Main) {
                                if (_isActive.value && !externalMicPaused) restartStopListenerIfIdle()
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        isSpeaking = false
                        speakingStartedAtMs = 0L
                        if (_isActive.value && !externalMicPaused) {
                            serviceScope.launch(Dispatchers.Main) {
                                if (_isActive.value && !externalMicPaused) restartStopListenerIfIdle()
                            }
                        }
                    }
                })

                val pending = pendingSpeechText
                val pendingTamil = pendingSpeechTamil
                pendingSpeechText = null
                if (!pending.isNullOrBlank() && _isActive.value && !externalMicPaused) {
                    speakTextInternal(pending, pendingTamil)
                }
            } else {
                Log.w(TAG, "TTS unavailable (status=$status)")
                ttsAvailable = false
                ttsReady = false
                _tamilTtsSupported.value = false
                isSpeaking = false
                speakingStartedAtMs = 0L
                pendingSpeechText = null
                _statusNote.value = "Voice TTS unavailable; showing live visual captions."
            }
        }
    }

    private fun shouldSpeakTamil(): Boolean {
        return when (_languageMode.value) {
            BlindAssistLanguageMode.TAMIL -> _tamilTtsSupported.value
            BlindAssistLanguageMode.ENGLISH -> false
            BlindAssistLanguageMode.AUTO -> _tamilTtsSupported.value
        }
    }

    private fun speakSmart(tamilText: String, englishText: String) {
        val speakInTamil = shouldSpeakTamil()
        val chosen = if (speakInTamil) {
            tamilText.ifBlank { englishText }
        } else {
            englishText.ifBlank { tamilText }
        }
        speakTextInternal(chosen, speakInTamil)
    }

    private fun speakTextInternal(text: String, useTamilLocale: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty() || !ttsAvailable || externalMicPaused) return
        if (!ttsReady) {
            pendingSpeechText = clean
            pendingSpeechTamil = useTamilLocale
            return
        }
        val targetLocale = if (useTamilLocale && _tamilTtsSupported.value) {
            Locale("ta", "IN")
        } else {
            Locale.US
        }
        runCatching { tts?.setLanguage(targetLocale) }
        isSpeaking = true
        speakingStartedAtMs = System.currentTimeMillis()
        val status = tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
        if (status != TextToSpeech.SUCCESS) {
            isSpeaking = false
            speakingStartedAtMs = 0L
        }
    }

    private fun bindCameraAnalysis(lensFacing: Int) {
        ensureActiveWorkers()
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                if (!_isActive.value) return@addListener
                val provider = future.get()
                cameraProvider = provider
                provider.unbindAll()

                if (lifecycleRegistry.currentState != Lifecycle.State.RESUMED &&
                    lifecycleRegistry.currentState != Lifecycle.State.DESTROYED
                ) {
                    lifecycleRegistry.currentState = Lifecycle.State.RESUMED
                }

                val hasBack = runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
                val hasFront = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
                if (!hasBack && !hasFront) {
                    _statusNote.value = "No camera hardware found on this device."
                    _navigationCue.value = "No Camera"
                    shutdownAssist()
                    return@addListener
                }

                if (_dualCameraAlternating.value && (!hasBack || !hasFront)) {
                    _dualCameraAlternating.value = false
                }

                val safeFacing = when {
                    lensFacing == CameraSelector.LENS_FACING_FRONT && hasFront -> CameraSelector.LENS_FACING_FRONT
                    lensFacing == CameraSelector.LENS_FACING_BACK && hasBack -> CameraSelector.LENS_FACING_BACK
                    hasBack -> CameraSelector.LENS_FACING_BACK
                    else -> CameraSelector.LENS_FACING_FRONT
                }
                _currentCameraFacing.value = safeFacing

                val selector = CameraSelector.Builder()
                    .requireLensFacing(safeFacing)
                    .build()

                // YUV_420_888 is universally supported by all Android hardware & emulator HALs
                val analysis = ImageAnalysis.Builder()
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    try {
                        val bmp = imageProxyToCompactBitmap(imageProxy)
                        if (bmp != null) {
                            val now = System.currentTimeMillis()
                            lastFrameAtMs = now
                            cameraRebindAttempted = false
                            latestFrameRef.set(bmp)
                            if (now - lastUiPreviewEmittedAtMs >= 100L) {
                                lastUiPreviewEmittedAtMs = now
                                _latestPreviewBitmap.value = bmp
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Frame conversion error: ${e.message}")
                    } finally {
                        imageProxy.close()
                    }
                }

                provider.bindToLifecycle(this, selector, analysis)
                _statusNote.value = if (safeFacing == CameraSelector.LENS_FACING_FRONT) {
                    "Front camera live"
                } else {
                    "Rear camera live"
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed binding CameraX lens=$lensFacing", e)
                _statusNote.value = "Camera error: ${e.localizedMessage}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun imageProxyToCompactBitmap(imageProxy: ImageProxy): Bitmap? {
        val rawBitmap = runCatching { imageProxy.toBitmap() }.getOrNull()
            ?: yuv420ToBitmapFallback(imageProxy)
            ?: return null

        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
        val maxDim = max(rawBitmap.width, rawBitmap.height).toFloat().coerceAtLeast(1f)
        val scale = (640f / maxDim).coerceAtMost(1f)
        if (rotation == 0f && scale >= 0.99f) {
            return rawBitmap
        }
        val matrix = Matrix().apply {
            if (rotation != 0f) postRotate(rotation)
            if (scale < 1f) postScale(scale, scale)
        }
        return runCatching {
            Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, matrix, true)
        }.getOrElse { rawBitmap }
    }

    private fun yuv420ToBitmapFallback(imageProxy: ImageProxy): Bitmap? {
        if (imageProxy.planes.size < 3) return null
        return runCatching {
            val yPlane = imageProxy.planes[0]
            val uPlane = imageProxy.planes[1]
            val vPlane = imageProxy.planes[2]
            val ySize = yPlane.buffer.remaining()
            val uSize = uPlane.buffer.remaining()
            val vSize = vPlane.buffer.remaining()
            val nv21 = ByteArray(ySize + uSize + vSize)
            yPlane.buffer.rewind()
            vPlane.buffer.rewind()
            uPlane.buffer.rewind()
            yPlane.buffer.get(nv21, 0, ySize)
            vPlane.buffer.get(nv21, ySize, vSize)
            uPlane.buffer.get(nv21, ySize + vSize, uSize)

            val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val out = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 80, out)
            val bytes = out.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    private suspend fun waitWithInterrupt(durationMs: Long) {
        val step = 120L
        var elapsed = 0L
        while (elapsed < durationMs && serviceScope.isActive && _isActive.value && !interruptSignal) {
            if (queuedQuestionRef.get() != null) break
            delay(step)
            elapsed += step
        }
    }

    private suspend fun runGuidanceLoop() {
        var cycle = 0
        loopStartedAtMs = System.currentTimeMillis()
        waitWithInterrupt(900L)

        while (serviceScope.isActive && _isActive.value) {
            interruptSignal = false
            val queuedQuestion = queuedQuestionRef.getAndSet(null)

            if (externalMicPaused && queuedQuestion == null) {
                delay(200L)
                continue
            }

            if (isSpeaking && queuedQuestion == null) {
                val started = speakingStartedAtMs
                if (started > 0L && System.currentTimeMillis() - started > 9_000L) {
                    Log.w(TAG, "TTS speaking watchdog triggered; continuing guidance")
                    isSpeaking = false
                    speakingStartedAtMs = 0L
                    withContext(Dispatchers.Main) {
                        if (_isActive.value && !externalMicPaused) restartStopListenerIfIdle()
                    }
                } else {
                    waitWithInterrupt(280L)
                    continue
                }
            }

            if (queuedQuestion == null && _dualCameraAlternating.value && cycle > 0 && cycle % 2 == 0) {
                val nextFacing = if (_currentCameraFacing.value == CameraSelector.LENS_FACING_BACK) {
                    CameraSelector.LENS_FACING_FRONT
                } else {
                    CameraSelector.LENS_FACING_BACK
                }
                _currentCameraFacing.value = nextFacing
                withContext(Dispatchers.Main) {
                    bindCameraAnalysis(nextFacing)
                }
                delay(1000L)
            }

            var frame = latestFrameRef.get()
            if (frame == null && queuedQuestion != null) {
                // Wait up to 1.8s for camera frame when answering a user question
                repeat(12) {
                    frame = latestFrameRef.get()
                    if (frame != null) return@repeat
                    delay(150L)
                }
            }

            if (frame == null) {
                val now = System.currentTimeMillis()
                val referenceTs = if (lastFrameAtMs > 0L) lastFrameAtMs else loopStartedAtMs
                if (!cameraRebindAttempted && now - referenceTs > 4_000L) {
                    cameraRebindAttempted = true
                    _statusNote.value = "Reconnecting live camera…"
                    withContext(Dispatchers.Main) {
                        if (_isActive.value) bindCameraAnalysis(_currentCameraFacing.value)
                    }
                }
                queuedQuestion?.let {
                    _isAnalyzingQuestion.value = false
                    it.deferred.complete(null)
                }
                delay(350L)
                continue
            }

            val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: SystemAssistantHelper.getSavedUserId(this)
            val userKey = if (uid.isNotBlank()) UserApiKeyStore(applicationContext, uid).getApiKey() else null
            val dest = _targetDestination.value
            val camView = if (_currentCameraFacing.value == CameraSelector.LENS_FACING_FRONT) "Front" else "Rear"

            if (queuedQuestion != null) {
                _isAnalyzingQuestion.value = true
                _statusNote.value = "Analyzing what camera sees…"
            }

            try {
                val analysis = aiService.analyzeLiveVideoCallFrame(
                    bitmap = frame!!,
                    destination = dest,
                    cameraSide = camView,
                    userQuestion = queuedQuestion?.textQuestion,
                    userAudioBytes = queuedQuestion?.audioBytes,
                    userApiKey = userKey
                )
                if (!_isActive.value) {
                    queuedQuestion?.deferred?.complete(null)
                    break
                }

                _latestTamilInstruction.value = analysis.spokenTamil
                _latestEnglishInstruction.value = analysis.spokenEnglish
                _latestSeenItems.value = analysis.seenItems
                _navigationCue.value = analysis.navigationCue
                _isHazardWarning.value = analysis.isHazardWarning
                _statusNote.value = if (dest.isNotBlank()) {
                    "$camView Camera · Guiding → $dest"
                } else {
                    "$camView Camera · ${analysis.navigationCue}"
                }

                val turn = BlindCallTurn(
                    question = queuedQuestion?.textQuestion ?: if (queuedQuestion?.audioBytes != null) "Voice Question" else null,
                    tamilReply = analysis.spokenTamil,
                    englishReply = analysis.spokenEnglish,
                    seenItems = analysis.seenItems,
                    cue = analysis.navigationCue,
                    isHazard = analysis.isHazardWarning
                )
                _callHistory.value = (_callHistory.value + turn).takeLast(12)

                _isAnalyzingQuestion.value = false
                queuedQuestion?.deferred?.complete(analysis)

                withContext(Dispatchers.Main) {
                    if (_isActive.value && !externalMicPaused) {
                        speakSmart(analysis.spokenTamil, analysis.spokenEnglish)
                    }
                }
                cycle++
                waitWithInterrupt(if (queuedQuestion != null) 4200L else 2800L)
            } catch (e: CancellationException) {
                _isAnalyzingQuestion.value = false
                queuedQuestion?.deferred?.complete(null)
                throw e
            } catch (e: Exception) {
                _isAnalyzingQuestion.value = false
                queuedQuestion?.deferred?.complete(null)
                Log.w(TAG, "Vision step failed: ${e.message}")
                _statusNote.value = LeviAiService.formatFriendlyAiError(e)
                waitWithInterrupt(3000L)
            }
        }
    }

    private fun startStopCommandListener() {
        serviceScope.launch(Dispatchers.IO) {
            LeviBackgroundVoiceService.pauseAndAwaitMicRelease()
            withContext(Dispatchers.Main) {
                if (!_isActive.value || externalMicPaused) return@withContext
                if (!SpeechRecognizer.isRecognitionAvailable(this@LeviBlindAssistService)) return@withContext
                restartStopListenerIfIdle()
            }
        }
    }

    private fun restartStopListenerIfIdle() {
        if (!_isActive.value || isSpeaking || externalMicPaused) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        runCatching { stopSpeechRecognizer?.destroy() }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        stopSpeechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                consecutiveRecognizerErrors = 0
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onPartialResults(partialResults: Bundle?) {
                val heard = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.lowercase(Locale.US)
                    .orEmpty()
                if (isStopPhrase(heard)) {
                    shutdownAssist()
                }
            }

            override fun onResults(results: Bundle?) {
                consecutiveRecognizerErrors = 0
                val heard = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                handleVoiceControlDuringBlindAssist(heard)
                if (_isActive.value && !isSpeaking && !externalMicPaused) {
                    serviceScope.launch(Dispatchers.Main) {
                        delay(450L)
                        restartStopListenerIfIdle()
                    }
                }
            }

            override fun onError(error: Int) {
                consecutiveRecognizerErrors++
                val backoffMs = if (consecutiveRecognizerErrors >= 3) 4_500L else 1_100L
                if (_isActive.value && !isSpeaking && !externalMicPaused) {
                    serviceScope.launch(Dispatchers.Main) {
                        delay(backoffMs)
                        restartStopListenerIfIdle()
                    }
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        }
        runCatching { recognizer.startListening(intent) }
    }

    private fun isStopPhrase(lower: String): Boolean =
        lower.contains("stop") ||
            lower.contains("நிறுத்து") ||
            lower.contains("niruthu") ||
            lower.contains("end call") ||
            lower.contains("cancel")

    private fun handleVoiceControlDuringBlindAssist(raw: String) {
        val clean = raw.trim()
        val lower = clean.lowercase(Locale.US)
        if (lower.isEmpty()) return
        if (isStopPhrase(lower)) {
            shutdownAssist()
            return
        }
        if (lower.contains("front camera") || lower.contains("selfie camera")) {
            _dualCameraAlternating.value = false
            switchCamera(this, useFront = true)
            return
        }
        if (lower.contains("rear camera") || lower.contains("back camera")) {
            _dualCameraAlternating.value = false
            switchCamera(this, useFront = false)
            return
        }
        if (lower.contains("both camera") || lower.contains("dual camera")) {
            _dualCameraAlternating.value = true
            speakSmart(
                tamilText = "முன்னாடி பின்னாடி ரெண்டு கேமராவும் மாத்தி பார்க்கிறேன்.",
                englishText = "Alternating front and rear cameras."
            )
            return
        }
        val goMatch = Regex("""(?:go\s+to|take\s+me\s+to|guide\s+me\s+to)\s+(?:the\s+)?(.+)""", RegexOption.IGNORE_CASE).find(lower)
        if (goMatch != null) {
            val dest = goMatch.groupValues[1].trim()
            if (dest.isNotBlank()) {
                _targetDestination.value = dest
                speakSmart(
                    tamilText = "சரி, இப்போ $dest பக்கம் வழிகாட்டுறேன்.",
                    englishText = "Guiding you toward $dest now."
                )
                return
            }
        }
        // Any other natural spoken question during the call ("what is this", "read this", "what tablet") gets answered with vision!
        queuedQuestionRef.set(QueuedVisionQuestion(textQuestion = clean))
        interruptSignal = true
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.blind_assist_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live spoken navigation & Gemini 4 camera vision guidance"
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            201,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            202,
            Intent(this, LeviBlindAssistService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Levi Live Camera Assistant")
            .setContentText(statusText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "End Call", stopIntent)
            .build()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }
}
