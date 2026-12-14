package com.FreeRave.remindme.pro

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Singleton
class PlayStore @Inject constructor(@ApplicationContext context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val preferences = context.getSharedPreferences("play_entitlements", Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(StoreState(
        ownsPro = preferences.getBoolean("owns_pro", false),
        isSupporter = preferences.getBoolean("supporter", false)
    ))
    internal val state = mutableState.asStateFlow()
    private val processing = mutableSetOf<String>()
    private var offers = emptyMap<PlayProduct, Offer>()
    private var purchaseRevision = 0
    private var refreshInProgress = false
    private var restoreRequested = false
    private var queryingPurchases = false
    private var queryingOffers = false

    private val client = BillingClient.newBuilder(context)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .setListener { result, purchases -> main.post { onPurchaseResult(result, purchases.orEmpty()) } }
        .build()

    internal fun refresh(restore: Boolean = false) {
        restoreRequested = restoreRequested || restore
        if (refreshInProgress) return
        refreshInProgress = true
        mutableState.update { it.copy(loading = true) }
        if (client.isReady) {
            queryStore()
        } else {
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    main.post { if (result.ok) queryStore() else disconnected() }
                }

                override fun onBillingServiceDisconnected() {
                    main.post { disconnected() }
                }
            })
        }
    }

    internal fun buy(activity: Activity, product: PlayProduct) {
        if (state.value.buying) return
        val offer = offers[product]
        if (!client.isReady || offer == null || activity.isFinishing || activity.isDestroyed) {
            message(StoreMessage.ERROR)
            return
        }
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(offer.product).apply {
                offer.details.offerToken?.takeIf { it.isNotBlank() }?.let(::setOfferToken)
            }.build()
        mutableState.update { it.copy(buying = true, message = null) }
        val result = client.launchBillingFlow(activity, BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productParams)).build())
        if (!result.ok) onPurchaseResult(result, emptyList())
    }

    internal fun clearMessage() = mutableState.update { it.copy(message = null) }

    private fun queryStore() {
        queryingPurchases = true
        queryingOffers = true
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        val revision = purchaseRevision
        client.queryPurchasesAsync(params) { result, purchases ->
            main.post {
                if (result.ok && revision == purchaseRevision) {
                    val active = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                    setPro(active.any { PlayProduct.PRO.id in it.products })
                    active.forEach { finish(it, announce = false) }
                }
                if (restoreRequested) {
                    message(when {
                        !result.ok -> StoreMessage.ERROR
                        state.value.ownsPro -> StoreMessage.RESTORED
                        purchases.any { it.purchaseState == Purchase.PurchaseState.PENDING } -> StoreMessage.PENDING
                        else -> StoreMessage.NOTHING_TO_RESTORE
                    })
                }
                restoreRequested = false
                queryingPurchases = false
                finishRefresh()
            }
        }
        val products = PlayProduct.entries.map {
            QueryProductDetailsParams.Product.newBuilder().setProductId(it.id)
                .setProductType(BillingClient.ProductType.INAPP).build()
        }
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build()) { result, details ->
            main.post {
                offers = if (result.ok) details.productDetailsList.mapNotNull { product ->
                    val item = PlayProduct.entries.find { it.id == product.productId } ?: return@mapNotNull null
                    val offer = product.oneTimePurchaseOfferDetailsList.orEmpty()
                        .firstOrNull { it.offerId == null && it.rentalDetails == null }
                        ?: product.oneTimePurchaseOfferDetails?.takeIf { it.offerId == null && it.rentalDetails == null }
                        ?: return@mapNotNull null
                    item to Offer(product, offer)
                }.toMap() else emptyMap()
                mutableState.update { it.copy(prices = offers.mapValues { offer -> offer.value.details.formattedPrice }) }
                queryingOffers = false
                finishRefresh()
            }
        }
    }

    private fun onPurchaseResult(result: BillingResult, purchases: List<Purchase>) {
        mutableState.update { it.copy(buying = false) }
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchaseRevision++
                purchases.forEach {
                    when (it.purchaseState) {
                        Purchase.PurchaseState.PENDING -> message(StoreMessage.PENDING)
                        Purchase.PurchaseState.PURCHASED -> finish(it, announce = true)
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(restore = true)
            else -> message(StoreMessage.ERROR)
        }
    }

    private fun finish(purchase: Purchase, announce: Boolean) {
        val product = purchase.products.singleOrNull()?.let { id -> PlayProduct.entries.find { it.id == id } }
            ?: return
        val token = purchase.purchaseToken
        if (!processing.add(token)) return
        if (product == PlayProduct.PRO) {
            setPro(true)
            if (purchase.isAcknowledged) {
                processing.remove(token)
                if (announce) message(StoreMessage.PURCHASED)
                return
            }
            client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()) { result ->
                main.post {
                    processing.remove(token)
                    if (announce) message(if (result.ok) StoreMessage.PURCHASED else StoreMessage.ERROR)
                }
            }
        } else {
            // The badge is a boolean, so repeated callbacks or a consumption retry cannot award it twice.
            if (!preferences.getBoolean("supporter", false) && !preferences.edit().putBoolean("supporter", true).commit()) {
                processing.remove(token)
                if (announce) message(StoreMessage.ERROR)
                return
            }
            mutableState.update { it.copy(isSupporter = true) }
            client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(token).build()) { result, _ ->
                main.post {
                    processing.remove(token)
                    if (announce) message(if (result.ok) StoreMessage.THANK_YOU else StoreMessage.ERROR)
                }
            }
        }
    }

    private fun disconnected() {
        refreshInProgress = false
        queryingOffers = false
        queryingPurchases = false
        offers = emptyMap()
        if (restoreRequested) message(StoreMessage.ERROR)
        restoreRequested = false
        mutableState.update { it.copy(prices = emptyMap(), loading = false, buying = false) }
    }

    private fun finishRefresh() {
        if (queryingPurchases || queryingOffers) return
        refreshInProgress = false
        mutableState.update { it.copy(loading = false) }
    }

    private fun setPro(owned: Boolean) {
        if (state.value.ownsPro == owned) return
        preferences.edit().putBoolean("owns_pro", owned).apply()
        mutableState.update { it.copy(ownsPro = owned) }
    }

    private fun message(value: StoreMessage) = mutableState.update { it.copy(message = value) }
    private val BillingResult.ok get() = responseCode == BillingClient.BillingResponseCode.OK
    private data class Offer(val product: ProductDetails, val details: ProductDetails.OneTimePurchaseOfferDetails)
}
