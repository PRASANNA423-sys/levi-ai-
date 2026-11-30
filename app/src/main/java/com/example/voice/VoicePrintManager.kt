package com.example.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

data class VoiceGuardStatus(
    val isEnrolled: Boolean = false,
    val guardEnabled: Boolean = false,
    val enrolledSampleCount: Int = 0,
    val lastVerificationScore: Float? = null,
    val lastVerifiedSpeaker: Boolean? = null
)

/**
 * On-device Owner Voice Guard (Siri-style acoustic speaker verification).
 * Bound to the authenticated user's Firebase UID so only the enrolled owner can trigger
 * Levi AI voice commands when Voice Guard is active.
 */
class VoicePrintManager(
    context: Context,
    private val userId: String = "default"
) {
    companion object {
        private const val TAG = "VoicePrintManager"
        private const val PREFS_NAME = "levi_voice_guard_prefs"
        private const val SAMPLE_RATE = 16000
        private const val VERIFY_THRESHOLD = 0.72f
    }

    private val vectorKey = "enrolled_vector_$userId"
    private val enabledKey = "guard_enabled_$userId"
    private val sampleCountKey = "enrolled_count_$userId"

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<VoiceGuardStatus> = _status.asStateFlow()

    private val _enrollmentAmplitude = MutableStateFlow(0f)
    val enrollmentAmplitude: StateFlow<Float> = _enrollmentAmplitude.asStateFlow()

    private val _enrollmentProgress = MutableStateFlow(0f)
    val enrollmentProgress: StateFlow<Float> = _enrollmentProgress.asStateFlow()

    @Volatile
    private var stopCaptureRequested = false

    private fun loadStatus(): VoiceGuardStatus {
        val enrolled = !prefs.getString(vectorKey, null).isNullOrBlank()
        val enabled = prefs.getBoolean(enabledKey, false) && enrolled
        val count = if (enrolled) prefs.getInt(sampleCountKey, 1) else 0
        return VoiceGuardStatus(
            isEnrolled = enrolled,
            guardEnabled = enabled,
            enrolledSampleCount = count
        )
    }

    fun setGuardEnabled(enabled: Boolean) {
        val hasVector = !prefs.getString(vectorKey, null).isNullOrBlank()
        val effective = enabled && hasVector
        prefs.edit().putBoolean(enabledKey, effective).apply()
        _status.value = _status.value.copy(guardEnabled = effective)
    }

    fun clearEnrollment() {
        prefs.edit()
            .remove(vectorKey)
            .remove(sampleCountKey)
            .putBoolean(enabledKey, false)
            .apply()
        _status.value = VoiceGuardStatus(isEnrolled = false, guardEnabled = false, enrolledSampleCount = 0)
    }

    fun stopCurrentRecordingEarly() {
        stopCaptureRequested = true
    }

    /**
     * Captures a guided speech sample (up to 4.5s, auto-completes shortly after the user finishes
     * speaking at least ~1.1s of voiced speech, or when stopped early).
     */
    suspend fun recordEnrollmentSample(maxDurationMs: Long = 4500L): Result<FloatArray> =
        withContext(Dispatchers.IO) {
            try {
                stopCaptureRequested = false
                _enrollmentAmplitude.value = 0.05f
                _enrollmentProgress.value = 0f
                val samples = captureSmartSpeechSamples(maxDurationMs = maxDurationMs) { amp, progress ->
                    _enrollmentAmplitude.value = amp
                    _enrollmentProgress.value = progress
                }
                _enrollmentAmplitude.value = 0f
                _enrollmentProgress.value = 1f
                val vector = extractAcousticVector(samples)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Could not detect clear speech. Speak normally into the microphone and try again.")
                    )
                Result.success(vector)
            } catch (e: SecurityException) {
                _enrollmentAmplitude.value = 0f
                _enrollmentProgress.value = 0f
                Result.failure(IllegalStateException("Microphone permission is required to record your voice."))
            } catch (e: Exception) {
                _enrollmentAmplitude.value = 0f
                _enrollmentProgress.value = 0f
                Log.e(TAG, "Enrollment sample capture failed", e)
                Result.failure(e)
            }
        }

    /**
     * Runs a quick live microphone verification test against the enrolled vocal fingerprint.
     */
    suspend fun testVoiceMatch(): Result<Pair<Boolean, Float>> = withContext(Dispatchers.IO) {
        try {
            stopCaptureRequested = false
            _enrollmentAmplitude.value = 0.05f
            _enrollmentProgress.value = 0f
            val samples = captureSmartSpeechSamples(maxDurationMs = 3500L) { amp, progress ->
                _enrollmentAmplitude.value = amp
                _enrollmentProgress.value = progress
            }
            _enrollmentAmplitude.value = 0f
            _enrollmentProgress.value = 0f
            val (approved, score) = verifyPcmSamples(samples)
            if (score == 0f) {
                Result.failure(IllegalStateException("No speech detected. Speak clearly and try again."))
            } else {
                Result.success(approved to score)
            }
        } catch (e: SecurityException) {
            _enrollmentAmplitude.value = 0f
            Result.failure(IllegalStateException("Microphone permission is required to test your voice."))
        } catch (e: Exception) {
            _enrollmentAmplitude.value = 0f
            Result.failure(e)
        }
    }

    /**
     * Averages multiple recorded phrase vectors into one L2-normalized vocal fingerprint
     * bound to the authenticated user and activates Owner Voice Guard.
     */
    fun commitEnrolledSamples(vectors: List<FloatArray>): Result<VoiceGuardStatus> {
        if (vectors.isEmpty()) {
            return Result.failure(IllegalStateException("No voice samples recorded."))
        }
        val dim = vectors.first().size
        val validVectors = vectors.filter { it.size == dim }
        if (validVectors.isEmpty()) {
            return Result.failure(IllegalStateException("Invalid voice sample dimensions."))
        }

        val centroid = computeCentroid(validVectors)
            ?: return Result.failure(IllegalStateException("Invalid voice sample dimensions."))

        val json = JSONObject().apply {
            put("userId", userId)
            put("samples", validVectors.size)
            put("features", JSONArray(centroid.map { it.toDouble() }))
        }.toString()

        prefs.edit()
            .putString(vectorKey, json)
            .putInt(sampleCountKey, validVectors.size)
            .putBoolean(enabledKey, true)
            .apply()

        val updated = VoiceGuardStatus(
            isEnrolled = true,
            guardEnabled = true,
            enrolledSampleCount = validVectors.size,
            lastVerificationScore = 1.0f,
            lastVerifiedSpeaker = true
        )
        _status.value = updated
        return Result.success(updated)
    }

    suspend fun enrollOwnerVoice(): Result<VoiceGuardStatus> {
        val sampleRes = recordEnrollmentSample(maxDurationMs = 3500L)
        return sampleRes.fold(
            onSuccess = { vec -> commitEnrolledSamples(listOf(vec)) },
            onFailure = { Result.failure(it) }
        )
    }

    internal fun computeCentroid(vectors: List<FloatArray>): FloatArray? =
        VoicePrintMath.computeCentroid(vectors)

    internal fun verifyAgainstVector(enrolled: FloatArray, samples: ShortArray): Pair<Boolean, Float> =
        VoicePrintMath.verifyAgainstVector(enrolled, samples)

    /**
     * Verifies whether raw PCM 16kHz mono samples match the authenticated owner's enrolled voiceprint.
     */
    fun verifyPcmSamples(samples: ShortArray): Pair<Boolean, Float> {
        val current = _status.value
        if (!current.guardEnabled || !current.isEnrolled) {
            return true to 1.0f
        }
        val enrolled = readEnrolledVector() ?: return true to 1.0f
        val (approved, similarity) = verifyAgainstVector(enrolled, samples)
        _status.value = current.copy(
            lastVerificationScore = similarity,
            lastVerifiedSpeaker = approved
        )
        return approved to similarity
    }

    private fun readEnrolledVector(): FloatArray? {
        val raw = prefs.getString(vectorKey, null) ?: return null
        return try {
            val arr = JSONObject(raw).getJSONArray("features")
            FloatArray(arr.length()) { idx -> arr.getDouble(idx).toFloat() }
        } catch (_: Exception) {
            null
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
            } catch (_: SecurityException) {
                throw SecurityException("Microphone permission required.")
            } catch (_: Exception) {
            }
        }
        throw IllegalStateException("Microphone hardware unavailable.")
    }

    private fun captureSmartSpeechSamples(
        maxDurationMs: Long,
        onProgress: (Float, Float) -> Unit
    ): ShortArray {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = createAudioRecord(minBuf)
        val maxSamples = ((SAMPLE_RATE * maxDurationMs) / 1000L).toInt()
        val out = ShortArray(maxSamples)
        var offset = 0
        val chunk = ShortArray((minBuf / 2).coerceAtLeast(512))

        var voicedSamples = 0
        var silenceAfterSpeechSamples = 0
        val minRequiredVoiced = (SAMPLE_RATE * 0.95).toInt()
        val trailingSilenceTrigger = (SAMPLE_RATE * 0.70).toInt()

        try {
            recorder.startRecording()
            while (offset < maxSamples && !stopCaptureRequested) {
                val read = recorder.read(chunk, 0, minOf(chunk.size, maxSamples - offset))
                if (read > 0) {
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = chunk[i]
                        out[offset + i] = s
                        val v = s / 32768.0
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read)
                    if (rms > 0.005) {
                        voicedSamples += read
                        silenceAfterSpeechSamples = 0
                    } else if (voicedSamples > minRequiredVoiced / 2) {
                        silenceAfterSpeechSamples += read
                    }

                    val amp = (rms.toFloat() * 7.5f).coerceIn(0.06f, 1f)
                    val timeProgress = offset.toFloat() / maxSamples.toFloat()
                    val speechProgress = voicedSamples.toFloat() / minRequiredVoiced.toFloat()
                    onProgress(amp, maxOf(timeProgress, speechProgress * 0.75f).coerceIn(0f, 1f))

                    offset += read

                    if (voicedSamples >= minRequiredVoiced && silenceAfterSpeechSamples >= trailingSilenceTrigger) {
                        break
                    }
                } else {
                    break
                }
            }
        } finally {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
        }
        return out.copyOf(offset)
    }

    fun extractAcousticVector(samples: ShortArray): FloatArray? =
        VoicePrintMath.extractAcousticVector(samples)

    fun encodeWav(samples: ShortArray): ByteArray =
        VoicePrintMath.encodeWav(samples)
}

