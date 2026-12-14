package app.ascend.core.billing

import android.app.Activity
import app.ascend.core.network.AscendApi
import app.ascend.core.network.BillingConfig
import app.ascend.core.network.PlayPurchaseBody
import app.ascend.core.network.RestoreBody
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import app.ascend.core.premium.PremiumRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a purchase is. The screen shows one of these at a time. */
sealed interface Checkout {
    data object Idle : Checkout
    /** Opening Google Play's sheet. Buttons are disabled. */
    data object Opening : Checkout
    /** The sheet is open. */
    data object InGooglePlay : Checkout
    /** Google Play took the payment; Ascend's server is confirming it with Google. */
    data object Confirming : Checkout
    /** Google Play accepted the order but the payment hasn't completed (e.g. cash at a shop). */
    data object Pending : Checkout
    data object Done : Checkout
    data object Canceled : Checkout
    data class Failed(val message: String) : Checkout
    /** Paid at Google Play, but the server couldn't confirm it yet. Retrying is safe. */
    data class NotConfirmed(val message: String) : Checkout

    val busy: Boolean get() = this is Opening || this is InGooglePlay || this is Confirming
}

/** What a restore found, in words for the screen. */
data class RestoreReport(val message: String, val restored: Boolean)

@Qualifier @Retention(AnnotationRetention.BINARY) annotation class BillingScope

/**
 * Buying, confirming and restoring Google Play subscriptions.
 *
 * A purchase counts only once Ascend's server has confirmed it with Google and says
 * so; nothing here turns Premium on by itself. The server also acknowledges the
 * purchase. Purchase results are collected for the life of the app, so a purchase
 * that finishes while the Premium screen is closed is still confirmed; and any
 * purchase Google Play holds but hasn't been acknowledged is sent again on launch.
 */
