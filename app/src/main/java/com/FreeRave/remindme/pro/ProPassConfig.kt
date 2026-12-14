package com.FreeRave.remindme.pro

import com.FreeRave.remindme.data.ThemeSetting
import java.util.concurrent.TimeUnit

/**
 * Limits mirrored identically by `functions/adPass.js` (the sole Firestore writer via AdMob SSV).
 * Keeping these constants aligned guarantees the app never shows an ad that won't pay out.
 */
object ProPassConfig {
    const val HOURS_PER_AD = 12
    const val MAX_ADS_PER_DAY = 2
    const val MAX_BANKED_HOURS = 48

    val WINDOW_MILLIS: Long = TimeUnit.HOURS.toMillis(24)
    val GRANT_MILLIS: Long = TimeUnit.HOURS.toMillis(HOURS_PER_AD.toLong())
    val MAX_BANK_MILLIS: Long = TimeUnit.HOURS.toMillis(MAX_BANKED_HOURS.toLong())
}

/**
 * Server-backed Pro Pass time earned from optional rewarded ads (`users/{uid}/entitlements/pro_ad_pass`).
 */
data class AdTimeBank(
    val untilMillis: Long = 0L,
    val adTimes: List<Long> = emptyList()
) {
    fun remainingMillis(now: Long): Long = (untilMillis - now).coerceAtLeast(0L)
    fun isActive(now: Long): Boolean = untilMillis > now
    fun adsInWindow(now: Long): Int = adTimes.count { now - it in 0L until ProPassConfig.WINDOW_MILLIS }
    fun nextAdAllowedAt(now: Long): Long? = adTimes
        .filter { now - it in 0L until ProPassConfig.WINDOW_MILLIS }
        .minOrNull()
        ?.plus(ProPassConfig.WINDOW_MILLIS)
}

enum class AdPassBlock { DAILY_LIMIT, BANK_FULL }

object ProPassRules {
    fun blockReason(bank: AdTimeBank, now: Long): AdPassBlock? = when {
        bank.adsInWindow(now) >= ProPassConfig.MAX_ADS_PER_DAY -> AdPassBlock.DAILY_LIMIT
        bank.remainingMillis(now) + ProPassConfig.GRANT_MILLIS > ProPassConfig.MAX_BANK_MILLIS -> AdPassBlock.BANK_FULL
        else -> null
    }
}

enum class ProSource { NONE, AD_PASS, LIFETIME }

data class ProEntitlement(
    val source: ProSource = ProSource.NONE,
    val isSupporter: Boolean = false,
    val adBank: AdTimeBank = AdTimeBank()
) {
    val hasPro: Boolean get() = source != ProSource.NONE
    val ownsLifetime: Boolean get() = source == ProSource.LIFETIME
    val isAdPassActive: Boolean get() = source == ProSource.AD_PASS
}

internal val ThemeSetting.isProOnlyTheme: Boolean
    get() = when (this) {
        ThemeSetting.LIGHT, ThemeSetting.DARK, ThemeSetting.SYSTEM -> false
        ThemeSetting.OCEAN_BLUE,
        ThemeSetting.FOREST_GREEN,
        ThemeSetting.SUNSET_ORANGE,
        ThemeSetting.MIDNIGHT_PURPLE,
        ThemeSetting.CANDY -> true
    }

/**
 * Falls back gracefully to SYSTEM when a Pro Pass expires without wiping the user's saved theme,
 * so renewing Pro immediately restores their preferred look.
 */
internal fun resolveEffectiveTheme(selected: ThemeSetting, hasPro: Boolean): ThemeSetting =
    if (selected.isProOnlyTheme && !hasPro) ThemeSetting.SYSTEM else selected

internal fun formatProDuration(millis: Long): String {
    val totalSeconds = (millis / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> "%dh %02dm %02ds".format(hours, minutes, seconds)
        else -> "%dm %02ds".format(minutes, seconds)
    }
}

internal fun formatCooldownShort(millis: Long): String {
    val totalMinutes = ((millis + 59_999L) / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
        hours > 0L -> "${hours}h"
        else -> "${minutes}m"
    }
}
