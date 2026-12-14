package com.FreeRave.remindme.reminders

import android.content.Context
import android.content.SharedPreferences
import com.FreeRave.remindme.model.Reminder
import org.json.JSONObject

internal data class ReminderAlarm(
    val reminder: Reminder,
    val triggerAt: Long,
    val snoozeMinutes: Int,
    val sound: String,
    val delivered: Boolean = false,
    val lastDeliveryDelayMillis: Long? = null,
    val snoozedUntil: Long? = null,
    val snoozeCount: Int = 0
) {
    val isSnoozed: Boolean get() = snoozedUntil != null && snoozedUntil > 0L

    fun hasPendingSnooze(now: Long): Boolean {
        val until = snoozedUntil ?: return false
        return until > 0L && (until > now || shouldCatchUpMissedSnooze(until, now))
    }

    fun nextWakeAt(now: Long): Long? {
        val scheduledWake = triggerAt.takeIf {
            it > 0L && !delivered && (it > now || shouldCatchUpMissedAlarm(it, delivered = false, reminder.isRecurring, now))
        }
        val snoozeWake = snoozedUntil?.takeIf {
            it > 0L && (it > now || shouldCatchUpMissedSnooze(it, now))
        }
        return listOfNotNull(scheduledWake, snoozeWake).minOrNull()
    }

    fun sameTiming(other: Reminder) = reminder.userId == other.userId &&
        reminder.reminderTime == other.reminderTime &&
        reminder.isRecurring == other.isRecurring &&
        reminder.recurrenceIntervalMillis == other.recurrenceIntervalMillis &&
        reminder.recurrenceEndTime == other.recurrenceEndTime
}

/** Private, device-local alarm records allow boot recovery and snooze tracking without waiting for Firestore. */
internal class ReminderAlarmStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun all(): List<ReminderAlarm> = synchronized(lock) {
        preferences.all.values.mapNotNull { decode(it as? String) }
    }

    fun activeSnoozesForUser(uid: String, now: Long): Map<String, Long> = synchronized(lock) {
        if (uid.isBlank()) return@synchronized emptyMap()
        all().mapNotNull { record ->
            val until = record.snoozedUntil
            if (record.reminder.userId == uid && until != null && until > now) {
                record.reminder.id to until
            } else null
        }.toMap()
    }

    fun get(id: String): ReminderAlarm? = synchronized(lock) { decode(preferences.getString(id, null)) }

    fun remove(id: String) = synchronized(lock) { preferences.edit().remove(id).apply() }

    fun removeForUser(uid: String) = synchronized(lock) {
        val editor = preferences.edit()
        var changed = false
        preferences.all.forEach { (key, value) ->
            val alarm = decode(value as? String)
            if (alarm == null || alarm.reminder.userId == uid) {
                editor.remove(key)
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    fun put(alarm: ReminderAlarm) = synchronized(lock) {
        val r = alarm.reminder
        val json = JSONObject().apply {
            put("id", r.id)
            put("uid", r.userId)
            put("title", r.title)
            put("description", r.description)
            put("start", r.reminderTime)
            put("recurring", r.isRecurring)
            put("interval", r.recurrenceIntervalMillis)
            put("end", r.recurrenceEndTime)
            put("locationBased", r.isLocationBased)
            put("trigger", alarm.triggerAt)
            put("snooze", alarm.snoozeMinutes)
            put("sound", alarm.sound)
            put("delivered", alarm.delivered)
            put("lastDeliveryDelayMillis", alarm.lastDeliveryDelayMillis)
            put("snoozedUntil", alarm.snoozedUntil)
            put("snoozeCount", alarm.snoozeCount.coerceIn(0, MAX_SNOOZE_COUNT))
        }
        preferences.edit().putString(r.id, json.toString()).apply()
    }

    fun registerChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun decode(value: String?): ReminderAlarm? = try {
        value?.let {
            val json = JSONObject(it)
            val reminder = Reminder(
                id = json.getString("id"),
                userId = json.getString("uid"),
                title = json.getString("title"),
                description = json.optString("description"),
                reminderTime = json.getLong("start"),
                isRecurring = json.optBoolean("recurring"),
                recurrenceIntervalMillis = if (json.isNull("interval")) null else json.getLong("interval"),
                recurrenceEndTime = if (json.isNull("end")) null else json.getLong("end"),
                isLocationBased = json.optBoolean("locationBased")
            )
            ReminderAlarm(
                reminder = reminder,
                triggerAt = json.getLong("trigger"),
                snoozeMinutes = json.optInt("snooze", 5).coerceIn(1, MAX_SNOOZE_MINUTES),
                sound = json.optString("sound"),
                delivered = json.optBoolean("delivered"),
                lastDeliveryDelayMillis = if (json.isNull("lastDeliveryDelayMillis")) null else json.getLong("lastDeliveryDelayMillis"),
                snoozedUntil = if (json.isNull("snoozedUntil")) null else json.getLong("snoozedUntil"),
                snoozeCount = json.optInt("snoozeCount", 0).coerceIn(0, MAX_SNOOZE_COUNT)
            )
        }
    } catch (_: Exception) {
        null
    }

    companion object {
        private const val PREFS_NAME = "reminder_alarm_records"
        private val lock = Any()
    }
}
