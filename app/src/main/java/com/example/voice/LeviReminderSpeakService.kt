package com.example.voice

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * Lightweight background speech service invoked when an opt-in meal or tablet reminder fires.
 * Speaks the reminder in English or simple spoken Tamil and stops itself immediately after completion.
 */
class LeviReminderSpeakService : Service() {

    companion object {
        const val EXTRA_MESSAGE = "extra_message"
        const val EXTRA_USE_TAMIL = "extra_use_tamil"
    }

    private var tts: TextToSpeech? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable { stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val message = intent?.getStringExtra(EXTRA_MESSAGE)?.trim().orEmpty()
        val useTamil = intent?.getBooleanExtra(EXTRA_USE_TAMIL, false) ?: false

        if (message.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        mainHandler.removeCallbacks(timeoutRunnable)
        mainHandler.postDelayed(timeoutRunnable, 14_000L)

        runCatching {
            tts?.stop()
            tts?.shutdown()
        }

        tts = TextToSpeech(applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                if (useTamil) {
                    var res = tts?.setLanguage(Locale("ta", "IN")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        res = tts?.setLanguage(Locale("ta")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                    }
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts?.setLanguage(Locale.getDefault())
                    }
                    tts?.setSpeechRate(0.95f)
                } else {
                    tts?.setLanguage(Locale.getDefault())
                    tts?.setSpeechRate(1.02f)
                }

                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { stopSelf(startId) }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { stopSelf(startId) }
                    }
                })

                val res = tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
                if (res != TextToSpeech.SUCCESS) {
                    stopSelf(startId)
                }
            } else {
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(timeoutRunnable)
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        super.onDestroy()
    }
}
