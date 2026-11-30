package com.example.voice

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

enum class MealAnchor(val label: String, val tamilPhrase: String) {
    FIXED_TIME("Fixed Clock Time", "தினமும்"),
    BEFORE_BREAKFAST("Before Breakfast", "காலை சாப்பாட்டுக்கு முன்னாடி"),
    AFTER_BREAKFAST("After Breakfast", "காலை சாப்பாட்டுக்கு அப்புறம்"),
    BEFORE_LUNCH("Before Lunch", "மதிய சாப்பாட்டுக்கு முன்னாடி"),
    AFTER_LUNCH("After Lunch", "மதிய சாப்பாட்டுக்கு அப்புறம்"),
    BEFORE_DINNER("Before Dinner", "இரவு சாப்பாட்டுக்கு முன்னாடி"),
    AFTER_DINNER("After Dinner", "இரவு சாப்பாட்டுக்கு அப்புறம்");

    companion object {
        fun fromRaw(raw: String?): MealAnchor =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: FIXED_TIME
    }
}

enum class DailyScheduleKind(val label: String) {
    MEAL("Meal"),
    TABLET("Tablet"),
    CUSTOM("Routine");

    companion object {
        fun fromRaw(raw: String?): DailyScheduleKind =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CUSTOM
    }
}

data class DailyScheduleItem(
    val id: String,
    val title: String,
    val kind: DailyScheduleKind,
    val anchor: MealAnchor = MealAnchor.FIXED_TIME,
    val offsetMinutes: Int = 0,
    val fixedMinutes: Int = 8 * 60,
    val enabled: Boolean = true
)

data class DailyScheduleConfig(
    val isEnabled: Boolean = false, // Strictly opt-in per user!
    val tamilEnabled: Boolean = false,
    val breakfastMinutes: Int = 8 * 60,
    val lunchMinutes: Int = 13 * 60,
    val dinnerMinutes: Int = 20 * 60,
    val items: List<DailyScheduleItem> = emptyList(),
    val lastFiredAlert: String? = null
)

object DailyScheduleMath {

    fun defaultMealItems(breakfastMin: Int, lunchMin: Int, dinnerMin: Int): List<DailyScheduleItem> = listOf(
        DailyScheduleItem(
            id = "meal_breakfast",
            title = "Breakfast",
            kind = DailyScheduleKind.MEAL,
            anchor = MealAnchor.FIXED_TIME,
            offsetMinutes = 0,
            fixedMinutes = breakfastMin,
            enabled = true
        ),
        DailyScheduleItem(
            id = "meal_lunch",
            title = "Lunch",
            kind = DailyScheduleKind.MEAL,
            anchor = MealAnchor.FIXED_TIME,
            offsetMinutes = 0,
            fixedMinutes = lunchMin,
            enabled = true
        ),
        DailyScheduleItem(
            id = "meal_dinner",
            title = "Dinner",
            kind = DailyScheduleKind.MEAL,
            anchor = MealAnchor.FIXED_TIME,
            offsetMinutes = 0,
            fixedMinutes = dinnerMin,
            enabled = true
        )
    )

