package app.ascend

import android.app.Activity
import app.ascend.core.billing.BillingGateway
import app.ascend.core.billing.OwnedPurchase
import app.ascend.core.billing.Plan
import app.ascend.core.billing.PlanOffer
import app.ascend.core.billing.PurchaseUpdate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Google Play stand-in: tests decide what the sheet returns and what the phone owns. */
class FakeBillingGateway : BillingGateway {
    private val _updates = MutableSharedFlow<PurchaseUpdate>(extraBufferCapacity = 8)
    override val updates: SharedFlow<PurchaseUpdate> = _updates

    var offers: Result<List<PlanOffer>> = Result.success(
        listOf(
            PlanOffer(Plan.Monthly, "monthly", "₹199.00", "P1M", "tok-monthly"),
            PlanOffer(Plan.Yearly, "yearly", "₹1,499.00", "P1Y", "tok-yearly"),
        ),
    )
    var owned: Result<List<OwnedPurchase>> = Result.success(emptyList())
    var launchResult: Result<Unit> = Result.success(Unit)
    val launches = mutableListOf<Pair<PlanOffer, String>>()

    override suspend fun offers(productId: String, monthlyBasePlan: String, yearlyBasePlan: String) = offers

    override suspend fun launch(activity: Activity, productId: String, offer: PlanOffer, obfuscatedAccountId: String): Result<Unit> {
        launches += offer to obfuscatedAccountId
        return launchResult
    }

    override suspend fun ownedSubscriptions() = owned

    suspend fun emit(update: PurchaseUpdate) = _updates.emit(update)
}
