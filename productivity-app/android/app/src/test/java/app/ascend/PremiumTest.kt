package app.ascend

import app.ascend.core.network.AscendApi
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.RedeemEntitlement
import app.ascend.core.network.RedeemResult
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.premium.PremiumState
import app.ascend.designsystem.StreakPalette
import app.ascend.designsystem.StreakWeek
import app.ascend.feature.premium.RedeemStage
import app.ascend.feature.premium.RedeemViewModel
import app.ascend.feature.premium.premiumHeadline
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class PremiumTest {
    private val api = mockk<AscendApi>()
    private val lifetime = PremiumStatus(hasPremium = true, entitlementType = "founder_lifetime", source = "founder_code")

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun premiumIsUnknownUntilTheServerAnswers() = runTest {
        val repo = PremiumRepository(api)
        assertEquals(PremiumState.Unknown, repo.state.value)
        assertFalse(repo.state.value.hasPremium)
    }

    @Test fun anOfflineCheckNeverTurnsPremiumOn() = runTest {
        coEvery { api.premium() } throws IOException("offline")
        val repo = PremiumRepository(api)
        repo.refresh()
        assertEquals(PremiumState.Unknown, repo.state.value)
        assertFalse(repo.state.value.hasPremium)
    }

    @Test fun aKnownAnswerSurvivesALaterOfflineCheckAndClearsOnSignOut() = runTest {
        coEvery { api.premium() } returns lifetime
        val repo = PremiumRepository(api)
        repo.refresh()
        assertTrue(repo.state.value.isLifetime)
        coEvery { api.premium() } throws IOException("offline")
        repo.refresh()
        assertTrue(repo.state.value.isLifetime)
        repo.clear()
        assertEquals(PremiumState.Unknown, repo.state.value)
    }

    @Test fun redeemingStoresTheServersAnswer() = runTest {
        coEvery { api.redeemCode(any()) } returns RedeemResult(true, false, RedeemEntitlement("founder_lifetime", "active"), lifetime)
        val vm = RedeemViewModel(PremiumRepository(api))
        vm.redeem("ASCEND-FOUNDER-ABCD-EFGH")
        assertEquals(RedeemStage.Done(alreadyActive = false), vm.stage.value)
    }

    @Test fun aRejectedCodeShowsTheServersGenericMessage() = runTest {
        val body = """{"error":{"code":"validation_failed","message":"That code can't be redeemed. Check it and try again."}}"""
        coEvery { api.redeemCode(any()) } throws HttpException(Response.error<Any>(422, body.toResponseBody()))
        val repo = PremiumRepository(api)
        val vm = RedeemViewModel(repo)
        vm.redeem("ASCEND-FOUNDER-WRONG-CODE")
        val stage = vm.stage.value
        assertEquals(RedeemStage.Failed("That code can't be redeemed. Check it and try again."), stage)
        assertFalse(repo.state.value.hasPremium)
        vm.edit()
        assertEquals(RedeemStage.Entering, vm.stage.value)
    }

    @Test fun shortInputIsNotSent() = runTest {
        val vm = RedeemViewModel(PremiumRepository(api))
        assertFalse(vm.canSubmit("ABC-12"))
        vm.redeem("ABC-12")
        coVerify(exactly = 0) { api.redeemCode(any()) }
        assertTrue(vm.canSubmit("ASCEND-FOUNDER"))
    }

    @Test fun headlinesUsePlainWords() {
        assertEquals("Ascend Free", premiumHeadline(null))
        assertEquals("Ascend Free", premiumHeadline(PremiumStatus(hasPremium = false)))
        assertEquals("Lifetime Premium", premiumHeadline(lifetime))
        assertEquals("Premium, yearly", premiumHeadline(PremiumStatus(true, "google_play_yearly", "google_play", "2027-01-01T00:00:00Z")))
        assertEquals("Premium, monthly", premiumHeadline(PremiumStatus(true, "google_play_monthly", "google_play", "2027-01-01T00:00:00Z")))
    }

    @Test fun streakWeekCountsDaysAndWeeks() {
        assertEquals(0, StreakWeek(0).daysThisWeek)
        assertEquals(1, StreakWeek(1).daysThisWeek)
        assertEquals(7, StreakWeek(7).daysThisWeek)
        assertEquals(1, StreakWeek(7).week)
        assertEquals(1, StreakWeek(8).daysThisWeek)
        assertEquals(2, StreakWeek(8).week)
        assertEquals(3, StreakWeek(15).week)
    }

    @Test fun streakLabelsNameEachDay() {
        assertEquals("First day", StreakWeek(1).label())
        assertEquals("Third day", StreakWeek(3).label())
        assertEquals("Full week. That's a real habit forming.", StreakWeek(7).label())
        assertEquals("Second day of week 2", StreakWeek(9).label())
        assertEquals("Week 2 complete", StreakWeek(14).label())
    }

    @Test fun everyDayHasItsOwnShadeInBothThemes() {
        assertEquals(7, StreakPalette.light.size)
        assertEquals(7, StreakPalette.dark.size)
        assertEquals(7, StreakPalette.light.map { it.fill }.toSet().size)
        assertEquals(7, StreakPalette.dark.map { it.fill }.toSet().size)
    }
}
