package com.FreeRave.remindme.reminders

import com.FreeRave.remindme.model.Reminder
import com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_DWELL
import com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_ENTER
import com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_EXIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationTriggerTest {
    private val reminder = Reminder(isLocationBased = true, latitude = 30.0, longitude = 31.0)

    @Test fun readsFirestoreNumberTypesWithoutLosingTheSavedSettings() {
        val saved = Reminder.fromMap(mapOf(
            "isLocationBased" to true, "latitude" to 30L, "longitude" to 31.0,
            "geofenceRadius" to 450.0, "geofenceTransitionType" to 2L,
            "geofenceDwellTimeMillis" to 30_000L, "geofencePriority" to 5L
        ))
        val trigger = requireNotNull(saved.locationTrigger())
        assertEquals(30.0, trigger.latitude, 0.0)
        assertEquals(450f, trigger.radius, 0f)
        assertEquals(5, saved.geofencePriority)
        assertTrue(trigger.accepts(GEOFENCE_TRANSITION_EXIT))
        assertFalse(trigger.accepts(GEOFENCE_TRANSITION_ENTER))
        assertFalse(trigger.accepts(GEOFENCE_TRANSITION_DWELL))
    }

    @Test fun handlesLegacyLocationFlagAndMissingTransition() {
        val saved = Reminder.fromMap(mapOf("locationBased" to true, "latitude" to 0.0, "longitude" to 0.0))
        assertTrue(requireNotNull(saved.locationTrigger()).accepts(GEOFENCE_TRANSITION_ENTER))
        val disabled = Reminder.fromMap(saved.toMap() + mapOf("isLocationBased" to false, "locationBased" to true))
        assertNull(disabled.locationTrigger())
    }

    @Test fun waitsOnArrivalButStillNotifiesOnExitWhenBothAreSelected() {
        val trigger = requireNotNull(reminder.copy(geofenceTransitionType = 3, geofenceDwellTimeMillis = 30_000L).locationTrigger())
        assertEquals(30_000, trigger.dwellMillis)
        assertEquals(GEOFENCE_TRANSITION_DWELL or GEOFENCE_TRANSITION_EXIT, trigger.monitoredTransitions)
        assertFalse(trigger.accepts(GEOFENCE_TRANSITION_ENTER))
        assertTrue(trigger.accepts(GEOFENCE_TRANSITION_EXIT))
        assertTrue(trigger.accepts(GEOFENCE_TRANSITION_DWELL))
        assertFalse(trigger.accepts(0))
    }

    @Test fun ignoresInvalidGeofenceCoordinatesAndRadius() {
        assertNull(reminder.copy(latitude = Double.NaN).locationTrigger())
        assertNull(reminder.copy(longitude = 181.0).locationTrigger())
        assertNull(reminder.copy(geofenceRadius = 0f).locationTrigger())
        assertNull(reminder.copy(geofenceRadius = Float.POSITIVE_INFINITY).locationTrigger())
        assertNotNull(reminder.copy(latitude = 0.0, longitude = 0.0).locationTrigger())
    }
}
