package com.FreeRave.remindme.reminders

import com.FreeRave.remindme.model.Reminder
import com.google.android.gms.location.Geofence

internal data class LocationTrigger(
    val latitude: Double,
    val longitude: Double,
    val radius: Float,
    val transitions: Int,
    val dwellMillis: Int?
) {
    val monitoredTransitions: Int
        get() = if (dwellMillis != null && includesArrival) {
            (transitions and Geofence.GEOFENCE_TRANSITION_EXIT) or Geofence.GEOFENCE_TRANSITION_DWELL
        } else transitions

    val includesArrival: Boolean
        get() = transitions and Geofence.GEOFENCE_TRANSITION_ENTER != 0

    fun accepts(transition: Int): Boolean = when (transition) {
        Geofence.GEOFENCE_TRANSITION_ENTER, Geofence.GEOFENCE_TRANSITION_EXIT, Geofence.GEOFENCE_TRANSITION_DWELL ->
            monitoredTransitions and transition != 0
        else -> false
    }
}

internal fun Reminder.locationTrigger(): LocationTrigger? {
    val lat = latitude ?: return null
    val lng = longitude ?: return null
    if (!isLocationBased || locationCompleted || lat !in -90.0..90.0 || lng !in -180.0..180.0 ||
        !geofenceRadius.isFinite() || geofenceRadius <= 0f
    ) return null
    return LocationTrigger(lat, lng, geofenceRadius, geofenceTransitionType.takeIf { it in 1..3 } ?: 1,
        geofenceDwellTimeMillis?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt())
}
