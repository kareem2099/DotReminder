package com.FreeRave.remindme.data

import android.content.Context
import android.os.Parcelable
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.parcelize.Parcelize
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.savedPlacesStore by preferencesDataStore(name = "saved_places")

internal const val PLACE_NAME_LIMIT = 60

@Parcelize
internal data class SavedPlace(val id: String, val name: String, val latitude: Double, val longitude: Double, val radius: Float) : Parcelable

internal fun validPlaceCoordinates(latitude: Double?, longitude: Double?, radius: Float): Boolean =
    latitude != null && longitude != null && latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
        radius.isFinite() && radius > 0

@Singleton
internal class SavedPlacesRepository @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.savedPlacesStore

    fun observe(uid: String) = store.data.map { decode(it[key(uid)]) }.distinctUntilChanged()

    suspend fun save(uid: String, id: String?, name: String, latitude: Double, longitude: Double, radius: Float): Boolean {
        require(uid.isNotBlank())
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty() && normalizedName.length <= PLACE_NAME_LIMIT)
        require(validPlaceCoordinates(latitude, longitude, radius))
        var saved = false
        store.edit { preferences ->
            val key = key(uid)
            val places = decode(preferences[key])
            if (places.any { it.id != id && it.name.equals(normalizedName, ignoreCase = true) }) return@edit
            val place = SavedPlace(id ?: UUID.randomUUID().toString(), normalizedName, latitude, longitude, radius)
            val updated = if (id == null) places + place else places.map { if (it.id == id) place else it }
            if (id != null && updated.none { it.id == id }) return@edit
            preferences[key] = encode(updated)
            saved = true
        }
        return saved
    }

    suspend fun delete(uid: String, id: String) {
        require(uid.isNotBlank())
        store.edit { preferences ->
            val key = key(uid)
            val remaining = decode(preferences[key]).filterNot { it.id == id }
            if (remaining.isEmpty()) preferences.remove(key) else preferences[key] = encode(remaining)
        }
    }

    private fun key(uid: String) = stringPreferencesKey("places_$uid")

    private fun decode(value: String?): List<SavedPlace> {
        if (value == null) return emptyList()
        val entries = JSONArray(value)
        return List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            SavedPlace(entry.getString("id"), entry.getString("name"), entry.getDouble("lat"),
                entry.getDouble("lng"), entry.getDouble("radius").toFloat())
        }
    }

    private fun encode(places: List<SavedPlace>): String = JSONArray().apply {
        places.forEach {
            put(JSONObject().put("id", it.id).put("name", it.name)
                .put("lat", it.latitude).put("lng", it.longitude).put("radius", it.radius.toDouble()))
        }
    }.toString()
}
