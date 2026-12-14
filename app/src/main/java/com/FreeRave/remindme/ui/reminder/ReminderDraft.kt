package com.FreeRave.remindme.ui.reminder

internal data class ReminderDraft(
    val prompt: String = "",
    val title: String = "",
    val description: String = "",
    val category: String = "",
    val reminderTimeMillis: Long? = null,
    val isRecurring: Boolean = false,
    val recurrenceIntervalMillis: Long? = null,
    val recurrenceEndTime: Long? = null,
    val isLocationBased: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val geofenceRadius: Float = 200f,
    val geofenceTransitionType: Int = 0,
    val geofenceDwellTimeMillis: Long? = null,
    val geofencePriority: Int = 1,
    val timeAlertEnabled: Boolean = true
)

internal val ReminderDraft.needsTimeAlert: Boolean
    get() = !isLocationBased || timeAlertEnabled

internal enum class ReminderFormError {
    TITLE, DESCRIPTION, TIME, INTERVAL, END_TIME, LOCATION, TRIGGER
}

internal fun ReminderDraft.validate(now: Long, originalTimeMillis: Long? = null): Set<ReminderFormError> = buildSet {
    val trimmedTitle = title.trim()
    if (trimmedTitle.isEmpty() || trimmedTitle.length > MAX_REMINDER_TITLE_LENGTH) add(ReminderFormError.TITLE)
    if (description.length > MAX_REMINDER_DESCRIPTION_LENGTH) add(ReminderFormError.DESCRIPTION)
    if (needsTimeAlert && (reminderTimeMillis == null || (reminderTimeMillis <= now && reminderTimeMillis != originalTimeMillis))) {
        add(ReminderFormError.TIME)
    }
    if (needsTimeAlert && isRecurring) {
        if (recurrenceIntervalMillis == null || recurrenceIntervalMillis <= 0) add(ReminderFormError.INTERVAL)
        if (recurrenceEndTime != null && reminderTimeMillis != null && recurrenceEndTime <= reminderTimeMillis) {
            add(ReminderFormError.END_TIME)
        }
    }
    if (isLocationBased) {
        if (latitude == null || longitude == null || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
            !geofenceRadius.isFinite() || geofenceRadius <= 0f
        ) {
            add(ReminderFormError.LOCATION)
        }
        if (geofenceTransitionType !in 1..3) add(ReminderFormError.TRIGGER)
    }
}

internal const val HOUR_MILLIS = 3_600_000L
internal const val DAY_MILLIS = 24 * HOUR_MILLIS
internal const val WEEK_MILLIS = 7 * DAY_MILLIS
internal const val MAX_REMINDER_TITLE_LENGTH = 300
internal const val MAX_REMINDER_DESCRIPTION_LENGTH = 4_000
internal const val MAX_REMINDER_CATEGORY_LENGTH = 120
internal const val MAX_REMINDER_CUSTOM_ID_LENGTH = 128
internal const val MAX_TEMPLATE_NAME_LENGTH = 120