    fun resolveTriggerMinutes(item: DailyScheduleItem, config: DailyScheduleConfig): Int {
        val raw = when {
            item.id == "meal_breakfast" -> config.breakfastMinutes
            item.id == "meal_lunch" -> config.lunchMinutes
            item.id == "meal_dinner" -> config.dinnerMinutes
            item.anchor == MealAnchor.BEFORE_BREAKFAST -> config.breakfastMinutes - kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 15)
            item.anchor == MealAnchor.AFTER_BREAKFAST -> config.breakfastMinutes + kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 20)
            item.anchor == MealAnchor.BEFORE_LUNCH -> config.lunchMinutes - kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 15)
            item.anchor == MealAnchor.AFTER_LUNCH -> config.lunchMinutes + kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 20)
            item.anchor == MealAnchor.BEFORE_DINNER -> config.dinnerMinutes - kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 15)
            item.anchor == MealAnchor.AFTER_DINNER -> config.dinnerMinutes + kotlin.math.abs(item.offsetMinutes.takeIf { it != 0 } ?: 20)
            else -> item.fixedMinutes
        }
        return ((raw % 1440) + 1440) % 1440
    }

    fun computeNextTriggerEpochMillis(
        triggerMinutesOfDay: Int,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val clamped = ((triggerMinutesOfDay % 1440) + 1440) % 1440
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, clamped / 60)
            set(Calendar.MINUTE, clamped % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis + 1000L) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun formatMinutesOfDay(minutesOfDay: Int, isTamil: Boolean = false): String {
        val clamped = ((minutesOfDay % 1440) + 1440) % 1440
        val hour24 = clamped / 60
        val minute = clamped % 60
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        val minStr = String.format(Locale.US, "%02d", minute)
        if (isTamil) {
            val part = when {
                hour24 < 5 -> "அதிகாலை"
                hour24 < 12 -> "காலை"
                hour24 < 16 -> "மதியம்"
                hour24 < 19 -> "மாலை"
                else -> "இரவு"
            }
            return "$part $hour12:$minStr"
        }
        val amPm = if (hour24 < 12) "AM" else "PM"
        return "$hour12:$minStr $amPm"
    }

    fun formatRealPhoneClock(
        nowMillis: Long = System.currentTimeMillis(),
        isTamil: Boolean = false,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val minOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (isTamil) {
            formatMinutesOfDay(minOfDay, isTamil = true)
        } else {
            val timeFmt = SimpleDateFormat("h:mm a", Locale.US).apply { this.timeZone = timeZone }
            val dateFmt = SimpleDateFormat("EEEE, MMM d", Locale.US).apply { this.timeZone = timeZone }
            "${timeFmt.format(Date(nowMillis))} on ${dateFmt.format(Date(nowMillis))}"
        }
    }

    fun formatAlertSpeech(
        item: DailyScheduleItem,
        nowMillis: Long = System.currentTimeMillis(),
        isTamil: Boolean = false,
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val clockStr = formatRealPhoneClock(nowMillis, isTamil = isTamil, timeZone = timeZone)
        val cleanTitle = item.title.trim().ifBlank { "Reminder" }

        if (isTamil) {
            return when (item.kind) {
                DailyScheduleKind.MEAL -> {
                    val mealWord = when {
                        cleanTitle.contains("breakfast", ignoreCase = true) || item.id == "meal_breakfast" -> "காலை சாப்பாடு"
                        cleanTitle.contains("lunch", ignoreCase = true) || item.id == "meal_lunch" -> "மதிய சாப்பாடு"
                        cleanTitle.contains("dinner", ignoreCase = true) || item.id == "meal_dinner" -> "இரவு சாப்பாடு"
                        else -> cleanTitle
                    }
                    "சார், இப்போ போன்ல நேரம் $clockStr ஆகுது. சரியான நேரத்துல $mealWord சாப்பிடுங்க சார்."
                }
                DailyScheduleKind.TABLET -> {
                    val anchorDesc = if (item.anchor == MealAnchor.FIXED_TIME) "" else "${item.anchor.tamilPhrase} "
                    "சார், இப்போ போன்ல நேரம் $clockStr ஆகுது. ${anchorDesc}$cleanTitle மாத்திரை போட வேண்டிய நேரம் சார்."
                }
                DailyScheduleKind.CUSTOM -> {
                    "சார், இப்போ போன்ல நேரம் $clockStr ஆகுது. உங்க தினசரி நினைவூட்டல்: $cleanTitle."
                }
            }
        }

        return when (item.kind) {
            DailyScheduleKind.MEAL -> {
                val mealLower = cleanTitle.lowercase(Locale.US)
                "Sir, you need to eat $mealLower in time. The time is now $clockStr."
            }
            DailyScheduleKind.TABLET -> {
                val whenText = if (item.anchor == MealAnchor.FIXED_TIME) "" else " (${item.anchor.label.lowercase(Locale.US)})"
                "Sir, the time is now $clockStr. Please take your tablet$whenText: $cleanTitle."
            }
            DailyScheduleKind.CUSTOM -> {
                "Sir, the time is now $clockStr. Daily routine reminder: $cleanTitle."
            }
        }
    }
}

class DailyScheduleStore(context: Context, private val userId: String) {
    companion object {
        private const val PREFS_NAME = "levi_daily_schedule_prefs"
        private const val KEY_ACTIVE_UID = "active_schedule_uid"
        private const val PREFIX_CONFIG = "config_"

        fun getActiveUserId(context: Context): String =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_UID, "")
                .orEmpty()
                .ifBlank { SystemAssistantHelper.getSavedUserId(context) }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val key = "$PREFIX_CONFIG${userId.ifBlank { "default_local" }}"

