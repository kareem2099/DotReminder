package com.FreeRave.remindme.pro

import com.FreeRave.remindme.data.ThemeSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ProPassRulesTest {
    private val now = 1_800_000_000_000L
    private val hour = TimeUnit.HOURS.toMillis(1)

    @Test
    fun emptyBankAllowsAdPass() {
        val bank = AdTimeBank()
        assertFalse(bank.isActive(now))
        assertEquals(0L, bank.remainingMillis(now))
        assertEquals(0, bank.adsInWindow(now))
        assertNull(ProPassRules.blockReason(bank, now))
    }

    @Test
    fun dailyLimitBlocksAfterTwoAdsInRolling24Hours() {
        val t1 = now - 2 * hour
        val t2 = now - 1 * hour
        val bank = AdTimeBank(untilMillis = now + 22 * hour, adTimes = listOf(t1, t2))

        assertTrue(bank.isActive(now))
        assertEquals(2, bank.adsInWindow(now))
        assertEquals(AdPassBlock.DAILY_LIMIT, ProPassRules.blockReason(bank, now))
        assertEquals(t1 + 24 * hour, bank.nextAdAllowedAt(now))
    }

    @Test
    fun expiredAdOutside24hWindowDoesNotCountTowardDailyLimit() {
        val oldAd = now - 25 * hour
        val recentAd = now - 1 * hour
        val bank = AdTimeBank(untilMillis = now + 11 * hour, adTimes = listOf(oldAd, recentAd))

        assertEquals(1, bank.adsInWindow(now))
        assertNull(ProPassRules.blockReason(bank, now))
    }

    @Test
    fun bankFullBlocksWhenAdding12hWouldExceed48hCap() {
        val bank = AdTimeBank(untilMillis = now + 37 * hour, adTimes = emptyList())
        assertEquals(AdPassBlock.BANK_FULL, ProPassRules.blockReason(bank, now))

        val exactFit = AdTimeBank(untilMillis = now + 36 * hour, adTimes = emptyList())
        assertNull(ProPassRules.blockReason(exactFit, now))
    }

    @Test
    fun proThemeFallsBackToSystemWhenProExpires() {
        assertEquals(ThemeSetting.DARK, resolveEffectiveTheme(ThemeSetting.DARK, hasPro = false))
        assertEquals(ThemeSetting.LIGHT, resolveEffectiveTheme(ThemeSetting.LIGHT, hasPro = false))
        assertEquals(ThemeSetting.SYSTEM, resolveEffectiveTheme(ThemeSetting.OCEAN_BLUE, hasPro = false))
        assertEquals(ThemeSetting.OCEAN_BLUE, resolveEffectiveTheme(ThemeSetting.OCEAN_BLUE, hasPro = true))
        assertEquals(ThemeSetting.MIDNIGHT_PURPLE, resolveEffectiveTheme(ThemeSetting.MIDNIGHT_PURPLE, hasPro = true))
    }

    @Test
    fun formatsCountdownDurationsCleanly() {
        assertEquals("11h 59m 05s", formatProDuration(11 * hour + 59 * 60_000L + 5_000L))
        assertEquals("42m 09s", formatProDuration(42 * 60_000L + 9_000L))
        assertEquals("2h 30m", formatCooldownShort(2 * hour + 30 * 60_000L))
        assertEquals("1h", formatCooldownShort(hour))
        assertEquals("1m", formatCooldownShort(10_000L))
    }
}
