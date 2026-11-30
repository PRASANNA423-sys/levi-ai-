package com.example.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R

/**
 * Receives scheduled meal & tablet alarms (only when the active user explicitly enabled
 * the Opt-In Daily Schedule), posts a high-priority notification using the device's real
 * current time, triggers Tamil or English TTS speech, and schedules tomorrow's alarm.
 */
class LeviScheduleReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "LeviScheduleReceiver"
        private const val CHANNEL_ID = "levi_daily_schedule"
        private const val ACTION_EXACT_ALARM_CHANGED = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val activeUid = intent.getStringExtra(DailyRoutineScheduler.EXTRA_USER_ID)
            ?.takeIf { it.isNotBlank() }
            ?: DailyScheduleStore.getActiveUserId(context)

        if (activeUid.isBlank()) return

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_EXACT_ALARM_CHANGED -> {
                DailyRoutineScheduler.rescheduleAll(context, activeUid)
            }

            DailyRoutineScheduler.ACTION_DAILY_ROUTINE_ALARM -> {
                val itemId = intent.getStringExtra(DailyRoutineScheduler.EXTRA_ITEM_ID) ?: return
                val store = DailyScheduleStore(context, activeUid)
                val config = store.load()
                if (!config.isEnabled) return

                val item = config.items.firstOrNull { it.id == itemId && it.enabled } ?: return
                val now = System.currentTimeMillis()
                val speechText = DailyScheduleMath.formatAlertSpeech(
                    item = item,
                    nowMillis = now,
                    isTamil = config.tamilEnabled
                )

                store.save(config.copy(lastFiredAlert = speechText))
                postScheduleNotification(context, item.title, speechText, item.id.hashCode())

                runCatching {
                    val speakIntent = Intent(context, LeviReminderSpeakService::class.java).apply {
                        putExtra(LeviReminderSpeakService.EXTRA_MESSAGE, speechText)
                        putExtra(LeviReminderSpeakService.EXTRA_USE_TAMIL, config.tamilEnabled)
                    }
                    context.startService(speakIntent)
                }.onFailure {
                    Log.w(TAG, "Reminder TTS service start skipped by OS background limit: ${it.message}")
                }

                DailyRoutineScheduler.rescheduleAll(context, activeUid)
            }
        }
    }

    private fun postScheduleNotification(
        context: Context,
        title: String,
        body: String,
        notificationId: Int
    ) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.schedule_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Opt-in daily meal and tablet schedule alerts"
            }
            mgr.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            context,
            notificationId,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Levi Daily Routine • $title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        runCatching { mgr.notify(notificationId, notification) }
    }
}