    fun load(): DailyScheduleConfig {
        val raw = prefs.getString(key, null) ?: return DailyScheduleConfig(isEnabled = false)
        return runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        DailyScheduleItem(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            title = o.optString("title", "Reminder"),
                            kind = DailyScheduleKind.fromRaw(o.optString("kind")),
                            anchor = MealAnchor.fromRaw(o.optString("anchor")),
                            offsetMinutes = o.optInt("offsetMinutes", 0),
                            fixedMinutes = o.optInt("fixedMinutes", 8 * 60),
                            enabled = o.optBoolean("enabled", true)
                        )
                    )
                }
            }
            DailyScheduleConfig(
                isEnabled = obj.optBoolean("isEnabled", false),
                tamilEnabled = obj.optBoolean("tamilEnabled", false),
                breakfastMinutes = obj.optInt("breakfastMinutes", 8 * 60),
                lunchMinutes = obj.optInt("lunchMinutes", 13 * 60),
                dinnerMinutes = obj.optInt("dinnerMinutes", 20 * 60),
                items = items,
                lastFiredAlert = obj.optString("lastFiredAlert", "").takeIf { it.isNotBlank() }
            )
        }.getOrDefault(DailyScheduleConfig(isEnabled = false))
    }

    fun save(config: DailyScheduleConfig) {
        val arr = JSONArray()
        config.items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("kind", item.kind.name)
                    put("anchor", item.anchor.name)
                    put("offsetMinutes", item.offsetMinutes)
                    put("fixedMinutes", item.fixedMinutes)
                    put("enabled", item.enabled)
                }
            )
        }
        val obj = JSONObject().apply {
            put("isEnabled", config.isEnabled)
            put("tamilEnabled", config.tamilEnabled)
            put("breakfastMinutes", config.breakfastMinutes)
            put("lunchMinutes", config.lunchMinutes)
            put("dinnerMinutes", config.dinnerMinutes)
            put("items", arr)
            if (!config.lastFiredAlert.isNullOrBlank()) {
                put("lastFiredAlert", config.lastFiredAlert)
            }
        }
        prefs.edit()
            .putString(KEY_ACTIVE_UID, userId.ifBlank { "default_local" })
            .putString(key, obj.toString())
            .apply()
    }
}

object DailyRoutineScheduler {
    private const val TAG = "DailyRoutineScheduler"
    const val ACTION_DAILY_ROUTINE_ALARM = "com.example.voice.ACTION_DAILY_ROUTINE_ALARM"
    const val EXTRA_ITEM_ID = "extra_item_id"
    const val EXTRA_USER_ID = "extra_user_id"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    fun openExactAlarmSettings(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } else {
            false
        }
    }.getOrDefault(false)

    fun rescheduleAll(context: Context, userId: String) {
        val store = DailyScheduleStore(context, userId)
        val config = store.load()
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        // Cancel existing pending alarms for known items first
        config.items.forEach { item ->
            am.cancel(buildPendingIntent(context, userId, item.id))
        }

        if (!config.isEnabled) return

        val now = System.currentTimeMillis()
        val exactAllowed = canScheduleExactAlarms(context)
        config.items.filter { it.enabled }.forEach { item ->
            val triggerMin = DailyScheduleMath.resolveTriggerMinutes(item, config)
            val triggerAt = DailyScheduleMath.computeNextTriggerEpochMillis(triggerMin, now)
            val pi = buildPendingIntent(context, userId, item.id)
            runCatching {
                if (exactAllowed) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed scheduling routine '${item.title}': ${e.message}")
            }
        }
    }

    fun cancelAll(context: Context, userId: String) {
        val config = DailyScheduleStore(context, userId).load()
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        config.items.forEach { item ->
            am.cancel(buildPendingIntent(context, userId, item.id))
        }
    }

    private fun buildPendingIntent(context: Context, userId: String, itemId: String): PendingIntent {
        val intent = Intent(context, LeviScheduleReceiver::class.java).apply {
            action = ACTION_DAILY_ROUTINE_ALARM
            putExtra(EXTRA_ITEM_ID, itemId)
            putExtra(EXTRA_USER_ID, userId)
        }
        val requestCode = (userId + "|" + itemId).hashCode()
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
