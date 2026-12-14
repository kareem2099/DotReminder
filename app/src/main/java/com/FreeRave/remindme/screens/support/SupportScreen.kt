package com.FreeRave.remindme.screens.support

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.FreeRave.remindme.R
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.pro.PlayProduct
import com.FreeRave.remindme.pro.PlayStore
import com.FreeRave.remindme.screens.pro.StoreFeedback
import com.FreeRave.remindme.screens.support.components.SupportBannerCard
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.theme.GlassTheme

@Composable
internal fun SupportScreen(navController: NavController, store: PlayStore) {
    val activity = LocalActivity.current
    val ads = remember(activity) { SupportAdController(activity) }
    val state by ads.state.collectAsStateWithLifecycle()
    val billing by store.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(ads, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) ads.cancelLoading()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); ads.dispose() }
    }
    GlassTheme {
        SupportScreenContent(state, onBack = { navController.popBackStack() }, onRequest = ads::request,
            onCancel = ads::cancelLoading, onThanked = ads::dismissThanks, tips = {
                GlassSurface {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.tip_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.tip_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (billing.isSupporter) Text(stringResource(R.string.badge_supporter_title),
                            color = MaterialTheme.colorScheme.primary)
                        for (tip in PlayProduct.entries.filter { it != PlayProduct.PRO }) {
                            val price = billing.prices[tip]
                            Column {
                                OutlinedButton({ if (activity != null) store.buy(activity, tip) },
                                    Modifier.fillMaxWidth(), enabled = price != null && !billing.buying && !billing.loading && activity != null) {
                                    Text(listOfNotNull(stringResource(tip.title), price).joinToString(" · "))
                                }
                                Text(stringResource(tip.description), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (billing.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (billing.prices.keys.none { it != PlayProduct.PRO }) {
                            Text(stringResource(R.string.tip_unavailable), style = MaterialTheme.typography.bodySmall)
                            TextButton({ store.refresh() }) { Text(stringResource(R.string.pro_retry)) }
                        }
                        TextButton({ navController.navigate(Screen.Pro.route) }) { Text(stringResource(R.string.pro_title)) }
                    }
                }
            }, banner = { if (!billing.ownsPro) SupportBannerCard() })
        StoreFeedback(billing, store::clearMessage)
    }
}
