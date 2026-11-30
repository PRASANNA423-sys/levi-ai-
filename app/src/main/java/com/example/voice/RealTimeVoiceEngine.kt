package com.example.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

enum class VoiceLiveStage {
    IDLE,
    LISTENING,
    HEARING_SPEECH,
    VERIFYING_VOICE
}

class RealTimeVoiceEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val voicePrintManager: VoicePrintManager,
    @Suppress("unused")
    private val onTranscriptFinalized: (String) -> Unit,
    private val onAudioClipRecorded: (ByteArray, Boolean, Float) -> Unit,
    private val onSpeechPlaybackDone: () -> Unit,
    private val onEngineError: (String) -> Unit,
    private val onTranscribeClipRecorded: (ByteArray) -> Unit = {}
) {
    companion object {
        private const val TAG = "RealTimeVoiceEngine"
        private const val SAMPLE_RATE = 16000
        const val SINGLE_VOICE_MODEL = "gemini-4-hydrogen"
    }

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _liveStage = MutableStateFlow(VoiceLiveStage.IDLE)
    val liveStage: StateFlow<VoiceLiveStage> = _liveStage.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private var pcmRecordJob: Job? = null
    private var speakingWatchdogJob: Job? = null
    private var listenInitJob: Job? = null
    private val pcmBuffer = mutableListOf<Short>()
    @Volatile
    private var activeCaptureIsTranscribeOnly: Boolean = false

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        initTextToSpeech()
    }

    private fun initTextToSpeech() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val result = tts?.setLanguage(Locale.getDefault())
                    ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                        result != TextToSpeech.LANG_NOT_SUPPORTED
                    tts?.setSpeechRate(1.03f)
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            _isSpeaking.value = true
                        }

                        override fun onDone(utteranceId: String?) {
                            speakingWatchdogJob?.cancel()
                            _isSpeaking.value = false
                            scope.launch(Dispatchers.Main) {
                                onSpeechPlaybackDone()
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            speakingWatchdogJob?.cancel()
                            _isSpeaking.value = false
                            scope.launch(Dispatchers.Main) {
                                onSpeechPlaybackDone()
                            }
                        }
                    })
                } else {
                    Log.w(TAG, "TTS init failed with status $status")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "TTS unavailable: ${e.message}")
        }
    }

    /**
     * Single-model Gemini 4 voice pipeline:
     * 1) Pauses background wake monitoring and awaits hardware mic release.
     * 2) Captures 16kHz PCM audio and processes speech exclusively through Gemini 4 Hydrogen
     *    (with optional Owner Voice Guard speaker check when enrolled).
     */
    fun startListening() {
        stopSpeaking()
        listenInitJob?.cancel()
        activeCaptureIsTranscribeOnly = false
        _partialTranscript.value = ""
        _amplitude.value = 0.08f
        _liveStage.value = VoiceLiveStage.LISTENING

        listenInitJob = scope.launch(Dispatchers.Main) {
            LeviBackgroundVoiceService.pauseAndAwaitMicRelease()
            startPcmCapture()
        }
    }

    fun startTranscribeCapture() {
        stopListening()
        stopSpeaking()
        listenInitJob?.cancel()
        activeCaptureIsTranscribeOnly = true
        _partialTranscript.value = "Listening for transcription ($SINGLE_VOICE_MODEL)…"
        _amplitude.value = 0.08f
        _liveStage.value = VoiceLiveStage.LISTENING
        listenInitJob = scope.launch(Dispatchers.Main) {
            LeviBackgroundVoiceService.pauseAndAwaitMicRelease()
            startPcmCapture()
        }
    }

    fun stopListening() {
        listenInitJob?.cancel()
        if (!_isListening.value && pcmRecordJob == null) {
            _liveStage.value = VoiceLiveStage.IDLE
            LeviBackgroundVoiceService.isTemporarilyPaused = false
            return
        }
        _isListening.value = false
        _amplitude.value = 0f

        if (pcmRecordJob != null) {
            finalizePcmCapture()
        } else {
            _liveStage.value = VoiceLiveStage.IDLE
            LeviBackgroundVoiceService.isTemporarilyPaused = false
        }
    }

    private fun createAudioRecord(minBuf: Int): AudioRecord {
        val sources = listOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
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
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec
                }
                rec.release()
            } catch (se: SecurityException) {
                throw se
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Microphone hardware unavailable.")
    }

    private fun startPcmCapture() {
        synchronized(pcmBuffer) {
            pcmBuffer.clear()
        }
        _isListening.value = true
        _liveStage.value = VoiceLiveStage.LISTENING
        pcmRecordJob?.cancel()
        pcmRecordJob = scope.launch(Dispatchers.IO) {
            var recorder: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                recorder = createAudioRecord(minBuf)
                val chunk = ShortArray((minBuf / 2).coerceAtLeast(512))
                recorder.startRecording()

                var speechSamples = 0
                var silenceSamplesAfterSpeech = 0
                var noSpeechSamples = 0
                val minSpeechSamples = (SAMPLE_RATE * 0.40).toInt()
                val trailingSilenceSamples = (SAMPLE_RATE * 1.15).toInt()
                val initialTimeoutSamples = SAMPLE_RATE * 7 // 7s wait if user says nothing at all
                var naturalAutoEnd = false
                var silentTimeout = false

                while (isActive && _isListening.value) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        var bufferFull = false
                        synchronized(pcmBuffer) {
                            for (i in 0 until read) {
                                if (pcmBuffer.size >= SAMPLE_RATE * 15) {
                                    bufferFull = true
                                    break
                                }
                                val s = chunk[i]
                                pcmBuffer.add(s)
                                val v = s / 32768.0
                                sumSq += v * v
                            }
                        }

                        val rms = sqrt(sumSq / read.coerceAtLeast(1))
                        _amplitude.value = (rms.toFloat() * 7.5f).coerceIn(0.06f, 1f)

                        if (rms > 0.004) {
                            speechSamples += read
                            silenceSamplesAfterSpeech = 0
                            if (speechSamples >= (SAMPLE_RATE * 0.12).toInt()) {
                                _liveStage.value = VoiceLiveStage.HEARING_SPEECH
                            }
                        } else {
                            if (speechSamples >= minSpeechSamples) {
                                silenceSamplesAfterSpeech += read
                            } else {
                                noSpeechSamples += read
                            }
                        }

                        val autoEndSpeech = speechSamples >= minSpeechSamples &&
                            silenceSamplesAfterSpeech >= trailingSilenceSamples
                        val initialSilenceTimeout = speechSamples < minSpeechSamples &&
                            noSpeechSamples >= initialTimeoutSamples

                        if (initialSilenceTimeout) {
                            silentTimeout = true
                            break
                        }
                        if (bufferFull || autoEndSpeech) {
                            naturalAutoEnd = true
                            break
                        }
                    }
                }

                if (silentTimeout) {
                    synchronized(pcmBuffer) { pcmBuffer.clear() }
                    withContext(Dispatchers.Main) {
                        pcmRecordJob = null
                        _isListening.value = false
                        _amplitude.value = 0f
                        _liveStage.value = VoiceLiveStage.IDLE
                        LeviBackgroundVoiceService.isTemporarilyPaused = false
                        onEngineError("Didn't hear anything — tap the orb and speak right away.")
                    }
                } else if (naturalAutoEnd) {
                    withContext(Dispatchers.Main) {
                        pcmRecordJob = null
                        _isListening.value = false
                        _amplitude.value = 0f
                        finalizePcmCapture(existingJob = null)
                    }
                }
            } catch (e: SecurityException) {
                withContext(Dispatchers.Main) {
                    pcmRecordJob = null
                    _isListening.value = false
                    _amplitude.value = 0f
                    _liveStage.value = VoiceLiveStage.IDLE
                    LeviBackgroundVoiceService.isTemporarilyPaused = false
                    onEngineError("Microphone permission is required.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "PCM capture failed", e)
                withContext(Dispatchers.Main) {
                    pcmRecordJob = null
                    _isListening.value = false
                    _amplitude.value = 0f
                    _liveStage.value = VoiceLiveStage.IDLE
                    LeviBackgroundVoiceService.isTemporarilyPaused = false
                    onEngineError("Could not capture audio: ${e.localizedMessage}")
                }
            } finally {
                try {
                    recorder?.stop()
                } catch (_: Exception) {
                }
                recorder?.release()
            }
        }
    }

    private fun finalizePcmCapture(existingJob: Job? = pcmRecordJob) {
        pcmRecordJob = null
        _liveStage.value = VoiceLiveStage.VERIFYING_VOICE
        scope.launch(Dispatchers.IO) {
            existingJob?.cancel()
            existingJob?.join()
            val samples = synchronized(pcmBuffer) {
                val arr = pcmBuffer.toShortArray()
                pcmBuffer.clear()
                arr
            }
            if (samples.size < 3200) {
                withContext(Dispatchers.Main) {
                    _liveStage.value = VoiceLiveStage.IDLE
                    LeviBackgroundVoiceService.isTemporarilyPaused = false
                    onEngineError("Audio clip was too short. Tap mic and speak clearly.")
                }
                return@launch
            }

            val transcribeOnly = activeCaptureIsTranscribeOnly
            activeCaptureIsTranscribeOnly = false
            val wavBytes = voicePrintManager.encodeWav(samples)
            if (transcribeOnly) {
                withContext(Dispatchers.Main) {
                    _partialTranscript.value = ""
                    _liveStage.value = VoiceLiveStage.IDLE
                    LeviBackgroundVoiceService.isTemporarilyPaused = false
                    onTranscribeClipRecorded(wavBytes)
                }
            } else {
                val (approved, score) = voicePrintManager.verifyPcmSamples(samples)
                withContext(Dispatchers.Main) {
                    _liveStage.value = VoiceLiveStage.IDLE
                    LeviBackgroundVoiceService.isTemporarilyPaused = false
                    onAudioClipRecorded(wavBytes, approved, score)
                }
            }
        }
    }

    fun speak(text: String, useTamil: Boolean = false): Boolean {
        val clean = text
            .replace("**", "")
            .replace("###", "")
            .replace("`", "")
            .trim()
        if (!ttsReady || clean.isBlank()) {
            _isSpeaking.value = false
            return false
        }
        runCatching {
            if (useTamil) {
                var langRes = tts?.setLanguage(Locale("ta", "IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    langRes = tts?.setLanguage(Locale("ta")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                }
                if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
                tts?.setSpeechRate(0.95f)
            } else {
                tts?.setLanguage(Locale.getDefault())
                tts?.setSpeechRate(1.03f)
            }
        }
        speakingWatchdogJob?.cancel()
        _isSpeaking.value = true
        val status = tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
        if (status != TextToSpeech.SUCCESS) {
            _isSpeaking.value = false
            return false
        }
        speakingWatchdogJob = scope.launch(Dispatchers.Main) {
            delay(12_000L)
            if (_isSpeaking.value) {
                _isSpeaking.value = false
                onSpeechPlaybackDone()
            }
        }
        return true
    }

    fun stopSpeaking() {
        speakingWatchdogJob?.cancel()
        _isSpeaking.value = false
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
    }

    fun release() {
        listenInitJob?.cancel()
        speakingWatchdogJob?.cancel()
        pcmRecordJob?.cancel()
        LeviBackgroundVoiceService.isTemporarilyPaused = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
    }
}