internal object VoicePrintMath {
    const val SAMPLE_RATE = 16000
    const val VERIFY_THRESHOLD = 0.72f

    fun computeCentroid(vectors: List<FloatArray>): FloatArray? {
        if (vectors.isEmpty()) return null
        val dim = vectors.first().size
        val valid = vectors.filter { it.size == dim }
        if (valid.isEmpty()) return null
        val centroid = FloatArray(dim)
        for (vec in valid) {
            for (i in 0 until dim) {
                centroid[i] += vec[i]
            }
        }
        for (i in 0 until dim) {
            centroid[i] /= valid.size.toFloat()
        }
        normalizeL2(centroid)
        return centroid
    }

    fun verifyAgainstVector(enrolled: FloatArray, samples: ShortArray): Pair<Boolean, Float> {
        val candidate = extractAcousticVector(samples) ?: return false to 0f
        val similarity = cosineSimilarity(enrolled, candidate).coerceIn(0f, 1f)
        val approved = similarity >= VERIFY_THRESHOLD
        return approved to similarity
    }

    /**
     * Extracts active voiced frames via energy VAD, peak-normalizes the speech signal, and computes
     * a mean-centered 14-band spectral timbre + pitch-shape vocal fingerprint.
     */
    fun extractAcousticVector(samples: ShortArray): FloatArray? {
        if (samples.size < 2400) return null

        val frameLen = 320 // 20ms at 16kHz
        val frameCount = samples.size / frameLen
        if (frameCount == 0) return null

        val frameRms = DoubleArray(frameCount)
        var peakRms = 0.0
        for (f in 0 until frameCount) {
            val start = f * frameLen
            var sumSq = 0.0
            for (i in 0 until frameLen) {
                val v = samples[start + i] / 32768.0
                sumSq += v * v
            }
            val rms = sqrt(sumSq / frameLen)
            frameRms[f] = rms
            if (rms > peakRms) peakRms = rms
        }

        // Low floor (0.003) supports speaking comfortably at arm's length on real phone mics
        if (peakRms < 0.003) return null

        val vadThreshold = maxOf(0.0022, peakRms * 0.14)
        val voicedList = ArrayList<Short>(samples.size)
        var maxSampleAbs = 1

        for (f in 0 until frameCount) {
            if (frameRms[f] >= vadThreshold) {
                val start = f * frameLen
                for (i in 0 until frameLen) {
                    val s = samples[start + i]
                    voicedList.add(s)
                    val a = abs(s.toInt())
                    if (a > maxSampleAbs) maxSampleAbs = a
                }
            }
        }

        // Require at least ~0.25s of active speech
        if (voicedList.size < 4000) return null

        val scale = 16000.0 / maxSampleAbs.toDouble()
        val voiced = ShortArray(voicedList.size) { idx ->
            (voicedList[idx] * scale).toInt().coerceIn(-32767, 32767).toShort()
        }

        // 14 Mel-spaced Goertzel bands spanning human fundamental pitch & vocal tract formants (100Hz..3600Hz)
        val bandFreqs = doubleArrayOf(
            105.0, 165.0, 240.0, 340.0, 480.0, 660.0, 900.0,
            1180.0, 1500.0, 1860.0, 2260.0, 2700.0, 3150.0, 3600.0
        )

        val windowSize = 1024
        val hop = 512
        val bandAccum = DoubleArray(bandFreqs.size)
        var windowCount = 0
        var offset = 0

        while (offset + windowSize <= voiced.size) {
            bandFreqs.forEachIndexed { idx, freq ->
                bandAccum[idx] += goertzelPower(voiced, offset, windowSize, freq, SAMPLE_RATE.toDouble())
            }
            windowCount++
            offset += hop
        }

        if (windowCount == 0) {
            bandFreqs.forEachIndexed { idx, freq ->
                bandAccum[idx] = goertzelPower(voiced, 0, voiced.size, freq, SAMPLE_RATE.toDouble())
            }
            windowCount = 1
        }

        val logBands = DoubleArray(bandFreqs.size)
        var meanLog = 0.0
        for (i in bandFreqs.indices) {
            val avgPower = bandAccum[i] / windowCount
            val logEnergy = ln(1.0 + avgPower * 16.0)
            logBands[i] = logEnergy
            meanLog += logEnergy
        }
        meanLog /= bandFreqs.size.toDouble()

        // Mean-centered spectral shape vector (phrase-tolerant and volume-invariant)
        val features = FloatArray(bandFreqs.size)
        for (i in bandFreqs.indices) {
            features[i] = (logBands[i] - meanLog).toFloat()
        }

        normalizeL2(features)
        return features
    }

