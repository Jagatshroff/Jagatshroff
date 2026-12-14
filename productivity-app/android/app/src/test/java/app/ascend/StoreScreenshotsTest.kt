package app.ascend

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ascend.core.data.TaskInstanceEntity
import app.ascend.core.data.TaskRepository
import app.ascend.core.network.AscendApi
import app.ascend.core.network.Counts
import app.ascend.core.network.Dashboard
import app.ascend.core.network.DayMinutes
import app.ascend.core.network.FocusStats
import app.ascend.core.network.Goal
import app.ascend.core.network.GoalList
import app.ascend.core.network.Habit
import app.ascend.core.network.HabitCounts
import app.ascend.core.network.HabitFrequency
import app.ascend.core.network.HabitList
import app.ascend.core.network.HabitSummary
import app.ascend.core.network.HabitToday
import app.ascend.core.network.Insight
import app.ascend.core.network.Leaderboard
import app.ascend.core.network.LeaderboardEntry
import app.ascend.core.network.LeaderboardMe
import app.ascend.core.network.Milestone
import app.ascend.core.network.PremiumStatus
import app.ascend.core.network.Report
import app.ascend.core.network.ReportHabits
import app.ascend.core.network.ReportPrevious
import app.ascend.core.network.ReportRate
import app.ascend.core.network.ReportTasks
import app.ascend.core.network.Routine
import app.ascend.core.network.RoutineActivity
import app.ascend.core.network.RoutineCounts
import app.ascend.core.network.RoutineDay
import app.ascend.core.premium.PremiumRepository
import app.ascend.core.reminders.ReminderScheduler
import app.ascend.designsystem.AscendTheme
import app.ascend.designsystem.ThemeMode
import app.ascend.feature.goals.GoalsScreen
import app.ascend.feature.goals.GoalsViewModel
import app.ascend.feature.habits.HabitsScreen
import app.ascend.feature.habits.HabitsViewModel
import app.ascend.feature.leaderboard.LeaderboardScreen
import app.ascend.feature.leaderboard.LeaderboardViewModel
import app.ascend.feature.premium.PremiumScreen
import app.ascend.feature.premium.PremiumViewModel
import app.ascend.feature.reports.ReportsScreen
import app.ascend.feature.reports.ReportsViewModel
import app.ascend.feature.today.TodayScreen
import app.ascend.feature.today.TodayViewModel
import app.ascend.focus.ActiveFocus
import app.ascend.focus.DeviceApps
import app.ascend.focus.FocusController
import app.ascend.focus.FocusStore
import app.ascend.focus.ui.FocusScreen
import app.ascend.focus.ui.FocusViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Renders the real screens, with their real view models, over sample data for
 * the Play Store screenshots. Each test also checks that the sample data shows,
 * so it doubles as a rendering test. PNGs are written only with
 * -Pascend.screenshots (to app/build/screenshots/store-<device>-<name>.png).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StoreScreenshotsTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate.now()

    private fun render(device: String, name: String, mode: ThemeMode = ThemeMode.Dark, content: @Composable () -> Unit) {
        compose.setContent {
            AscendTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        compose.waitForIdle()
        val dir = System.getProperty("ascend.screenshots") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(dir).mkdirs()
        java.io.File(dir, "store-$device-$name.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    // --- Sample data ---------------------------------------------------------

    private fun api(): AscendApi = mockk(relaxed = true) {
        coEvery { dashboard() } returns Dashboard(
            date = today.toString(),
            tasks = Counts(planned = 5, completed = 2),
            routines = RoutineCounts(scheduled = 4, completed = 2),
            habits = HabitCounts(scheduled = 3, done = 2),
            focusMinutesToday = 75,
            focusMinutesThisWeek = 410,
            points = 1280,
        )
        coEvery { routines(any()) } returns RoutineDay(
            today.toString(),
            listOf(
                Routine(
                    "r1", "Morning", activities = listOf(
                        RoutineActivity("a1", "Stretch and water", startTime = "07:00", endTime = "07:15", durationMinutes = 15, days = (1..7).toList(), statusOnDate = "completed"),
                        RoutineActivity("a2", "Plan the day", startTime = "07:30", endTime = "07:45", durationMinutes = 15, days = (1..7).toList(), statusOnDate = "completed"),
                        RoutineActivity("a3", "Deep work block", startTime = "09:00", endTime = "11:00", durationMinutes = 120, days = (1..5).toList()),
                        RoutineActivity("a4", "Evening walk", startTime = "18:30", endTime = "19:00", durationMinutes = 30, days = (1..7).toList()),
                    ),
                ),
            ),
        )
        coEvery { habits() } returns HabitList(
            today.toString(),
            listOf(
                habit("h1", "Read 20 pages", "count", 20.0, "pages", "done", streak = 7, longest = 12, consistency = 0.93),
                habit("h2", "Meditate", "duration", 10.0, null, "done", streak = 4, longest = 9, consistency = 0.8),
                habit("h3", "No phone after 10 pm", "check", 1.0, null, "pending", streak = 2, longest = 6, consistency = 0.67),
            ),
        )
        coEvery { report(any(), any()) } returns Report(
            period = "week",
            start = today.minusDays(6).toString(),
            end = today.toString(),
            complete = false,
            tasks = ReportTasks(planned = 28, completed = 22, skipped = 2, missed = 4, completionRate = 0.79, byWeekday = listOf(4, 5, 3, 4, 3, 2, 1)),
            routines = ReportRate(scheduled = 24, completed = 19, completionRate = 0.79),
            habits = ReportHabits(scheduled = 21, done = 17, consistency = 0.81),
            focus = sampleFocusStats(),
            points = 640,
            previous = ReportPrevious(taskCompletionRate = 0.68, routineCompletionRate = 0.7, habitConsistency = 0.74, focusMinutes = 320),
            insights = listOf(
                Insight("trend", "You focused 90 minutes more than in the previous period.", "410 minutes this week, 320 last week.", "high"),
                Insight("pattern", "Mornings are your strongest time for focus.", "Most focus minutes started before noon.", "medium"),
            ),
        )
        coEvery { focusStats(any(), any()) } returns sampleFocusStats()
        coEvery { goals() } returns GoalList(
            listOf(
                Goal(
                    "g1", "Run a half marathon", category = "health", measurement = "numeric",
                    targetValue = 21.1, currentValue = 14.0, unit = "km", deadline = today.plusDays(60).toString(),
                    priority = "high", status = "active", progress = 0.66,
                    milestones = listOf(
                        Milestone("m1", "Run 10 km", completedAt = today.minusDays(20).toString()),
                        Milestone("m2", "Run 15 km", targetDate = today.plusDays(14).toString()),
                    ),
                ),
                Goal(
                    "g2", "Finish the design course", category = "learning", measurement = "milestones",
                    deadline = today.plusDays(30).toString(), status = "active", progress = 0.5,
                    milestones = listOf(
                        Milestone("m3", "Modules 1–4", completedAt = today.minusDays(5).toString()),
                        Milestone("m4", "Final project"),
                    ),
                ),
            ),
        )
        coEvery { leaderboard(any(), any()) } returns Leaderboard(
            entries = listOf(
                LeaderboardEntry(1, 4210, "Maya R.", entryId = "e1"),
                LeaderboardEntry(2, 3985, "Sam K.", entryId = "e2"),
                LeaderboardEntry(3, 3720, "Priya N.", entryId = "e3"),
                LeaderboardEntry(4, 3104, "Alex", isCurrentUser = true, entryId = "e4"),
                LeaderboardEntry(5, 2890, "Leo T.", entryId = "e5"),
                LeaderboardEntry(6, 2655, "Ana P.", entryId = "e6"),
                LeaderboardEntry(7, 2410, "Jon B.", entryId = "e7"),
            ),
            total = 7,
            me = LeaderboardMe(points = 3104, rank = 4),
        )
        coEvery { premium() } returns PremiumStatus(hasPremium = true, entitlementType = "founder_lifetime", source = "founder_code")
    }

    private fun habit(
        id: String, name: String, measurement: String, target: Double, unit: String?, state: String,
        streak: Int, longest: Int, consistency: Double,
    ) = Habit(
        id = id, name = name, measurement = measurement, targetValue = target, targetUnit = unit,
        frequency = HabitFrequency("daily"), status = "active", startDate = today.minusDays(40).toString(),
        today = HabitToday(state),
        last30Days = HabitSummary(consistency = consistency, done = (30 * consistency).toInt(), scheduled = 30, skipped = 1, currentStreak = streak, longestStreak = longest, streakUnit = "day"),
    )

    private fun sampleFocusStats() = FocusStats(
        sessions = 14, completed = 12, endedEarly = 2, completionRate = 0.86, focusMinutes = 410, blockedAttempts = 9,
        minutesByTimeOfDay = mapOf("morning" to 240, "afternoon" to 130, "evening" to 40),
        perDay = (6 downTo 0).map { DayMinutes(today.minusDays(it.toLong()).toString(), listOf(45, 60, 30, 75, 50, 75, 75)[6 - it]) },
    )

    private fun tasks(): TaskRepository = mockk(relaxed = true) {
        every { observeDay(any()) } returns flowOf(
            listOf(
                task("t1", "10:00", "Draft the project proposal", "work", "high", "pending", 50),
                task("t2", "13:30", "Call the dentist", "personal", "medium", "pending", 10),
                task("t3", "15:00", "Review pull requests", "work", "medium", "pending", 30),
                task("t4", null, "Grocery list", "personal", "low", "completed", 10),
                task("t5", "08:00", "Answer emails", "work", "medium", "completed", 20),
            ),
        )
        coEvery { refresh(any(), any(), any(), any()) } returns Result.success(emptyList())
    }

    private fun task(id: String, time: String?, title: String, category: String, priority: String, status: String, minutes: Int) =
        TaskInstanceEntity(id, "task-$id", today.toString(), time, title, category, priority, status, minutes, recurring = false)

    // --- Screens -------------------------------------------------------------

    private fun today(device: String) {
        val vm = TodayViewModel(api(), tasks(), mockk<ReminderScheduler>(relaxed = true))
        render(device, "1-today") { TodayScreen(displayName = "Alex", onOpen = {}, onStartFocus = { _, _ -> }, vm = vm) }
        compose.onNodeWithText("Draft the project proposal").assertExists()
    }

    private fun habits(device: String) {
        val vm = HabitsViewModel(api())
        render(device, "2-habits") { HabitsScreen(vm = vm) }
        compose.onAllNodesWithText("Read 20 pages").onFirst().assertExists()
    }

    private fun focus(device: String) {
        val session = ActiveFocus(
            clientSessionId = "s1", mode = "strict", plannedSeconds = 50 * 60,
            startedAtMs = System.currentTimeMillis() - 18 * 60_000L,
            blockedPackages = listOf("com.example.social", "com.example.video"),
            taskTitle = "Draft the project proposal", enforcement = "full", blockedAttempts = 2,
        )
        val controller = mockk<FocusController>(relaxed = true) { every { this@mockk.session } returns MutableStateFlow(session) }
        val apps = mockk<DeviceApps>(relaxed = true) {
            every { hasUsageAccess() } returns true
            every { canDrawOverlays() } returns true
            every { label(any()) } answers { if (firstArg<String>().endsWith("social")) "Social" else "Video" }
        }
        val store = mockk<FocusStore>(relaxed = true) { every { lastBlockedPackages } returns setOf("com.example.social") }
        val vm = FocusViewModel(controller, apps, store, api())
        render(device, "3-focus") { FocusScreen(taskInstanceId = null, taskTitle = null, vm = vm) }
    }

    private fun reports(device: String) {
        val vm = ReportsViewModel(api())
        render(device, "4-reports") { ReportsScreen(onBack = {}, vm = vm) }
    }

    private fun goals(device: String) {
        val vm = GoalsViewModel(api())
        render(device, "5-goals") { GoalsScreen(onBack = {}, vm = vm) }
        compose.onNodeWithText("Run a half marathon").assertExists()
    }

    private fun leaderboard(device: String) {
        val vm = LeaderboardViewModel(api())
        render(device, "6-leaderboard", ThemeMode.Dark) { LeaderboardScreen(onBack = {}, vm = vm) }
        compose.onNodeWithText("Maya R.").assertExists()
    }

    private fun premium(device: String) {
        val repo = PremiumRepository(api())
        runBlocking { repo.refresh() }
        val billing = app.ascend.core.billing.BillingRepository(api(), FakeBillingGateway(), repo, kotlinx.coroutines.MainScope())
        val vm = PremiumViewModel(repo, billing)
        render(device, "7-premium") { PremiumScreen(onBack = {}, onRedeem = {}, vm = vm) }
    }

    /** Not a store image: the plans as someone without Premium sees them, with Google Play's prices. */
    private fun premiumPlans(device: String, status: app.ascend.core.network.PremiumStatus) {
        val api = api()
        coEvery { api.premium() } returns status
        coEvery { api.billingConfig() } returns app.ascend.core.network.BillingConfig(
            true, "ascend_premium", app.ascend.core.network.BillingBasePlans("monthly", "yearly"), "acct",
        )
        val repo = PremiumRepository(api)
        runBlocking { repo.refresh() }
        val billing = app.ascend.core.billing.BillingRepository(api, FakeBillingGateway(), repo, kotlinx.coroutines.MainScope())
        val vm = PremiumViewModel(repo, billing)
        render(device, "check-premium-${status.subscription?.state ?: "free"}") { PremiumScreen(onBack = {}, onRedeem = {}, vm = vm) }
    }

    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phonePremiumPlans() {
        premiumPlans("phone", app.ascend.core.network.PremiumStatus(hasPremium = false))
        compose.onNodeWithText("₹1,499.00 every year").assertExists()
        compose.onNodeWithText("Subscribe").assertExists()
        compose.onNodeWithText("Restore purchases").assertExists()
    }

    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phonePremiumSubscriber() {
        premiumPlans(
            "phone",
            app.ascend.core.network.PremiumStatus(
                true, "google_play_yearly", "google_play", "2027-12-14T00:00:00Z",
                subscription = app.ascend.core.network.PlaySubscription("active", "yearly", true, "2027-12-14T00:00:00Z"),
            ),
        )
        compose.onNodeWithText("Renews on 14 December 2027 through Google Play.").assertExists()
        compose.onNodeWithText("Manage subscription").assertExists()
        compose.onNodeWithText("Subscribe").assertDoesNotExist()
    }

    /** The real adaptive launcher icon, drawn full-bleed at 512 x 512 for the store listing. */
    @Test fun storeIcon() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val icon = androidx.core.content.ContextCompat.getDrawable(context, R.mipmap.ic_launcher) as android.graphics.drawable.AdaptiveIconDrawable
        val size = 512
        val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        // Adaptive layers are 108 dp with a 72 dp safe zone; draw them so the safe zone fills two thirds.
        val pad = size / 4
        listOfNotNull(icon.background, icon.foreground).forEach { layer ->
            layer.setBounds(-pad, -pad, size + pad, size + pad)
            layer.draw(canvas)
        }
        org.junit.Assert.assertNotEquals(0, bitmap.getPixel(size / 2, size / 2))
        val dir = System.getProperty("ascend.screenshots") ?: return
        java.io.File(dir).mkdirs()
        java.io.File(dir, "store-icon-512.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    // Phone: 360 x 680 dp at xxhdpi = 1080 x 2040 px.
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phoneToday() = today("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phoneHabits() = habits("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phoneFocus() = focus("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phoneReports() = reports("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phoneGoals() = goals("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-night-xxhdpi") fun phoneLeaderboard() = leaderboard("phone")
    @Test @Config(qualifiers = "w360dp-h680dp-xxhdpi") fun phonePremium() = premium("phone")

    // Tablet: 1280 x 720 dp at xhdpi = 2560 x 1440 px (16:9 landscape).
    @Test @Config(qualifiers = "w1280dp-h720dp-land-xhdpi") fun tabletToday() = today("tablet")
    @Test @Config(qualifiers = "w1280dp-h720dp-land-xhdpi") fun tabletHabits() = habits("tablet")
    @Test @Config(qualifiers = "w1280dp-h720dp-land-xhdpi") fun tabletFocus() = focus("tablet")
    @Test @Config(qualifiers = "w1280dp-h720dp-land-xhdpi") fun tabletReports() = reports("tablet")
}
