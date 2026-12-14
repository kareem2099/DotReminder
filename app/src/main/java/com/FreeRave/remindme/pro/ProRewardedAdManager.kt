package com.FreeRave.remindme.pro

import android.app.Activity
import android.content.Context
import android.util.Log
import com.FreeRave.remindme.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class RewardedAdLoadState { IDLE, LOADING, READY, FAILED }

/**
 * The only ad format in DotReminder: an optional, user-initiated rewarded ad on the Pro screen.
 * Preloads one ad while the Pro screen is open so tapping the button plays immediately, and
 * attaches the signed-in Firebase UID for AdMob Server-Side Verification (SSV).
 */
@Singleton
class ProRewardedAdManager @Inject constructor() {
    private val _loadState = MutableStateFlow(RewardedAdLoadState.IDLE)
    val loadState: StateFlow<RewardedAdLoadState> = _loadState.asStateFlow()

    private var cachedAd: RewardedAd? = null

    private val adUnitId: String
        get() = if (BuildConfig.DEBUG) GOOGLE_TEST_REWARDED_UNIT_ID else BuildConfig.REWARDED_AD_UNIT_ID

    fun preload(context: Context) {
        if (cachedAd != null || _loadState.value == RewardedAdLoadState.LOADING) return
        _loadState.value = RewardedAdLoadState.LOADING
        RewardedAd.load(
            context.applicationContext,
            adUnitId,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    cachedAd = ad
                    _loadState.value = RewardedAdLoadState.READY
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    Log.w(TAG, "Rewarded ad failed to load: ${error.message}")
                    cachedAd = null
                    _loadState.value = RewardedAdLoadState.FAILED
                }
            }
        )
    }

    /**
     * Shows the preloaded ad with [userId] attached for SSV. AdMob then calls our Cloud Function,
     * which verifies Google's ECDSA signature and writes +12h to `users/{uid}/entitlements/pro_ad_pass`.
     */
    fun show(
        activity: Activity,
        userId: String,
        onRewarded: () -> Unit,
        onClosed: () -> Unit,
        onShowFailed: () -> Unit = {}
    ) {
        if (activity.isFinishing || activity.isDestroyed || userId.isBlank()) {
            onShowFailed()
            return
        }
        val ad = cachedAd ?: run {
            preload(activity)
            onShowFailed()
            return
        }
        cachedAd = null
        _loadState.value = RewardedAdLoadState.IDLE

        ad.setServerSideVerificationOptions(
            ServerSideVerificationOptions.Builder()
                .setUserId(userId)
                .build()
        )
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                onClosed()
                preload(activity)
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.w(TAG, "Rewarded ad failed to show: ${error.message}")
                onShowFailed()
                preload(activity)
            }
        }
        ad.show(activity) { onRewarded() }
    }

    companion object {
        private const val TAG = "ProRewardedAdManager"
        private const val GOOGLE_TEST_REWARDED_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"
    }
}