    fun normalizeL2(vec: FloatArray) {
        var norm = 0.0
        for (v in vec) norm += v * v
        val denom = sqrt(norm).toFloat().coerceAtLeast(1e-6f)
        for (i in vec.indices) vec[i] /= denom
    }

    private fun goertzelPower(
        samples: ShortArray,
        offset: Int,
        length: Int,
        targetFreq: Double,
        sampleRate: Double
    ): Double {
        val k = (0.5 + (length * targetFreq) / sampleRate).toInt()
        val omega = (2.0 * Math.PI * k) / length
        val coeff = 2.0 * cos(omega)
        var q0: Double
        var q1 = 0.0
        var q2 = 0.0
        for (i in 0 until length) {
            val s = samples[offset + i] / 32768.0
            q0 = coeff * q1 - q2 + s
            q2 = q1
            q1 = q0
        }
        val real = q1 - q2 * cos(omega)
        val imag = q2 * sin(omega)
        return sqrt(real * real + imag * imag) / length
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0.0
        var magA = 0.0
        var magB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            magA += a[i] * a[i]
            magB += b[i] * b[i]
        }
        val denom = sqrt(magA) * sqrt(magB)
        return if (denom <= 1e-8) 0f else (dot / denom).toFloat()
    }

    fun encodeWav(samples: ShortArray): ByteArray {
        val dataSize = samples.size * 2
        val totalSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(totalSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1.toShort())
            putShort(1.toShort())
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)
            putShort(2.toShort())
            putShort(16.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }
        out.write(header.array())
        val pcmBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) pcmBuf.putShort(s)
        out.write(pcmBuf.array())
        return out.toByteArray()
    }
}
