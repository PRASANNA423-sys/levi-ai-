package com.example.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.R
import com.example.ai.LeviAiService
import com.example.ai.UserApiKeyStore
import com.example.assist.LeviAssistActivity
import com.example.firebase.ensureAppCheckConfiguredForService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Play-compliant Foreground Service (foregroundServiceType="microphone") that keeps
 * "Hey Levi" voice wake active in the background with an explicit ongoing notification
 * and hands-free trigger handoff to LeviAssistActivity.
 */
class LeviBackgroundVoiceService : Service() {

    companion object {
        private const val TAG = "LeviBgVoiceService"
        private const val CHANNEL_ID = "levi_background_voice"
        private const val NOTIFICATION_ID = 4108
        private const val SAMPLE_RATE = 16000

        const val ACTION_START = "com.example.voice.ACTION_START_BG_VOICE"
        const val ACTION_STOP = "com.example.voice.ACTION_STOP_BG_VOICE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        var isTemporarilyPaused: Boolean = false

        private val micHardwareActive = AtomicBoolean(false)

        /**
         * Pauses background wake monitoring and waits briefly for the AudioRecord
         * hardware handle to release so foreground voice/Blind Assist never hits mic contention.
         */
        suspend fun pauseAndAwaitMicRelease(timeoutMs: Long = 450L) {
            isTemporarilyPaused = true
            val deadline = System.currentTimeMillis() + timeoutMs
            while (micHardwareActive.get() && System.currentTimeMillis() < deadline) {
                delay(25L)
            }
        }

        fun start(context: Context): Boolean {
            if (!SystemAssistantHelper.hasMicPermission(context)) {
                Log.w(TAG, "Cannot start background voice service without RECORD_AUDIO")
                return false
            }
            SystemAssistantHelper.setBackgroundWakeEnabled(context, true)
            val intent = Intent(context, LeviBackgroundVoiceService::class.java).apply {
                action = ACTION_START
            }
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting background voice service", e)
                false
            }
        }

