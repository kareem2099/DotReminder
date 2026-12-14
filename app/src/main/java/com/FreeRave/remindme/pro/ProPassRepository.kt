package com.FreeRave.remindme.pro

import android.content.Context
import android.util.Log
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real-time observer for `users/{uid}/entitlements/pro_ad_pass`, written exclusively by the
 * `admobReward` Cloud Function after verifying AdMob's SSV signature.
 */
@Singleton
class ProPassRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val firestore: FirebaseFirestore,
    private val authService: FirebaseAuthServiceInterface
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _adBank = MutableStateFlow(readCachedBank(authService.getCurrentUserId()))
    val adBank: StateFlow<AdTimeBank> = _adBank.asStateFlow()

    @Volatile
    private var listener: ListenerRegistration? = null

    init {
        scope.launch {
            authService.currentUserIdFlow().distinctUntilChanged().collect { uid ->
                attachListener(uid)
            }
        }
    }

    fun hasActivePro(ownsLifetime: Boolean, now: Long = System.currentTimeMillis()): Boolean =
        ownsLifetime || _adBank.value.isActive(now)

    private fun attachListener(uid: String) {
        listener?.remove()
        listener = null
        if (uid.isBlank()) {
            _adBank.value = AdTimeBank()
            return
        }
        _adBank.value = readCachedBank(uid)
        val docRef = firestore
            .collection("users")
            .document(uid)
            .collection("entitlements")
            .document(ENTITLEMENT_DOC_ID)

        listener = docRef.addSnapshotListener { snapshot, error ->
            if (error != null) {
                Log.w(TAG, "Could not observe Pro Pass entitlement for $uid", error)
                return@addSnapshotListener
            }
            val bank = if (snapshot != null && snapshot.exists()) {
                val until = snapshot.getTimestamp("proUntil")?.toDate()?.time ?: 0L
                val rawTimes = snapshot.get("proAdTimes") as? List<*>
                val times = rawTimes.orEmpty().mapNotNull { item ->
                    when (item) {
                        is Timestamp -> item.toDate().time
                        is Number -> item.toLong()
                        else -> null
                    }
                }
                AdTimeBank(untilMillis = until, adTimes = times)
            } else {
                AdTimeBank()
            }
            writeCachedBank(uid, bank)
            _adBank.value = bank
        }
    }

    private fun readCachedBank(uid: String): AdTimeBank {
        if (uid.isBlank()) return AdTimeBank()
        val until = prefs.getLong(untilKey(uid), 0L)
        val rawTimes = prefs.getString(timesKey(uid), "").orEmpty()
        val times = if (rawTimes.isBlank()) emptyList() else {
            rawTimes.split(',').mapNotNull { it.toLongOrNull() }
        }
        return AdTimeBank(untilMillis = until, adTimes = times)
    }

    private fun writeCachedBank(uid: String, bank: AdTimeBank) {
        if (uid.isBlank()) return
        prefs.edit()
            .putLong(untilKey(uid), bank.untilMillis)
            .putString(timesKey(uid), bank.adTimes.joinToString(","))
            .apply()
    }

    private fun untilKey(uid: String) = "pro_until_$uid"
    private fun timesKey(uid: String) = "pro_ad_times_$uid"

    companion object {
        private const val TAG = "ProPassRepository"
        private const val PREFS_NAME = "pro_ad_pass_cache"
        private const val ENTITLEMENT_DOC_ID = "pro_ad_pass"
    }
}
