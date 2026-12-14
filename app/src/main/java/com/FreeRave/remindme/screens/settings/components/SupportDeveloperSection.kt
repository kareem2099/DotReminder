package com.FreeRave.remindme.screens.settings.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.FreeRave.remindme.R

@Composable
fun SupportDeveloperSection(onSupportClicked: () -> Unit, onPro: () -> Unit, onBadges: () -> Unit, onSavedPlaces: () -> Unit) {
    SettingsSection(stringResource(R.string.settings_support)) {
        SettingItem(stringResource(R.string.pro_title), stringResource(R.string.pro_lifetime_description),
            onPro, icon = Icons.Outlined.StarBorder)
        SettingItem(stringResource(R.string.saved_places_title), stringResource(R.string.saved_places_hint),
            onSavedPlaces, icon = Icons.Outlined.LocationOn)
        SettingItem(stringResource(R.string.settings_support_developer), stringResource(R.string.settings_support_hint),
            onSupportClicked, icon = Icons.Outlined.FavoriteBorder)
        SettingItem(stringResource(R.string.badges_title), stringResource(R.string.badges_settings_hint),
            onBadges, icon = Icons.Outlined.EmojiEvents)
    }
}
