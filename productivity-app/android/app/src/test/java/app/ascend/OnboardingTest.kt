package app.ascend

import app.ascend.core.network.ApiJson
import app.ascend.feature.onboarding.Activity
import app.ascend.feature.onboarding.ActivitiesAnswers
import app.ascend.feature.onboarding.Answers
import app.ascend.feature.onboarding.Commitment
import app.ascend.feature.onboarding.CommitmentsAnswers
import app.ascend.feature.onboarding.GoalChoice
import app.ascend.feature.onboarding.GoalsAnswers
import app.ascend.feature.onboarding.OnboardingViewModel
import app.ascend.feature.onboarding.ProfileAnswers
import app.ascend.feature.onboarding.Section
import app.ascend.feature.onboarding.SectionCheck
import app.ascend.feature.onboarding.SleepAnswers
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    @Test fun requiredSectionsAreTheBackendOnes() {
        assertEquals(
            listOf("profile", "sleep", "commitments", "goals", "availability", "activities", "routine_style"),
            Section.entries.filter { it.required }.map { it.key },
        )
    }

    @Test fun profileNeedsNameAndAgeRange() {
        assertEquals(2, SectionCheck.problems(Section.Profile, Answers(profile = ProfileAnswers())).size)
        assertTrue(SectionCheck.problems(Section.Profile, Answers(profile = ProfileAnswers("Asha", "16-17", "Asia/Kolkata"))).isEmpty())
    }

    @Test fun commitmentsMustLastTenMinutes() {
        val bad = Answers(commitments = CommitmentsAnswers(listOf(Commitment(name = "School", start = "09:00", end = "09:05"))))
        assertFalse(SectionCheck.problems(Section.Commitments, bad).isEmpty())
        val ok = Answers(commitments = CommitmentsAnswers(listOf(Commitment(name = "School"))))
        assertTrue(SectionCheck.problems(Section.Commitments, ok).isEmpty())
    }

    @Test fun primaryGoalMustBeSelected() {
        val math = GoalChoice("academics", "Academics")
        val gym = GoalChoice("fitness", "Fitness")
        assertFalse(SectionCheck.problems(Section.Goals, Answers(goals = GoalsAnswers(listOf(math), gym))).isEmpty())
        assertTrue(SectionCheck.problems(Section.Goals, Answers(goals = GoalsAnswers(listOf(math, gym), gym.copy(label = "fitness")))).isEmpty())
    }

    @Test fun customActivityNeedsALabel() {
        assertFalse(SectionCheck.problems(Section.Activities, Answers(activities = ActivitiesAnswers(listOf(Activity("custom", ""))))).isEmpty())
    }

    @Test fun sleepDropsAlternateWhenEveryDayIsUsual() {
        val json = OnboardingViewModel.encode(Section.Sleep, Answers(sleep = SleepAnswers(usualDays = (1..7).toList())))
        assertFalse("alternate" in json.jsonObject)
        val partial = OnboardingViewModel.encode(Section.Sleep, Answers(sleep = SleepAnswers(usualDays = listOf(1, 2, 3, 4, 5))))
        assertTrue("alternate" in partial.jsonObject)
    }

    @Test fun encodedKeysMatchTheApi() {
        val json = OnboardingViewModel.encode(Section.Commitments, Answers(commitments = CommitmentsAnswers(listOf(Commitment(name = "Work", kind = "work")))))
        val item = json.jsonObject["items"].toString()
        listOf("name", "kind", "start", "end", "days", "travelMinutes").forEach { assertTrue("missing $it", "\"$it\"" in item) }
        val back = ApiJson.decodeFromJsonElement(CommitmentsAnswers.serializer(), json)
        assertEquals("Work", back.items.single().name)
    }

    @Test fun minutesParsesTimes() {
        assertEquals(450, SectionCheck.minutes("07:30"))
        assertEquals(0, SectionCheck.minutes("bad"))
    }

    @Test fun activitiesSendWhatTheSteppersShow() {
        // Untouched steppers show 30 min and 3 a week, so that is what the planner gets.
        val json = OnboardingViewModel.encode(Section.Activities, Answers(activities = ActivitiesAnswers(listOf(Activity("exercise", "Exercise")))))
        val sent = ApiJson.decodeFromJsonElement(ActivitiesAnswers.serializer(), json).selected.single()
        assertEquals(Activity.DEFAULT_MINUTES, sent.minutesPerSession)
        assertEquals(Activity.DEFAULT_PER_WEEK, sent.sessionsPerWeek)
        val chosen = OnboardingViewModel.encode(Section.Activities, Answers(activities = ActivitiesAnswers(listOf(Activity("exercise", "Exercise", minutesPerSession = 45, sessionsPerWeek = 5)))))
        assertEquals(45, ApiJson.decodeFromJsonElement(ActivitiesAnswers.serializer(), chosen).selected.single().minutesPerSession)
    }
}
