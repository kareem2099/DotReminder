package com.FreeRave.remindme.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.LocationManager
import android.provider.Settings
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import java.util.Locale

private const val TAG = "LocationUtils"

class LocationUtils(private val context: Context) {
    private val cacheManager = CacheManager(context)

    companion object {
        /**
         * Check if GPS/location services are enabled
         */
        @JvmStatic
        fun isGpsEnabled(context: Context): Boolean {
            val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                   locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }

        /**
         * Prompt user to enable GPS/location services
         */
        @JvmStatic
        fun openLocationSettings(context: Context) {
            val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            if (context is Activity) {
                context.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }

    // Cached geocoding methods
    suspend fun geocodeAddress(address: String): Pair<Double, Double>? {
        val cacheKey = "address:$address"
        val cached = cacheManager.getGeocodingResult(cacheKey)
        if (cached != null) {
            return Pair(cached.latitude, cached.longitude)
        }

        return try {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val addresses = geocoder.getFromLocationName(address, 1)
            if (addresses?.isNotEmpty() == true) {
                val location = addresses[0]
                val latLng = Pair(location.latitude, location.longitude)
                cacheManager.putGeocodingResult(cacheKey, latLng.first, latLng.second, address)
                latLng
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Geocoding failed for address: $address", e)
            null
        }
    }

    suspend fun reverseGeocode(latitude: Double, longitude: Double): String? {
        val cacheKey = "reverse:$latitude,$longitude"
        val cached = cacheManager.getGeocodingResult(cacheKey)
        if (cached != null) {
            return cached.address
        }

        return try {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val addresses = geocoder.getFromLocation(latitude, longitude, 1)
            if (addresses?.isNotEmpty() == true) {
                val address = addresses[0]
                val addressString = buildString {
                    (0..2).forEach { index ->
                        if (!address.getAddressLine(index).isNullOrEmpty()) {
                            append(address.getAddressLine(index))
                            if (index < 2 && !address.getAddressLine(index + 1).isNullOrEmpty()) {
                                append(", ")
                            }
                        }
                    }
                }
                cacheManager.putGeocodingResult(cacheKey, latitude, longitude, addressString)
                addressString
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Reverse geocoding failed for: $latitude,$longitude", e)
            null
        }
    }

    // Location history methods
    suspend fun getLocationHistory(): List<LocationHistoryEntry> {
        return cacheManager.getLocationHistory()
    }

    suspend fun addLocationToHistory(latitude: Double, longitude: Double, address: String? = null, name: String? = null) {
        cacheManager.addLocationToHistory(latitude, longitude, address, name)
    }

    // Cache management
    suspend fun getCacheStats(): CacheStats {
        return cacheManager.getCacheStats()
    }

    suspend fun clearLocationCache() {
        cacheManager.clearAllCaches()
    }
}

@Composable
fun GpsEnableDialog(
    showDialog: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    title: String = "Enable Location Services",
    message: String = "GPS is required for location-based reminders. Would you like to enable it?"
) {
    if (showDialog) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    onConfirm()
                    onDismiss()
                }) {
                    Text("Enable GPS")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        )
    }
}