@Singleton
class BillingRepository @Inject constructor(
    private val api: AscendApi,
    private val gateway: BillingGateway,
    private val premium: PremiumRepository,
    @BillingScope scope: CoroutineScope,
) {
    private val _checkout = MutableStateFlow<Checkout>(Checkout.Idle)
    val checkout: StateFlow<Checkout> = _checkout.asStateFlow()

    private var config: BillingConfig? = null
    val productId: String? get() = config?.productId
    private val confirming = Mutex()
    /** Paid purchases the server couldn't confirm yet, kept in memory for "Try again". */
    private var unconfirmed: List<OwnedPurchase> = emptyList()

    init {
        scope.launch { gateway.updates.collect { onUpdate(it) } }
    }

    private suspend fun config(): Result<BillingConfig> =
        config?.let { Result.success(it) } ?: apiCall { api.billingConfig() }.onSuccess { config = it }

    /** The plans with Google Play's prices, or why they can't be shown. */
    suspend fun offers(): Result<List<PlanOffer>> {
        val cfg = config().getOrElse { return Result.failure(it) }
        if (!cfg.available) return Result.failure(BillingFailure(BillingProblem.ProductMissing, SERVER_UNAVAILABLE))
        return gateway.offers(cfg.productId, cfg.basePlans.monthly, cfg.basePlans.yearly)
    }

    suspend fun buy(activity: Activity, offer: PlanOffer) {
        if (_checkout.value.busy) return
        _checkout.value = Checkout.Opening
        val cfg = config().getOrElse { _checkout.value = Checkout.Failed(it.failure.message); return }
        gateway.launch(activity, cfg.productId, offer, cfg.obfuscatedAccountId).fold(
            onSuccess = { if (_checkout.value == Checkout.Opening) _checkout.value = Checkout.InGooglePlay },
            onFailure = { _checkout.value = Checkout.Failed(messageFor(it)) },
        )
    }

    private suspend fun onUpdate(update: PurchaseUpdate) {
        when (update) {
            is PurchaseUpdate.Purchased -> {
                val productId = config?.productId
                val ours = update.purchases.filter { productId == null || productId in it.products }
                val paid = ours.filterNot { it.pending }
                when {
                    paid.isNotEmpty() -> confirm(paid)
                    ours.isNotEmpty() -> _checkout.value = Checkout.Pending
                    else -> _checkout.value = Checkout.Idle
                }
            }
            PurchaseUpdate.Canceled -> if (_checkout.value.busy) _checkout.value = Checkout.Canceled
            PurchaseUpdate.AlreadyOwned -> {
                // This Google account already subscribes: link it to this Ascend account if it can be.
                val report = restore()
                _checkout.value = if (report.restored) Checkout.Done else Checkout.Failed(report.message)
            }
            is PurchaseUpdate.Failed -> _checkout.value = Checkout.Failed(messageFor(BillingFailure(update.problem)))
        }
    }

    /** Sends paid purchases to the server. Safe to repeat: the server counts each purchase once. */
    private suspend fun confirm(purchases: List<OwnedPurchase>) = confirming.withLock {
        val cfg = config().getOrElse {
            unconfirmed = purchases
            _checkout.value = Checkout.NotConfirmed(NOT_CONFIRMED)
            return@withLock
        }
        _checkout.value = Checkout.Confirming
        var outcome: Checkout = Checkout.Idle
        for (purchase in purchases) {
            val result = apiCall { api.verifyPurchase(PlayPurchaseBody(purchase.purchaseToken, cfg.productId)) }
            outcome = result.fold(
                onSuccess = { verified ->
                    premium.accept(verified.premium)
                    when (verified.outcome) {
                        "active" -> Checkout.Done
                        "pending" -> Checkout.Pending
                        else -> Checkout.Failed("Google Play says this subscription isn't active.")
                    }
                },
                onFailure = { error ->
                    val f = error.failure
                    when {
                        // Offline, or the server or Google unreachable: the purchase is safe, try again.
                        f.isOffline || f.status == 503 || (f.status ?: 0) >= 500 -> {
                            unconfirmed = purchases
                            Checkout.NotConfirmed(NOT_CONFIRMED)
                        }
                        else -> Checkout.Failed(f.message)
                    }
                },
            )
            if (outcome is Checkout.NotConfirmed) break
        }
        if (outcome !is Checkout.NotConfirmed) unconfirmed = emptyList()
        _checkout.value = outcome
    }

    /** "Try again" after [Checkout.NotConfirmed]. */
    suspend fun retryConfirm() {
        val pending = unconfirmed.ifEmpty {
            gateway.ownedSubscriptions().getOrNull().orEmpty().filterNot { it.pending }
        }
        if (pending.isEmpty()) {
            _checkout.value = Checkout.Idle
            premium.refresh()
        } else {
            confirm(pending)
        }
    }

    fun dismiss() {
        if (!_checkout.value.busy) _checkout.value = Checkout.Idle
    }

    /**
     * Asks Google Play which subscriptions the phone's Play account holds and has the
     * server confirm them. Only purchases made for this Ascend account (or for none
     * yet) are restored; the server checks that with Google.
     */
    suspend fun restore(): RestoreReport {
        val cfg = config().getOrElse { return RestoreReport(it.failure.message, false) }
        if (!cfg.available) return RestoreReport(SERVER_UNAVAILABLE, false)
        val owned = gateway.ownedSubscriptions().getOrElse { return RestoreReport(messageFor(it), false) }
        val ours = owned.filter { cfg.productId in it.products }
        if (ours.isEmpty()) {
            premium.refresh()
            return RestoreReport("No Google Play subscription was found for the Google account on this phone.", false)
        }
        val body = RestoreBody(ours.filterNot { it.pending }.map { PlayPurchaseBody(it.purchaseToken, cfg.productId) })
        if (body.purchases.isEmpty()) return RestoreReport(PENDING_MESSAGE, false)
        return apiCall { api.restorePurchases(body) }.fold(
            onSuccess = { result ->
                premium.accept(result.premium)
                when {
                    result.restored > 0 -> RestoreReport("Premium restored.", true)
                    result.otherAccount > 0 -> RestoreReport(
                        "This Google account's subscription belongs to a different Ascend account. Sign in with that account to use it.",
                        false,
                    )
                    result.pending > 0 -> RestoreReport(PENDING_MESSAGE, false)
                    result.inactive > 0 -> RestoreReport("Your Google Play subscription has ended. You can subscribe again below.", false)
                    else -> RestoreReport("No active subscription was found to restore.", false)
                }
            },
            onFailure = {
                val f = it.failure
                val message = when {
                    f.isOffline -> OFFLINE
                    f.status == 503 -> "Google Play couldn't be reached to check your purchase. Try again in a moment."
                    else -> f.message
                }
                RestoreReport(message, false)
            },
        )
    }

    /**
     * On launch: purchases Google Play holds that the server never acknowledged (the
     * app closed mid-purchase, or the phone went offline) are sent again. Google
     * refunds a purchase that isn't acknowledged within three days. Quiet: no messages.
     */
    suspend fun confirmMissed() {
        val cfg = config().getOrNull() ?: return
        if (!cfg.available) return
        val missed = gateway.ownedSubscriptions().getOrNull().orEmpty()
            .filter { !it.pending && !it.acknowledged && cfg.productId in it.products }
        if (missed.isEmpty()) return
        apiCall { api.restorePurchases(RestoreBody(missed.map { PlayPurchaseBody(it.purchaseToken, cfg.productId) })) }
            .onSuccess { premium.accept(it.premium) }
    }

    /** On sign-out: the next account gets its own configuration and a clean slate. */
    fun clear() {
        config = null
        unconfirmed = emptyList()
        _checkout.value = Checkout.Idle
    }

    companion object {
        const val NOT_CONFIRMED =
            "Your payment went through Google Play, but we couldn't confirm it yet. You won't be charged again. Try again when you're online."
        const val PENDING_MESSAGE =
            "Your payment is still pending with Google Play. Premium starts as soon as it completes."
        const val OFFLINE = "You're offline. Connect and try again."
        const val SERVER_UNAVAILABLE = "Subscriptions aren't available right now. Try again later."

        fun messageFor(error: Throwable): String = when ((error as? BillingFailure)?.problem) {
            BillingProblem.Unavailable -> "Google Play billing isn't available on this phone. Check that the Play Store is installed and signed in."
            BillingProblem.ServiceDown -> "Google Play isn't responding. Try again in a moment."
            BillingProblem.Network -> OFFLINE
            BillingProblem.ProductMissing -> error.message?.takeIf { it == SERVER_UNAVAILABLE } ?: "Premium plans aren't available from Google Play right now."
            BillingProblem.Other -> "Google Play couldn't complete that. Try again."
            null -> error.failure.message
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object BillingScopeModule {
    @Provides @Singleton @BillingScope
    fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}
