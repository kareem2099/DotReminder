package com.FreeRave.remindme.screens.pro

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.pro.PlayProduct
import com.FreeRave.remindme.pro.StoreState
import com.FreeRave.remindme.ui.components.GlassSurface
import com.FreeRave.remindme.ui.components.glassTopBarHeight
import com.FreeRave.remindme.ui.theme.GlassBackground

@Composable
internal fun ProScreen(
    store: StoreState, onBack: () -> Unit, onBuy: () -> Unit,
    onRestore: () -> Unit, onSupport: () -> Unit, onSavedPlaces: () -> Unit
) {
    GlassSubpage(R.string.pro_title, onBack) {
        GlassSurface(tint = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.StarBorder, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(if (store.ownsPro) R.string.pro_active else R.string.pro_lifetime),
                    style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.pro_lifetime_description), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        GlassSurface {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                for (feature in listOf(R.string.pro_themes, R.string.pro_no_open_ads, R.string.saved_places_title, R.string.badge_pro_title)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(feature))
                    }
                }
            }
        }
        if (store.ownsPro) {
            OutlinedButton(onSavedPlaces, Modifier.fillMaxWidth()) { Text(stringResource(R.string.saved_places_title)) }
        }
        if (store.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!store.ownsPro) {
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
        Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(expandedHeight = glassTopBarHeight(), title = { Text(stringResource(title)) },
                    navigationIcon = {
                        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reminder_back)) }
                    }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
            }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
                LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)) {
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
        AlertDialog(onDismissRequest = dismiss, text = { Text(stringResource(it.text)) },
            confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.settings_done)) } })
    }
}
