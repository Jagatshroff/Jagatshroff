package app.ascend

import android.app.Activity
import app.ascend.core.billing.BillingFailure
import app.ascend.core.billing.BillingProblem
import app.ascend.core.billing.BillingRepository
import app.ascend.core.billing.Checkout
import app.ascend.core.billing.OwnedPurchase
import app.ascend.core.billing.PurchaseUpdate
import app.ascend.core.network.AscendApi
import app.ascend.core.network.BillingBasePlans
import app.ascend.core.network.BillingConfig
import app.ascend.core.network.PlaySubscription
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.RestoreResult
import app.ascend.core.network.VerifyResult
import app.ascend.core.premium.PremiumRepository
import app.ascend.feature.premium.periodWords
import app.ascend.feature.premium.premiumDetail
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class BillingTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val api = mockk<AscendApi>()
    private val gateway = FakeBillingGateway()
    private val activity = mockk<Activity>()
    private val config = BillingConfig(true, "ascend_premium", BillingBasePlans("monthly", "yearly"), "acct-hash")
    private val free = PremiumStatus(hasPremium = false)
    private val monthly = PremiumStatus(true, "google_play_monthly", "google_play", "2027-01-14T00:00:00Z")
    private val paid = OwnedPurchase("token-1", listOf("ascend_premium"), pending = false)

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { api.billingConfig() } returns config
        coEvery { api.premium() } returns free
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.repo(premium: PremiumRepository = PremiumRepository(api)) =
        BillingRepository(api, gateway, premium, backgroundScope)

    private fun http(status: Int, message: String = "x") = HttpException(
        Response.error<Any>(status, """{"error":{"code":"e","message":"$message"}}""".toResponseBody()),
    )

    @Test fun plansComeFromGooglePlayWithTheServersProduct() = runTest(dispatcher) {
        val offers = repo().offers().getOrThrow()
        assertEquals(listOf("₹199.00", "₹1,499.00"), offers.map { it.formattedPrice })
    }

    @Test fun plansAreUnavailableWhenTheServerHasNoBilling() = runTest(dispatcher) {
        coEvery { api.billingConfig() } returns config.copy(available = false)
        val result = repo().offers()
        assertTrue(result.isFailure)
        assertEquals(BillingRepository.SERVER_UNAVAILABLE, BillingRepository.messageFor(result.exceptionOrNull()!!))
    }

    @Test fun aPurchaseCountsOnlyAfterTheServerConfirmsIt() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)
        val offer = billing.offers().getOrThrow().first()
        billing.buy(activity, offer)
        assertEquals(Checkout.InGooglePlay, billing.checkout.value)
        assertEquals("acct-hash", gateway.launches.single().second)
        assertFalse(premium.state.value.hasPremium)

        coEvery { api.verifyPurchase(any()) } returns VerifyResult("active", monthly)
        gateway.emit(PurchaseUpdate.Purchased(listOf(paid)))
        assertEquals(Checkout.Done, billing.checkout.value)
        assertTrue(premium.state.value.hasPremium)
        coVerify(exactly = 1) { api.verifyPurchase(match { it.purchaseToken == "token-1" && it.productId == "ascend_premium" }) }
    }

    @Test fun aSecondTapWhileBusyDoesNotOpenAnotherSheet() = runTest(dispatcher) {
        val billing = repo()
        val offer = billing.offers().getOrThrow().first()
        billing.buy(activity, offer)
        billing.buy(activity, offer)
        assertEquals(1, gateway.launches.size)
    }

    @Test fun canceledAtGooglePlayChangesNothing() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)
        billing.buy(activity, billing.offers().getOrThrow().first())
        gateway.emit(PurchaseUpdate.Canceled)
        assertEquals(Checkout.Canceled, billing.checkout.value)
        assertFalse(premium.state.value.hasPremium)
        coVerify(exactly = 0) { api.verifyPurchase(any()) }
    }

    @Test fun aPendingPaymentIsNotPremium() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)
        billing.buy(activity, billing.offers().getOrThrow().first())
        gateway.emit(PurchaseUpdate.Purchased(listOf(paid.copy(pending = true))))
        assertEquals(Checkout.Pending, billing.checkout.value)
        assertFalse(premium.state.value.hasPremium)
        coVerify(exactly = 0) { api.verifyPurchase(any()) }
    }

    @Test fun aPlayErrorIsExplained() = runTest(dispatcher) {
        val billing = repo()
        billing.buy(activity, billing.offers().getOrThrow().first())
        gateway.emit(PurchaseUpdate.Failed(BillingProblem.Network))
        assertEquals(Checkout.Failed("You're offline. Connect and try again."), billing.checkout.value)
    }

    @Test fun aLaunchFailureIsExplained() = runTest(dispatcher) {
        val billing = repo()
        val offer = billing.offers().getOrThrow().first()
        gateway.launchResult = Result.failure(BillingFailure(BillingProblem.Unavailable))
        billing.buy(activity, offer)
        assertTrue((billing.checkout.value as Checkout.Failed).message.contains("isn't available on this phone"))
    }

    @Test fun anUnreachableServerKeepsThePurchaseForRetry() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)
        billing.buy(activity, billing.offers().getOrThrow().first())
        coEvery { api.verifyPurchase(any()) } throws IOException("offline")
        gateway.emit(PurchaseUpdate.Purchased(listOf(paid)))
        assertEquals(Checkout.NotConfirmed(BillingRepository.NOT_CONFIRMED), billing.checkout.value)
        assertFalse(premium.state.value.hasPremium)

        coEvery { api.verifyPurchase(any()) } returns VerifyResult("active", monthly)
        billing.retryConfirm()
        assertEquals(Checkout.Done, billing.checkout.value)
        assertTrue(premium.state.value.hasPremium)
    }

    @Test fun googleUnavailableAtTheServerIsRetryable() = runTest(dispatcher) {
        val billing = repo()
        billing.offers()
        coEvery { api.verifyPurchase(any()) } throws http(503, "Google Play can't be reached right now.")
        gateway.emit(PurchaseUpdate.Purchased(listOf(paid)))
        assertTrue(billing.checkout.value is Checkout.NotConfirmed)
    }

    @Test fun aPurchaseForAnotherAccountIsRefused() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)
        billing.offers()
        coEvery { api.verifyPurchase(any()) } throws http(409, "This purchase belongs to a different Ascend account.")
        gateway.emit(PurchaseUpdate.Purchased(listOf(paid)))
        assertEquals(Checkout.Failed("This purchase belongs to a different Ascend account."), billing.checkout.value)
        assertFalse(premium.state.value.hasPremium)
    }

    @Test fun alreadyOwnedRestoresInstead() = runTest(dispatcher) {
        val billing = repo()
        billing.offers()
        gateway.owned = Result.success(listOf(paid))
        coEvery { api.restorePurchases(any()) } returns RestoreResult(1, 1, 0, 0, 0, 0, 0, monthly)
        gateway.emit(PurchaseUpdate.AlreadyOwned)
        assertEquals(Checkout.Done, billing.checkout.value)
    }

    @Test fun restoreReportsEachOutcome() = runTest(dispatcher) {
        val premium = PremiumRepository(api)
        val billing = repo(premium)

        assertEquals("No Google Play subscription was found for the Google account on this phone.", billing.restore().message)

        gateway.owned = Result.success(listOf(paid))
        coEvery { api.restorePurchases(any()) } returns RestoreResult(1, 1, 0, 0, 0, 0, 0, monthly)
        val restored = billing.restore()
        assertTrue(restored.restored)
        assertTrue(premium.state.value.hasPremium)

        coEvery { api.restorePurchases(any()) } returns RestoreResult(1, 0, 0, 0, 1, 0, 0, free)
        assertTrue(billing.restore().message.contains("different Ascend account"))

        coEvery { api.restorePurchases(any()) } returns RestoreResult(1, 0, 0, 1, 0, 0, 0, free)
        assertTrue(billing.restore().message.contains("has ended"))

        coEvery { api.restorePurchases(any()) } throws IOException("offline")
        assertEquals(BillingRepository.OFFLINE, billing.restore().message)

        coEvery { api.restorePurchases(any()) } throws http(503)
        assertTrue(billing.restore().message.contains("couldn't be reached"))

        gateway.owned = Result.success(listOf(paid.copy(pending = true)))
        assertEquals(BillingRepository.PENDING_MESSAGE, billing.restore().message)

        gateway.owned = Result.failure(BillingFailure(BillingProblem.ServiceDown))
        assertEquals("Google Play isn't responding. Try again in a moment.", billing.restore().message)
    }

    @Test fun otherProductsAreIgnored() = runTest(dispatcher) {
        val billing = repo()
        gateway.owned = Result.success(listOf(OwnedPurchase("t", listOf("something_else"), false)))
        assertFalse(billing.restore().restored)
        coVerify(exactly = 0) { api.restorePurchases(any()) }
    }

    @Test fun launchSendsOnlyUnacknowledgedPaidPurchases() = runTest(dispatcher) {
        val billing = repo()
        gateway.owned = Result.success(
            listOf(
                paid.copy(purchaseToken = "done", acknowledged = true),
                paid.copy(purchaseToken = "missed"),
                paid.copy(purchaseToken = "waiting", pending = true),
            ),
        )
        coEvery { api.restorePurchases(any()) } returns RestoreResult(1, 1, 0, 0, 0, 0, 0, monthly)
        billing.confirmMissed()
        coVerify(exactly = 1) { api.restorePurchases(match { body -> body.purchases.map { it.purchaseToken } == listOf("missed") }) }
    }

    @Test fun signOutForgetsTheAccountsConfiguration() = runTest(dispatcher) {
        val billing = repo()
        billing.offers()
        billing.clear()
        billing.offers()
        coVerify(exactly = 2) { api.billingConfig() }
        assertEquals(Checkout.Idle, billing.checkout.value)
    }

    @Test fun statusWordsFollowTheServersState() {
        fun sub(state: String, renewing: Boolean = true) = PlaySubscription(state, "monthly", renewing, "2027-01-14T00:00:00Z")
        assertEquals("Renews on 14 January 2027 through Google Play.", premiumDetail(monthly.copy(subscription = sub("active"))))
        assertEquals("Canceled. Premium stays on until 14 January 2027.", premiumDetail(monthly.copy(subscription = sub("active", false))))
        assertTrue(premiumDetail(monthly.copy(subscription = sub("in_grace_period"))).contains("couldn't take your last payment"))
        assertTrue(premiumDetail(free.copy(subscription = sub("on_hold"))).contains("Premium is off"))
        assertTrue(premiumDetail(free.copy(subscription = sub("revoked", false))).contains("refunded"))
        assertEquals("Your subscription ended on 14 January 2027.", premiumDetail(free.copy(subscription = sub("expired", false))))
        // Lifetime wins whatever the subscription says.
        val lifetime = PremiumStatus(true, "founder_lifetime", "founder_code", subscription = sub("expired", false))
        assertTrue(premiumDetail(lifetime).startsWith("Founder access"))
    }

    @Test fun billingPeriodsInPlainWords() {
        assertEquals("month", periodWords("P1M"))
        assertEquals("year", periodWords("P1Y"))
        assertEquals("3 months", periodWords("P3M"))
        assertEquals("week", periodWords("P1W"))
    }
}
