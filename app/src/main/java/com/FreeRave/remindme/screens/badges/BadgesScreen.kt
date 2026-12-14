package com.FreeRave.remindme.screens.badges

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.screens.pro.GlassSubpage
import com.FreeRave.remindme.ui.components.GlassSurface

@Composable
internal fun BadgesScreen(badges: List<Badge>, onBack: () -> Unit) {
    GlassSubpage(R.string.badges_title, onBack) {
        Text(stringResource(R.string.badges_progress, badges.count { it.earned }, badges.size),
            style = MaterialTheme.typography.titleMedium)
        badges.forEach { badge ->
            GlassSurface {
                Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val colors = if (badge.earned) badge.tier.colors
                        else List(2) { MaterialTheme.colorScheme.outlineVariant }
                    Box(Modifier.size(52.dp)
                        .background(colors.first().copy(alpha = 0.14f), CircleShape)
                        .border(2.dp, Brush.linearGradient(colors), CircleShape), contentAlignment = Alignment.Center) {
                        Text(badge.symbol, style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(badge.title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(badge.description), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                        if (badge.earned) {
                            Text(stringResource(R.string.badges_earned), color = MaterialTheme.colorScheme.primary)
                        } else {
                            LinearProgressIndicator(progress = { badge.fraction }, Modifier.fillMaxWidth())
                            Text(stringResource(R.string.badges_count, badge.count, badge.goal),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private val BadgeTier.colors: List<Color>
    get() = when (this) {
        BadgeTier.BRONZE -> listOf(Color(0xFFDC9B6D), Color(0xFF9B5937))
        BadgeTier.SILVER -> listOf(Color(0xFFE0E9F5), Color(0xFF718AA4))
        BadgeTier.GOLD -> listOf(Color(0xFFFFDC7C), Color(0xFFBD7B24))
        BadgeTier.SPECIAL -> listOf(Color(0xFFF35B8A), Color(0xFF805DFF))
    }
