package com.FreeRave.remindme

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.FreeRave.remindme.data.UserPreferencesRepository
import com.FreeRave.remindme.pro.PlayStore
import com.FreeRave.remindme.screens.auth.FirebaseSignOutGateway
import com.FreeRave.remindme.security.lock.AppLockSession
import com.FreeRave.remindme.service.AuthSessionMonitor
import com.FreeRave.remindme.service.AuthSessionRecorder
import com.FreeRave.remindme.service.FirebaseAuthServiceInterface
import com.FreeRave.remindme.service.GeofenceService
import com.FreeRave.remindme.service.LocationAccess
import com.FreeRave.remindme.utils.AdManager
import com.FreeRave.remindme.utils.NotificationUtils
import com.FreeRave.remindme.widget.UpcomingRemindersWidgetProvider
import com.google.android.gms.ads.MobileAds
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class RemindMeApp : Application() {

    @Inject lateinit var userPreferencesRepository: UserPreferencesRepository
    @Inject lateinit var appLockSession: AppLockSession
    @Inject lateinit var authService: FirebaseAuthServiceInterface
    @Inject lateinit var authSessionRecorder: AuthSessionRecorder
    @Inject lateinit var authSessionMonitor: AuthSessionMonitor
    @Inject lateinit var signOutGateway: FirebaseSignOutGateway
    @Inject lateinit var geofenceService: GeofenceService
    @Inject lateinit var playStore: PlayStore

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var adManager: AdManager
    @Volatile private var lastLocationAccess: LocationAccess? = null

    companion object {
        lateinit var instance: RemindMeApp
            private set
        private const val TAG = "RemindMeApp"
    }

    override fun onCreate() {
        super.onCreate()
        if (!BuildConfig.DEBUG) {
            FirebaseAppCheck.getInstance()
                .installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        }
        instance = this
        lastLocationAccess = LocationAccess.current(applicationContext)
        registerLocationModeMonitor()

        authSessionMonitor.startMonitoring()
        authSessionMonitor.verifyActiveAccount(force = true)

        applicationScope.launch(Dispatchers.IO) {
            authService.authStateFlow().distinctUntilChanged().collectLatest { authState ->
                try {
                    NotificationUtils.restoreNotifications(applicationContext)
                } catch (_: Exception) {
                    Log.w(TAG, "Could not restore reminder alarms")
                }
                try {
                    if (!authState.isAuthenticated || authState.requiresEmailVerification) {
                        geofenceService.clearAll()
                    } else {
                        geofenceService.restore(authState.userId)
                    }
                } catch (_: Exception) {
                    Log.w(TAG, "Could not synchronize location reminders")
                }
                try {
                    UpcomingRemindersWidgetProvider.refreshAll(applicationContext)
                } catch (_: Exception) {
                    Log.w(TAG, "Could not refresh upcoming reminders widget")
                }
            }
        }

        MobileAds.initialize(this) { status ->
            Log.d(TAG, "Ads Initialization completed: $status")
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                playStore.refresh()
                authSessionMonitor.verifyActiveAccount()
                authSessionRecorder.touchActiveSession(
                    onSessionRevoked = { signOutGateway.signOutCompletely() }
                )
                syncLocationAccessIfChanged()
            }
        })

        adManager = AdManager(this) {
            val lock = appLockSession.controller.state.value
            lock.canReveal && lock.accountId != null && !playStore.state.value.ownsPro
        }

        applicationScope.launch {
            try {
                userPreferencesRepository.selectedTheme.first()
            } catch (e: Exception) {
                Log.e(TAG, "Error initializing preferences: ${e.message}", e)
            }
        }
    }

    private fun registerLocationModeMonitor() {
        val filter = IntentFilter().apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                syncLocationAccessIfChanged(forceInvalidate = true)
            }
        }
        try {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.w(TAG, "Could not register location mode receiver", e)
        }
    }

    private fun syncLocationAccessIfChanged(forceInvalidate: Boolean = false) {
        val current = LocationAccess.current(applicationContext)
        val changed = current != lastLocationAccess
        lastLocationAccess = current
        if (!changed && !forceInvalidate) return
        applicationScope.launch(Dispatchers.IO) {
            try {
                geofenceService.invalidateRegistrations()
                if (current == LocationAccess.READY) {
                    val state = authService.currentAuthState()
                    if (state.isAuthenticated && !state.requiresEmailVerification) {
                        geofenceService.restore(state.userId)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not re-sync geofences after location state change", e)
            }
        }
    }

    fun setAppOpenAdsEnabled(enabled: Boolean) {
        adManager.setEnabled(enabled)
    }
}
