package com.FreeRave.remindme.screens.support

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.FreeRave.remindme.R
import com.FreeRave.remindme.navigation.Screen
import com.FreeRave.remindme.pro.PlayProduct
import com.FreeRave.remindme.pro.PlayStore
import com.FreeRave.remindme.screens.pro.StoreFeedback
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.theme.GlassTheme

@Composable
internal fun SupportScreen(navController: NavController, store: PlayStore) {
    val activity = LocalActivity.current
    val billing by store.state.collectAsStateWithLifecycle()
    GlassTheme {
        SupportScreenContent(
            onBack = { navController.popBackStack() },
            tips = {
                GlassSurface {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.tip_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.tip_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (billing.isSupporter) {
                            Text(
                                stringResource(R.string.badge_supporter_title),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        for (tip in PlayProduct.entries.filter { it != PlayProduct.PRO }) {
                            val price = billing.prices[tip]
                            Column {
                                OutlinedButton(
                                    onClick = { if (activity != null) store.buy(activity, tip) },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = price != null && !billing.buying && !billing.loading && activity != null
                                ) {
                                    Text(listOfNotNull(stringResource(tip.title), price).joinToString(" · "))
                                }
                                Text(
                                    stringResource(tip.description),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (billing.loading) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (billing.prices.keys.none { it != PlayProduct.PRO }) {
                            Text(stringResource(R.string.tip_unavailable), style = MaterialTheme.typography.bodySmall)
                            TextButton({ store.refresh() }) { Text(stringResource(R.string.pro_retry)) }
                        }
                        TextButton(
                            onClick = { navController.navigate(Screen.Pro.route) { launchSingleTop = true } },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.pro_title))
                        }
                    }
                }
            }
        )
        StoreFeedback(billing, store::clearMessage)
    }
}
