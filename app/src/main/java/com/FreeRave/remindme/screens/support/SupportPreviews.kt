package com.FreeRave.remindme.screens.support

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.FreeRave.remindme.data.ThemeSetting
import com.FreeRave.remindme.ui.theme.GlassTheme
import com.FreeRave.remindme.ui.theme.RemindMeAppTheme

@Preview(name = "Support · Light", widthDp = 393, heightDp = 852)
@Composable
private fun SupportLightPreview() = SupportPreview(false)

@Preview(name = "Support · Dark", widthDp = 393, heightDp = 852)
@Composable
private fun SupportDarkPreview() = SupportPreview(true)

@Preview(name = "Support · Small / large text", widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun SupportCompactPreview() = SupportPreview(false)

@Preview(name = "Support · Tablet", widthDp = 840, heightDp = 1000)
@Composable
private fun SupportTabletPreview() = SupportPreview(false)

@Composable
private fun SupportPreview(dark: Boolean) {
    RemindMeAppTheme(if (dark) ThemeSetting.DARK else ThemeSetting.LIGHT, useDarkTheme = dark) {
        GlassTheme {
            SupportScreenContent(onBack = {})
        }
    }
}