        fun stop(context: Context) {
            SystemAssistantHelper.setBackgroundWakeEnabled(context, false)
            _isRunning.value = false
            runCatching {
                context.stopService(Intent(context, LeviBackgroundVoiceService::class.java))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private val aiService by lazy { LeviAiService() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureAppCheckConfiguredForService(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SystemAssistantHelper.setBackgroundWakeEnabled(this, false)
            _isRunning.value = false
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!SystemAssistantHelper.hasMicPermission(this)) {
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        val wakePhrase = SystemAssistantHelper.getSavedWakePhrase(this)
        val notification = buildNotification("Listening for \"$wakePhrase\" in background")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        if (monitorJob?.isActive != true) {
            monitorJob = serviceScope.launch {
                runWakeMonitorLoop()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning.value = false
        monitorJob?.cancel()
        serviceScope.cancel()
    }

    private suspend fun runWakeMonitorLoop() {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        while (serviceScope.isActive && _isRunning.value) {
            if (isTemporarilyPaused || !SystemAssistantHelper.hasMicPermission(this)) {
                delay(300L)
                continue
            }

            var recorder: AudioRecord? = null
            micHardwareActive.set(true)
            try {
                recorder = createAudioRecord(minBuf)
                // 100ms chunks at 16 kHz allow prompt mic handoff when foreground voice starts
                val chunk = ShortArray(1600)
                val speechSamples = mutableListOf<Short>()
                val preRoll = ArrayDeque<Short>(SAMPLE_RATE / 2)
                var hasSpeechOnset = false
                var trailingSilence = 0
                val maxSpeechLen = SAMPLE_RATE * 7
                val minSpeechLen = (SAMPLE_RATE * 0.35).toInt()
                val trailingSilenceCutoff = (SAMPLE_RATE * 0.90).toInt()

                recorder.startRecording()

                while (serviceScope.isActive && _isRunning.value && !isTemporarilyPaused) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) {
                        delay(40L)
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val v = chunk[i] / 32768.0
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read.coerceAtLeast(1))

                    if (!hasSpeechOnset) {
                        for (i in 0 until read) {
                            if (preRoll.size >= SAMPLE_RATE / 2) preRoll.removeFirst()
                            preRoll.addLast(chunk[i])
                        }
                        if (rms > 0.015) {
                            hasSpeechOnset = true
                            trailingSilence = 0
                            speechSamples.clear()
                            speechSamples.addAll(preRoll)
                        }
                    } else {
                        for (i in 0 until read) {
                            if (speechSamples.size < maxSpeechLen) {
                                speechSamples.add(chunk[i])
                            }
                        }
                        if (rms > 0.008) {
                            trailingSilence = 0
                        } else {
                            trailingSilence += read
                        }

                        if (trailingSilence >= trailingSilenceCutoff || speechSamples.size >= maxSpeechLen) {
                            break
                        }
                    }
                }

                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                recorder = null

                if (hasSpeechOnset && speechSamples.size >= minSpeechLen && !isTemporarilyPaused) {
                    handleCapturedSpeechSegment(speechSamples.toShortArray())
                }
            } catch (se: SecurityException) {
                Log.w(TAG, "Microphone permission revoked while monitoring", se)
                break
            } catch (e: Exception) {
                Log.w(TAG, "Wake loop iteration warning: ${e.message}")
                delay(1200L)
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                micHardwareActive.set(false)
            }
        }
    }

    private suspend fun handleCapturedSpeechSegment(samples: ShortArray) {
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: SystemAssistantHelper.getSavedUserId(this)
        val wakePhrase = SystemAssistantHelper.getSavedWakePhrase(this)

        if (uid.isNotBlank()) {
            val vpm = VoicePrintManager(applicationContext, uid)
            val (approved, score) = vpm.verifyPcmSamples(samples)
            if (!approved) {
                Log.d(TAG, "Background speech ignored by Voice Guard (score=$score)")
                return
            }
        }

        val wav = VoicePrintMath.encodeWav(samples)
        val userKey = if (uid.isNotBlank()) UserApiKeyStore(applicationContext, uid).getApiKey() else null
        val transcript = runCatching {
            aiService.transcribeAndUnderstandAudio(wav, "audio/wav", userKey)
        }.getOrNull()?.trim().orEmpty()

        if (transcript.isBlank() || transcript.equals("EMPTY", ignoreCase = true)) return

        val wakeMatch = WakePhraseMath.extractCommandAfterWakePhrase(transcript, wakePhrase)
        if (!wakeMatch.matchedWakePhrase) {
            return
        }

        wakeScreenBriefly()
        val assistIntent = Intent(this, LeviAssistActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(LeviAssistActivity.EXTRA_FROM_WAKE, true)
            if (wakeMatch.commandText.isNotBlank()) {
                putExtra(LeviAssistActivity.EXTRA_PENDING_COMMAND, wakeMatch.commandText)
            } else {
                putExtra(LeviAssistActivity.EXTRA_START_LISTENING, true)
            }
        }
        startActivity(assistIntent)
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (!pm.isInteractive) {
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "leviai:WakeWordLight"
                )
                wl.acquire(5000L)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Screen wake warning: ${e.message}")
        }
    }

    private fun createAudioRecord(minBuf: Int): AudioRecord {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT
        )
        for (src in sources) {
            try {
                val rec = AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            } catch (se: SecurityException) {
                throw se
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Microphone unavailable")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.background_service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Hey Levi hands-free voice wake running in the background"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val askIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, LeviAssistActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(LeviAssistActivity.EXTRA_START_LISTENING, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, LeviBackgroundVoiceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Levi AI Background Wake")
            .setContentText(statusText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(askIntent)
            .addAction(0, "Ask Levi", askIntent)
            .addAction(0, "Stop", stopIntent)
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
