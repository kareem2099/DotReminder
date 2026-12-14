package com.FreeRave.remindme.pro

import com.FreeRave.remindme.R

internal enum class PlayProduct(val id: String, val title: Int, val description: Int) {
    PRO("pro_lifetime", R.string.pro_title, R.string.pro_lifetime_description),
    COFFEE("tip_coffee", R.string.tip_coffee, R.string.tip_coffee_description),
    LUNCH("tip_lunch", R.string.tip_lunch, R.string.tip_lunch_description),
    BOOST("tip_development", R.string.tip_development, R.string.tip_development_description)
}

internal enum class StoreMessage(val text: Int) {
    ERROR(R.string.pro_store_error), PENDING(R.string.pro_store_pending),
    RESTORED(R.string.pro_restored), NOTHING_TO_RESTORE(R.string.pro_nothing_to_restore),
    PURCHASED(R.string.pro_purchased), THANK_YOU(R.string.tip_thanks)
}

internal data class StoreState(
    val ownsPro: Boolean,
    val isSupporter: Boolean,
    val prices: Map<PlayProduct, String> = emptyMap(),
    val loading: Boolean = false,
    val buying: Boolean = false,
    val message: StoreMessage? = null
)
