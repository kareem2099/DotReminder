package com.FreeRave.remindme.pro

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Computes effective Pro entitlement at the app root and wakes up once exactly when an active
 * 12-hour Ad Pass expires, avoiding any per-second recomposition across the whole app.
 */
@Composable
internal fun rememberProEntitlement(store: StoreState, adBank: AdTimeBank): ProEntitlement {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(adBank.untilMillis) {
        now = System.currentTimeMillis()
        val wait = adBank.untilMillis - now
        if (wait > 0L) {
            delay(wait + 250L)
            now = System.currentTimeMillis()
        }
    }
    val source = when {
        store.ownsPro -> ProSource.LIFETIME
        adBank.isActive(now) -> ProSource.AD_PASS
        else -> ProSource.NONE
    }
    return remember(source, store.isSupporter, adBank) {
        ProEntitlement(source = source, isSupporter = store.isSupporter, adBank = adBank)
    }
}

/** Per-second ticking clock scoped strictly to the Pro screen countdown. */
@Composable
internal fun rememberTickingNow(periodMillis: Long = 1_000L): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(periodMillis) {
        while (true) {
            delay(periodMillis - (System.currentTimeMillis() % periodMillis))
            now = System.currentTimeMillis()
        }
    }
    return now
}
