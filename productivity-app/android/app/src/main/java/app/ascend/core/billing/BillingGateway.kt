package app.ascend.core.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class Plan { Monthly, Yearly }

/**
 * A base plan as Google Play offers it to this person: the price is already in their
 * currency and formatted by Google. Only base plans are offered: no trials or
 * promotional offers.
 */
data class PlanOffer(
    val plan: Plan,
    val basePlanId: String,
    val formattedPrice: String,
    /** ISO 8601, e.g. P1M or P1Y. */
    val billingPeriod: String,
    internal val offerToken: String,
)

data class OwnedPurchase(
    val purchaseToken: String,
    val products: List<String>,
    val pending: Boolean,
    /** Acknowledged with Google. Ascend's server does this once it has confirmed the purchase. */
    val acknowledged: Boolean = false,
)

/** Why Google Play couldn't do something, in terms the screen can explain. */
enum class BillingProblem {
    /** No Play Store, an old one, or billing not supported for this account or country. */
    Unavailable,
    /** The Play service didn't answer; worth retrying. */
    ServiceDown,
    Network,
    /** The product isn't set up in Play Console, or not available to this person. */
    ProductMissing,
    Other,
}

class BillingFailure(val problem: BillingProblem, message: String? = null) : Exception(message ?: problem.name)

/** What came back from the purchase sheet. */
sealed interface PurchaseUpdate {
    data class Purchased(val purchases: List<OwnedPurchase>) : PurchaseUpdate
    data object Canceled : PurchaseUpdate
    data object AlreadyOwned : PurchaseUpdate
    data class Failed(val problem: BillingProblem) : PurchaseUpdate
}

/** Google Play Billing, behind an interface so the purchase logic can be tested without Play. */
interface BillingGateway {
    val updates: SharedFlow<PurchaseUpdate>
    suspend fun offers(productId: String, monthlyBasePlan: String, yearlyBasePlan: String): Result<List<PlanOffer>>
    /** Opens Google Play's purchase sheet. The outcome arrives on [updates]. */
    suspend fun launch(activity: Activity, productId: String, offer: PlanOffer, obfuscatedAccountId: String): Result<Unit>
    /** Subscriptions Google Play holds for the phone's Play account, including suspended ones. */
    suspend fun ownedSubscriptions(): Result<List<OwnedPurchase>>
}

internal fun problemFor(code: Int): BillingProblem = when (code) {
    BillingResponseCode.BILLING_UNAVAILABLE, BillingResponseCode.FEATURE_NOT_SUPPORTED -> BillingProblem.Unavailable
    BillingResponseCode.SERVICE_UNAVAILABLE, BillingResponseCode.SERVICE_DISCONNECTED, BillingResponseCode.SERVICE_TIMEOUT -> BillingProblem.ServiceDown
    BillingResponseCode.NETWORK_ERROR -> BillingProblem.Network
    BillingResponseCode.ITEM_UNAVAILABLE, BillingResponseCode.DEVELOPER_ERROR -> BillingProblem.ProductMissing
    else -> BillingProblem.Other
}

@Singleton
class PlayBillingGateway @Inject constructor(@ApplicationContext private val context: Context) : BillingGateway {
    private val _updates = MutableSharedFlow<PurchaseUpdate>(extraBufferCapacity = 8)
    override val updates: SharedFlow<PurchaseUpdate> = _updates.asSharedFlow()

