package com.FreeRave.remindme.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.FreeRave.remindme.R
import com.FreeRave.remindme.data.ThemeSetting
import com.FreeRave.remindme.pro.isProOnlyTheme
import com.FreeRave.remindme.screens.settings.ThemeOption
import com.FreeRave.remindme.screens.settings.components.SettingsChoiceRow
import com.FreeRave.remindme.screens.settings.components.SettingsChoiceSheet
import com.FreeRave.remindme.screens.settings.titleResource

@Composable
internal fun ThemeBottomSheet(
    showSheet: Boolean,
    availableThemes: List<ThemeOption>,
    selectedTheme: ThemeSetting,
    hasPro: Boolean = false,
    onThemeSelected: (ThemeSetting) -> Unit,
    onUnlockPro: () -> Unit = {},
    onDismiss: () -> Unit
) {
    if (!showSheet) return
    SettingsChoiceSheet(
        title = stringResource(R.string.settings_choose_theme),
        subtitle = stringResource(R.string.settings_theme_hint),
        onDismiss = onDismiss
    ) {
        availableThemes.forEach { option ->
            val theme = option.setting
            val unlocked = hasPro || !theme.isProOnlyTheme
            SettingsChoiceRow(
                title = stringResource(theme.titleResource),
                selected = unlocked && selectedTheme == theme,
                subtitle = if (unlocked) "" else stringResource(R.string.settings_theme_pro_locked),
                onClick = {
                    if (unlocked) {
                        onThemeSelected(theme)
                        onDismiss()
                    } else {
                        onDismiss()
                        onUnlockPro()
                    }
                },
                leading = { ThemeSwatch(theme) },
                trailing = {
                    if (!unlocked) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        RadioButton(selected = selectedTheme == theme, onClick = null)
                    }
                }
            )
        }
    }
}

@Composable
private fun ThemeSwatch(theme: ThemeSetting) {
    val colors = when (theme) {
        ThemeSetting.LIGHT -> listOf(Color(0xFFE4EAF3), Color.White)
        ThemeSetting.DARK -> listOf(Color(0xFF1A2433), Color(0xFF536582))
        ThemeSetting.SYSTEM -> listOf(Color(0xFFE4EAF3), Color(0xFF29394E))
        ThemeSetting.OCEAN_BLUE -> listOf(Color(0xFF127FA6), Color(0xFF67D3DF))
        ThemeSetting.FOREST_GREEN -> listOf(Color(0xFF286651), Color(0xFF8DC99A))
        ThemeSetting.SUNSET_ORANGE -> listOf(Color(0xFFDD7946), Color(0xFFF7C383))
        ThemeSetting.MIDNIGHT_PURPLE -> listOf(Color(0xFF663FA2), Color(0xFFB59ADB))
        ThemeSetting.CANDY -> listOf(Color(0xFFD66A98), Color(0xFFF5B9D5))
    }
    Box(Modifier.size(38.dp).background(Brush.linearGradient(colors), RoundedCornerShape(12.dp)))
}
