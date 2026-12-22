package app.maxus9.dash

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import app.maxus9.dash.core.PlayAnswer
import app.maxus9.dash.core.RemoveAds
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/** What Settings shows about "Remove ads". */
sealed class Sale {
    object Loading : Sale()
    /** No Google Play here, or it could not be reached. */
    object Unavailable : Sale()
    /** Play answered, but it has no product [Billing.PRODUCT] with a price (yet). */
    object NotOffered : Sale()
    class ForSale(val price: String) : Sale()
    object Pending : Sale()
    object Owned : Sale()
}

/**
 * One one-time product, [PRODUCT], through Google Play. Only "ads removed: yes/no"
 * is kept on the device; Google Play handles the payment. Everything reported to
 * [onChange] happens on the main thread.
 */
internal class Billing(context: Context, private val prefs: SharedPreferences,
                       private val log: (String) -> Unit, private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var product: ProductDetails? = null
    private var closed = false

    var sale: Sale = Sale.Loading; private set
    /** Saved, so a buyer stays ad-free offline and on a device without Play. */
    var removed: Boolean = prefs.getBoolean(KEY, false); private set

    private val updated = PurchasesUpdatedListener { result, purchases -> main.post { handle(result, purchases) } }

    private val client: BillingClient? = if (!AdSlot.ENABLED) null else BillingClient.newBuilder(context)
        .setListener(updated)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    fun start() {
        val c = client ?: return set(Sale.Unavailable)
        c.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                main.post {
                    if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                        log("billing: ${result.debugMessage}")
                        answer(PlayAnswer.ERROR, Sale.Unavailable)
                    } else refresh()
                }
            }
            override fun onBillingServiceDisconnected() = Unit       // reconnects by itself
        })
    }

    /** Asks Play what this account owns. A refund shows up here at the next start. */
    private fun refresh() {
        val c = client ?: return
        c.queryPurchasesAsync(QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP).build()) { result, purchases ->
            main.post { handle(result, purchases) }
        }
    }

    private fun handle(result: BillingResult, purchases: List<Purchase>?) {
        if (closed) return
        val code = result.responseCode
        if (code == BillingClient.BillingResponseCode.USER_CANCELED) return set(product.forSale())
        if (code != BillingClient.BillingResponseCode.OK) {
            log("billing: ${result.debugMessage}")
            return answer(PlayAnswer.ERROR, if (removed) Sale.Owned else product.forSale())
        }
        val mine = purchases.orEmpty().filter { PRODUCT in it.products }
        val paid = mine.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        when {
            paid != null -> { acknowledge(paid); answer(PlayAnswer.OWNED, Sale.Owned) }
            mine.any { it.purchaseState == Purchase.PurchaseState.PENDING } -> answer(PlayAnswer.PENDING, Sale.Pending)
            product == null -> { answer(PlayAnswer.ABSENT, Sale.Loading); loadPrice() }
            else -> answer(PlayAnswer.ABSENT, product.forSale())
        }
    }

    private fun acknowledge(p: Purchase) {
        if (p.isAcknowledged) return
        client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { r ->
            if (r.responseCode != BillingClient.BillingResponseCode.OK) main.post { log("billing ack: ${r.debugMessage}") }
        }
    }

    private fun loadPrice() {
        val c = client ?: return
        val item = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PRODUCT).setProductType(BillingClient.ProductType.INAPP).build()
        c.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(listOf(item)).build()) { result, found ->
            main.post {
                if (closed || removed) return@post
                product = found.productDetailsList.firstOrNull()
                if (result.responseCode != BillingClient.BillingResponseCode.OK || product == null)
                    log("billing: no product $PRODUCT (${result.debugMessage})")
                set(when {
                    result.responseCode != BillingClient.BillingResponseCode.OK -> Sale.Unavailable
                    else -> product?.forSale() ?: Sale.NotOffered       // Play has no such product yet
                })
            }
        }
    }

    /** Opens Google Play's own purchase sheet. */
    fun buy(activity: Activity) {
        val c = client ?: return
        val p = product ?: return
        val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(
            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(p).build())).build()
        val r = c.launchBillingFlow(activity, flow)
        if (r.responseCode != BillingClient.BillingResponseCode.OK) log("billing: ${r.debugMessage}")
    }

    fun close() { closed = true; client?.endConnection() }

    private fun ProductDetails?.forSale(): Sale = if (this == null) Sale.Unavailable
        else oneTimePurchaseOfferDetails?.formattedPrice?.let { Sale.ForSale(it) } ?: Sale.NotOffered

    private fun answer(a: PlayAnswer, s: Sale) {
        val now = RemoveAds.saved(a, removed)
        if (now != removed) { removed = now; prefs.edit().putBoolean(KEY, now).apply() }
        set(s)
    }

    private fun set(s: Sale) { sale = s; onChange() }

    companion object {
        /** The product ID in Play Console: one-time, not consumable. */
        const val PRODUCT = "remove_ads"
        private const val KEY = "adsRemoved"
    }
}
