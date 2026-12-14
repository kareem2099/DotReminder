package com.FreeRave.remindme.screens.pro

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Timelapse
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.pro.AdPassBlock
import com.FreeRave.remindme.pro.PlayProduct
import com.FreeRave.remindme.pro.ProEntitlement
import com.FreeRave.remindme.pro.ProPassConfig
import com.FreeRave.remindme.pro.ProPassRules
import com.FreeRave.remindme.pro.RewardedAdLoadState
import com.FreeRave.remindme.pro.StoreState
import com.FreeRave.remindme.pro.formatCooldownShort
import com.FreeRave.remindme.pro.formatProDuration
import com.FreeRave.remindme.pro.rememberTickingNow
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.components.glassTopBarHeight
import com.FreeRave.remindme.ui.theme.GlassBackground

@Composable
internal fun ProScreen(
    store: StoreState,
    pro: ProEntitlement,
    isSignedIn: Boolean,
    adLoadState: RewardedAdLoadState,
    verifyingReward: Boolean,
    adErrorMessage: String?,
    onBack: () -> Unit,
    onBuy: () -> Unit,
    onRestore: () -> Unit,
    onWatchAd: () -> Unit,
    onRetryAd: () -> Unit,
    onSupport: () -> Unit,
    onSavedPlaces: () -> Unit
) {
    val now = rememberTickingNow()
    val bank = pro.adBank
    val remainingMillis = bank.remainingMillis(now)
    val adPassActive = !pro.ownsLifetime && remainingMillis > 0L
    val blockReason = ProPassRules.blockReason(bank, now)
    val adsUsed = bank.adsInWindow(now)

    GlassSubpage(R.string.pro_title, onBack) {
        GlassSurface(tint = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    if (adPassActive) Icons.Outlined.Timelapse else Icons.Outlined.StarBorder,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    stringResource(
                        when {
                            pro.ownsLifetime -> R.string.pro_active
                            adPassActive -> R.string.pro_pass_active
                            else -> R.string.pro_lifetime
                        }
                    ),
                    style = MaterialTheme.typography.headlineSmall
                )
                if (adPassActive) {
                    Text(
                        stringResource(R.string.pro_pass_time_left, formatProDuration(remainingMillis)),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        stringResource(R.string.pro_pass_source_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        stringResource(R.string.pro_lifetime_description),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        GlassSurface {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                for (feature in listOf(
                    R.string.pro_themes,
                    R.string.saved_places_title,
                    R.string.pro_no_forced_ads,
                    R.string.badge_pro_title
                )) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(feature))
                    }
                }
            }
        }

        if (pro.hasPro) {
            OutlinedButton(onSavedPlaces, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.saved_places_title))
            }
        }

        if (!pro.ownsLifetime) {
            GlassSurface {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.PlayCircleOutline, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.pro_ad_pass_title), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        stringResource(
                            R.string.pro_ad_pass_body,
                            ProPassConfig.HOURS_PER_AD,
                            ProPassConfig.MAX_BANKED_HOURS,
                            ProPassConfig.MAX_ADS_PER_DAY
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        stringResource(R.string.pro_ad_pass_quota, adsUsed, ProPassConfig.MAX_ADS_PER_DAY),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (verifyingReward) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            stringResource(R.string.pro_ad_pass_verifying, ProPassConfig.HOURS_PER_AD),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (!isSignedIn) {
                        Text(
                            stringResource(R.string.pro_ad_pass_sign_in_required),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (blockReason == AdPassBlock.DAILY_LIMIT) {
                        val nextAt = bank.nextAdAllowedAt(now)
                        val waitText = formatCooldownShort(((nextAt ?: now) - now).coerceAtLeast(60_000L))
                        FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pro_ad_pass_daily_limit, waitText))
                        }
                    } else if (blockReason == AdPassBlock.BANK_FULL) {
                        FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pro_ad_pass_bank_full, ProPassConfig.MAX_BANKED_HOURS))
                        }
                    } else {
                        when (adLoadState) {
                            RewardedAdLoadState.READY -> {
                                FilledTonalButton(onClick = onWatchAd, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.pro_ad_pass_action, ProPassConfig.HOURS_PER_AD))
                                }
                            }
                            RewardedAdLoadState.LOADING, RewardedAdLoadState.IDLE -> {
                                FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.pro_ad_pass_loading))
                                }
                            }
                            RewardedAdLoadState.FAILED -> {
                                OutlinedButton(onClick = onRetryAd, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.pro_ad_pass_retry))
                                }
                            }
                        }
                    }
                    if (!adErrorMessage.isNullOrBlank()) {
                        Text(
                            adErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        if (store.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!pro.ownsLifetime) {
            val price = store.prices[PlayProduct.PRO]
            Button(onBuy, Modifier.fillMaxWidth(), enabled = price != null && !store.buying && !store.loading) {
                Text(if (price == null) stringResource(R.string.pro_buy) else stringResource(R.string.pro_buy_price, price))
            }
            if (price == null && !store.loading) Text(stringResource(R.string.pro_unavailable))
        }
        OutlinedButton(onRestore, Modifier.fillMaxWidth(), enabled = !store.loading && !store.buying) {
            Text(stringResource(R.string.pro_restore))
        }
        TextButton(onSupport, Modifier.fillMaxWidth()) { Text(stringResource(R.string.settings_support_developer)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassSubpage(title: Int, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    GlassBackground {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    expandedHeight = glassTopBarHeight(),
                    title = { Text(stringResource(title)) },
                    navigationIcon = {
                        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reminder_back)) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    Modifier.widthIn(max = 720.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
                    }
                }
            }
        }
    }
}

@Composable
internal fun StoreFeedback(store: StoreState, dismiss: () -> Unit) {
    store.message?.let {
        AlertDialog(
            onDismissRequest = dismiss,
            text = { Text(stringResource(it.text)) },
            confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_done)) } }
        )
    }
}