    /** Product details from the last query, by offer token: launching needs the object itself. */
    private val details = ConcurrentHashMap<String, ProductDetails>()
    private val connecting = Mutex()

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000L
    }

    private val client: BillingClient by lazy {
        BillingClient.newBuilder(context)
            .setListener { result, purchases -> _updates.tryEmit(toUpdate(result, purchases)) }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build()
    }

    private fun toUpdate(result: BillingResult, purchases: List<Purchase>?): PurchaseUpdate = when (result.responseCode) {
        BillingResponseCode.OK -> PurchaseUpdate.Purchased(purchases.orEmpty().map { it.toOwned() })
        BillingResponseCode.USER_CANCELED -> PurchaseUpdate.Canceled
        BillingResponseCode.ITEM_ALREADY_OWNED -> PurchaseUpdate.AlreadyOwned
        else -> PurchaseUpdate.Failed(problemFor(result.responseCode))
    }

    private fun Purchase.toOwned() = OwnedPurchase(
        purchaseToken = purchaseToken,
        products = products,
        pending = purchaseState == Purchase.PurchaseState.PENDING,
        acknowledged = isAcknowledged,
    )

    private suspend fun connect(): BillingResult = connecting.withLock {
        if (client.isReady) return@withLock BillingResult.newBuilder().setResponseCode(BillingResponseCode.OK).build()
        suspendCancellableCoroutine { continuation ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (continuation.isActive) continuation.resume(result)
                }

                override fun onBillingServiceDisconnected() {
                    // Auto-reconnection re-establishes it on the next call.
                }
            })
        }
    }

    private suspend fun ready(): Result<Unit> {
        val result = try {
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { connect() }
                ?: return Result.failure(BillingFailure(BillingProblem.ServiceDown, "Play billing didn't connect"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            return Result.failure(BillingFailure(BillingProblem.Unavailable, e.message))
        }
        return if (result.responseCode == BillingResponseCode.OK) Result.success(Unit)
        else Result.failure(BillingFailure(problemFor(result.responseCode), result.debugMessage))
    }

    override suspend fun offers(productId: String, monthlyBasePlan: String, yearlyBasePlan: String): Result<List<PlanOffer>> {
        ready().onFailure { return Result.failure(it) }
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(productId).setProductType(BillingClient.ProductType.SUBS).build()),
        ).build()
        val result = client.queryProductDetails(params)
        if (result.billingResult.responseCode != BillingResponseCode.OK) {
            return Result.failure(BillingFailure(problemFor(result.billingResult.responseCode), result.billingResult.debugMessage))
        }
        val product = result.productDetailsList.orEmpty().firstOrNull { it.productId == productId }
            ?: return Result.failure(BillingFailure(BillingProblem.ProductMissing))
        val offers = product.subscriptionOfferDetails.orEmpty()
            // Base plans only (an offer id marks a trial or promotion).
            .filter { it.offerId == null }
            .mapNotNull { offer ->
                val plan = when (offer.basePlanId) {
                    monthlyBasePlan -> Plan.Monthly
                    yearlyBasePlan -> Plan.Yearly
                    else -> return@mapNotNull null
                }
                // The recurring phase is the last one; a base plan without offers has just one.
                val phase = offer.pricingPhases.pricingPhaseList.lastOrNull() ?: return@mapNotNull null
                details[offer.offerToken] = product
                PlanOffer(plan, offer.basePlanId, phase.formattedPrice, phase.billingPeriod, offer.offerToken)
            }
            .sortedBy { it.plan.ordinal }
        return if (offers.isEmpty()) Result.failure(BillingFailure(BillingProblem.ProductMissing)) else Result.success(offers)
    }

    override suspend fun launch(activity: Activity, productId: String, offer: PlanOffer, obfuscatedAccountId: String): Result<Unit> {
        ready().onFailure { return Result.failure(it) }
        val product = details[offer.offerToken] ?: return Result.failure(BillingFailure(BillingProblem.ProductMissing))
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).setOfferToken(offer.offerToken).build()),
            )
            .setObfuscatedAccountId(obfuscatedAccountId)
            .build()
        val result = client.launchBillingFlow(activity, params)
        return if (result.responseCode == BillingResponseCode.OK) Result.success(Unit)
        else Result.failure(BillingFailure(problemFor(result.responseCode), result.debugMessage))
    }

    override suspend fun ownedSubscriptions(): Result<List<OwnedPurchase>> {
        ready().onFailure { return Result.failure(it) }
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.SUBS)
            .includeSuspendedSubscriptions(true)
            .build()
        val result = client.queryPurchasesAsync(params)
        if (result.billingResult.responseCode != BillingResponseCode.OK) {
            return Result.failure(BillingFailure(problemFor(result.billingResult.responseCode), result.billingResult.debugMessage))
        }
        return Result.success(result.purchasesList.map { it.toOwned() })
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BillingModule {
    @Binds abstract fun bindGateway(impl: PlayBillingGateway): BillingGateway
}
