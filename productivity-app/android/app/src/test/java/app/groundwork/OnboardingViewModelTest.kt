package app.groundwork

import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.OnboardingState
import app.groundwork.core.network.SaveSection
import app.groundwork.feature.onboarding.OnboardingViewModel
import app.groundwork.feature.onboarding.ProfileAnswers
import app.groundwork.feature.onboarding.Section
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val api = mockk<GroundworkApi>()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun resumesAtTheSavedStepWithSavedAnswers() = runTest {
        coEvery { api.onboarding() } returns OnboardingState(
            status = "in_progress", currentStep = "goals", version = 3,
            answers = mapOf("profile" to buildJsonObject { put("displayName", "Asha"); put("ageRange", "16-17"); put("timeZone", "Asia/Kolkata") }),
        )
        val vm = OnboardingViewModel(api)
        val ui = vm.ui.value
        assertEquals(Section.Goals, ui.section)
        assertEquals("Asha", ui.answers.profile.displayName)
        assertTrue(Section.Profile in ui.saved)
    }

    @Test fun savesTheSectionThenMovesOn() = runTest {
        coEvery { api.onboarding() } returns OnboardingState(currentStep = "profile")
        val body = slot<SaveSection>()
        coEvery { api.saveSection("profile", capture(body)) } returns JsonObject(emptyMap())
        val vm = OnboardingViewModel(api)
        vm.edit { copy(profile = ProfileAnswers("  Asha ", "16-17", "Asia/Kolkata")) }
        vm.next()
        assertEquals(Section.Sleep, vm.ui.value.section)
        assertEquals("sleep", body.captured.currentStep)
        assertEquals("Asha", body.captured.answers.jsonObject["displayName"]!!.jsonPrimitive.content)
    }

    @Test fun localProblemsStopTheSave() = runTest {
        coEvery { api.onboarding() } returns OnboardingState(currentStep = "profile")
        val vm = OnboardingViewModel(api)
        vm.next()
        assertEquals(Section.Profile, vm.ui.value.section)
        assertTrue(vm.ui.value.problems.isNotEmpty())
        coVerify(exactly = 0) { api.saveSection(any(), any()) }
    }

    @Test fun serverValidationMessagesAreShown() = runTest {
        coEvery { api.onboarding() } returns OnboardingState(currentStep = "profile")
        val error = """{"error":{"code":"validation_failed","message":"Some answers need attention.","details":[{"path":"timeZone","message":"Choose a valid time zone."}]}}"""
        coEvery { api.saveSection(any(), any()) } throws HttpException(Response.error<Any>(400, error.toResponseBody()))
        val vm = OnboardingViewModel(api)
        vm.edit { copy(profile = ProfileAnswers("Asha", "16-17", "Mars/Base")) }
        vm.next()
        assertEquals(listOf("Choose a valid time zone."), vm.ui.value.problems)
        assertEquals(Section.Profile, vm.ui.value.section)
    }

    @Test fun optionalSectionsCanBeSkipped() = runTest {
        coEvery { api.onboarding() } returns OnboardingState(currentStep = "challenges")
        coEvery { api.reviewOnboarding(any()) } returns app.groundwork.core.network.OnboardingReview(ok = true)
        val vm = OnboardingViewModel(api)
        vm.skip()
        assertEquals(Section.Notifications, vm.ui.value.section)
        vm.skip()
        assertNull(vm.ui.value.section) // review page
        assertEquals(true, vm.ui.value.review?.ok)
    }

    @Suppress("unused") private val keep = JsonPrimitive(1)
}
