package com.FreeRave.remindme.screens.badges

import com.FreeRave.remindme.R
import com.FreeRave.remindme.model.Reminder

internal enum class BadgeTier { BRONZE, SILVER, GOLD, SPECIAL }

internal data class Badge(
    val title: Int, val description: Int, val symbol: String, val tier: BadgeTier, val goal: Int, val count: Int
) {
    val earned get() = count >= goal
    val fraction get() = count.coerceAtMost(goal).toFloat() / goal
}

internal fun badgeCatalog(reminders: List<Reminder>, ownsPro: Boolean, isSupporter: Boolean): List<Badge> = listOf(
    Badge(R.string.badge_first_title, R.string.badge_first_description, "🔔", BadgeTier.BRONZE, 1, reminders.size),
    Badge(R.string.badge_ten_title, R.string.badge_ten_description, "📋", BadgeTier.SILVER, 10, reminders.size),
    Badge(R.string.badge_place_title, R.string.badge_place_description, "📍", BadgeTier.BRONZE, 1,
        reminders.count { it.isLocationBased }),
    Badge(R.string.badge_arrival_title, R.string.badge_arrival_description, "✅", BadgeTier.GOLD, 1,
        reminders.count { it.locationCompleted }),
    Badge(R.string.badge_supporter_title, R.string.badge_supporter_description, "💗", BadgeTier.SPECIAL, 1, if (isSupporter) 1 else 0),
    Badge(R.string.badge_pro_title, R.string.badge_pro_description, "⭐", BadgeTier.SPECIAL, 1, if (ownsPro) 1 else 0)
)
