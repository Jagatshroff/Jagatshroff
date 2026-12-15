package app.ascend

import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.Properties
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The whole app, unmocked: real Clerk sign-in against the development instance,
 * real API calls to a running backend, real screens. Opt-in only; see
 * docs/TESTING.md ("Live end-to-end run"). Without -Pascend.e2e it is skipped.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class LiveAppE2ETest {
    private val settings: Properties? = System.getProperty("ascend.e2e")?.let { path ->
        Properties().apply { File(path).inputStream().use(::load) }
    }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun all(text: String, substring: Boolean = false): SemanticsNodeInteractionCollection =
        compose.onAllNodesWithText(text, substring = substring, useUnmergedTree = true)

    private fun bringIntoView(text: String, substring: Boolean) {
        val scrollers = androidx.compose.ui.test.hasScrollToNodeAction()
        repeat(compose.onAllNodes(scrollers).fetchSemanticsNodes().size) { i ->
            runCatching { compose.onAllNodes(scrollers)[i].performScrollToNode(androidx.compose.ui.test.hasText(text, substring = substring)) }
        }
    }

    private fun waitFor(text: String, timeoutMs: Long = 30_000, substring: Boolean = false) {
        try {
            compose.waitUntil(timeoutMs) {
                all(text, substring).fetchSemanticsNodes().isNotEmpty() || run { bringIntoView(text, substring); false }
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("\"$text\" never showed. Screen: " + dump(), timeout)
        }
    }

    @org.junit.Before fun logs() {
        org.robolectric.shadows.ShadowLog.stream = System.out
    }

    private fun tap(text: String) {
        waitFor(text)
        val node = compose.onAllNodesWithText(text)[0]
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    private fun type(label: String, value: String) {
        waitFor(label)
        val node = compose.onAllNodesWithText(label)[0]
        runCatching { node.performScrollTo() }
        node.performTextClearance()
        node.performTextInput(value)
        compose.waitForIdle()
    }

    /**
     * A test build on a phone: its built-in server address (the emulator's 10.0.2.2) can't be
     * reached. Signing in must end on a screen that says so, and entering the computer's
     * address there must carry on into onboarding without reinstalling.
     */
    @Test
    fun phoneThatCannotReachTheBuiltInServer() {
        val s = settings
        val server = System.getProperty("ascend.e2e.server")
        assumeTrue("Phone replay not requested", s != null && server != null)
        s!!
        waitFor("Get started")
        tap("I already have an account")
        type("Email", s.getProperty("email"))
        type("Password", s.getProperty("password"))
        tap("Sign in")
        waitFor("This is a new device", substring = true)
        type("6-digit code", "424242")
        tap("Continue")
        waitFor("Can't reach the Ascend server", timeoutMs = 60_000)
        checkpoint("server unreachable")
        if (!dump().contains("only exists inside the Android emulator")) throw AssertionError("No explanation of the address: " + dump())
        // A wrong address is refused on the spot.
        type("Server address", "not a url ://")
        tap("Use this address")
        waitFor("Enter an address like", substring = true)
        type("Server address", server!!)
        tap("Use this address")
        waitFor("About you", timeoutMs = 45_000)
        checkpoint("onboarding after address")
        onboarding()
        waitFor("Approve plan", timeoutMs = 90_000)
        tap("Approve plan")
        waitFor("Profile", timeoutMs = 30_000)
        checkpoint("home via entered address")
    }

    @Test
    fun signInAndUseEveryFeature() {
        val s = settings
        assumeTrue("Live E2E run not requested", s != null && System.getProperty("ascend.e2e.server") == null)
        s!!
        // 1. Opening the app: Clerk initialises and the welcome screen shows.
        waitFor("Get started")
        checkpoint("welcome")
        tap("I already have an account")
        waitFor("Welcome back")
        checkpoint("sign in")
        type("Email", s.getProperty("email"))
        type("Password", s.getProperty("password"))
        tap("Sign in")
        // 2. A fresh install is a new device to Clerk (Client Trust): it emails a code first.
        //    Test addresses (+clerk_test) on a development instance accept 424242.
        waitFor("This is a new device", substring = true)
        checkpoint("new device code")
        type("6-digit code", "424242")
        tap("Continue")
        // 3. Signed in: the app loads the account from the API and starts onboarding.
        compose.waitUntil(45_000) { all("Check your email").fetchSemanticsNodes().isEmpty() }
        settle()
        onboarding()
        // 4. The first plan: drafted by the server, then approved.
        waitFor("Approve plan", timeoutMs = 90_000)
        checkpoint("plan")
        tap("Approve plan")
        // 5. The main app: every top-level destination and every screen under More opens cleanly.
        waitFor("Profile", timeoutMs = 30_000)
        for (tab in listOf("Home", "Planner", "Habits", "Focus")) visitTab(tab)
        visitTab("Home")
        val planTaskToday = dump().contains("Exercise for 30 minutes")
        visitTab("Planner")
        if (dump().contains("Exercise for 30 minutes") != planTaskToday) {
            throw AssertionError("Home and Planner disagree about today's tasks. Today: " + dump())
        }
        for (entry in moreEntries) {
            openMore(entry)
            back()
        }
        // 6. Using each feature, as a person would.
        tasks()
        habits()
        routinesAndGoals()
        focus()
        challengesAndCycle()
        premium(s.getProperty("founder"))
        leaderboardAndReports()
        visitTab("Home")
        // Home reloads when you come back to it: the task done and the points earned elsewhere show.
        waitForScreen("Points | 10", "Home didn't pick up the points")
        settingsAndSignOut()
        // 7. Signing back in on the same phone.
        tap("I already have an account")
        type("Email", s.getProperty("email"))
        type("Password", s.getProperty("password"))
        tap("Sign in")
        try {
            compose.waitUntil(45_000) {
                all("Profile").fetchSemanticsNodes().isNotEmpty() || all("This is a new device", true).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Signing back in didn't finish: " + dump(), timeout)
        }
        if (all("This is a new device", true).fetchSemanticsNodes().isNotEmpty()) {
            type("6-digit code", "424242")
            tap("Continue")
        }
        waitFor("Profile", timeoutMs = 45_000)
        visitTab("Home")
        // The account, plan and points are all still there after signing back in.
        waitForScreen("Points | 10", "Data missing after signing back in")
        openMore("Ascend Premium")
        if (!dump().contains("Lifetime Premium")) throw AssertionError("Premium missing after signing back in: " + dump())
    }

    private val moreEntries = listOf(
        "Routines", "Goals", "Reports", "Challenges", "Leaderboard", "Screen time",
        "Attention training", "Break the Cycle", "Plan", "Ascend Premium", "Redeem code", "Settings",
    )

    private fun openMore(entry: String) {
        visitTab("Profile")
        tapClickable(entry)
        settle()
        checkpoint(entry)
        assertNoError(entry)
    }

    private fun back() {
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Back") and androidx.compose.ui.test.hasClickAction())[0].performClick()
        settle()
    }

    private fun tapDescription(description: String, substring: Boolean = false) {
        val matcher = androidx.compose.ui.test.hasContentDescription(description, substring = substring)
        compose.waitUntil(15_000) { compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodes(matcher, useUnmergedTree = true)[0]
        runCatching { node.performScrollTo() }
        node.performClick()
        settle()
    }

    private fun expectMessage(text: String, substring: Boolean = true) {
        waitFor(text, timeoutMs = 15_000, substring = substring)
    }

    private fun tasks() {
        visitTab("Planner")
        tapClickable("New task")
        type("Title", "Call the dentist")
        tapClickable("Add task")
        waitFor("Call the dentist", timeoutMs = 15_000)
        expectMessage("Task added.")
        checkpoint("task added")
        tapDescription("Mark Call the dentist as done")
        expectMessage("+10 points")
        checkpoint("task completed")
        assertNoError("Tasks after completing")
        if (dump().contains("waiting to sync")) throw AssertionError("Completing didn't reach the server: " + dump())
        // A pending task moved to tomorrow through its menu. The test adds its own, because the
        // plan only puts sessions on some weekdays, so today may have no plan task.
        tapClickable("New task")
        type("Title", "Book a haircut")
        tapClickable("Add task")
        waitFor("Book a haircut", timeoutMs = 15_000)
        expectMessage("Task added.")
        compose.waitUntil(15_000) { !dump().contains("waiting to sync") }
        tapDescription("More for Book a haircut")
        tapClickable("Move to tomorrow")
        expectMessage("Moved to")
        settle()
        if (dump().contains("Book a haircut")) throw AssertionError("Task still shows today after moving: " + dump())
        checkpoint("task moved")
        assertNoError("Tasks after moving")
    }

    private fun habits() {
        visitTab("Habits")
        tapClickable("Add a habit")
        type("Name", "Drink water")
        tapClickable("Add habit")
        waitFor("Drink water", timeoutMs = 15_000)
        tapClickable("Done")
        settle()
        checkpoint("habit done")
        assertNoError("Habits")
    }

    private fun routinesAndGoals() {
        openMore("Routines")
        // The plan's routine runs on some weekdays only. When today has none, log the latest
        // earlier day of this week that does; days up to 30 back can still be logged.
        val today = app.ascend.core.util.Dates.today()
        var day = today
        while (all("Done").fetchSemanticsNodes().isEmpty() && day.dayOfWeek != java.time.DayOfWeek.MONDAY) {
            day = day.minusDays(1)
            tapDescription(app.ascend.core.util.Dates.friendly(day, today))
        }
        tapClickable("Done")
        settle()
        checkpoint("routine logged")
        assertNoError("Routines after logging")
        back()
        openMore("Goals")
        compose.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick()
        waitFor("1 of 2 milestones", timeoutMs = 15_000)
        checkpoint("milestone ticked")
        assertNoError("Goals after ticking")
        back()
    }

    private fun focus() {
        visitTab("Focus")
        tapClickable("5m")
        tapClickable("Start 5 min")
        settle()
        checkpoint("focus running")
        tapClickable("End session")
        settle()
        checkpoint("focus ended")
        if (all("Stop the session").fetchSemanticsNodes().isNotEmpty()) tapClickable("Stop the session")
        if (all("Done").fetchSemanticsNodes().isNotEmpty()) tapClickable("Done")
        settle()
        assertNoError("Focus")
    }

    private fun challengesAndCycle() {
        openMore("Challenges")
        tapClickable("Join")
        settle()
        checkpoint("challenge joined")
        assertNoError("Challenges after joining")
        back()
        openMore("Break the Cycle")
        tapClickable("Get started")
        type("In your own words", "Late-night scrolling")
        tapClickable("Save")
        waitFor("Late-night scrolling", timeoutMs = 15_000)
        tapClickable("I'm having an urge")
        settle()
        tapClickable("It passed. I didn't act on it")
        settle()
        checkpoint("urge logged")
        assertNoError("Break the Cycle")
        back()
    }

    private fun premium(code: String) {
        openMore("Ascend Premium")
        // This API has no Google Play credentials, so the real config endpoint says billing is off:
        // the app says so instead of showing plans. Settings checks Restore the same way.
        waitForScreen("Subscriptions aren't available right now", "Billing state missing")
        tapClickable("Redeem code")
        type("Code", code)
        tapClickable("Redeem")
        settle()
        checkpoint("redeemed")
        assertNoError("Redeem")
        if (all("Done").fetchSemanticsNodes().isNotEmpty()) tapClickable("Done")
        settle()
        checkpoint("premium after")
        if (dump().contains(code)) throw AssertionError("The founder code is still on screen after redeeming")
        if (!dump().contains("Lifetime", ignoreCase = true)) throw AssertionError("Premium didn't turn on: " + dump())
        while (compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Back") and androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes().isNotEmpty()) back()
    }

    private fun leaderboardAndReports() {
        openMore("Leaderboard")
        if (!dump().contains("10")) throw AssertionError("The completed task's points don't show: " + dump())
        back()
        openMore("Reports")
        back()
    }

    private fun settingsAndSignOut() {
        openMore("Settings")
        tapClickable("Restore purchases")
        waitForScreen("Subscriptions aren't available right now", "Restore didn't report that billing is off")
        tapClickable("Dark")
        settle()
        tapClickable("Export my data")
        settle()
        checkpoint("exported")
        assertNoError("Export")
        back()
        visitTab("Profile")
        checkpoint("profile")
        tapClickable("Sign out")
        compose.onAllNodes(androidx.compose.ui.test.hasText("Sign out") and androidx.compose.ui.test.hasClickAction()).let { buttons ->
            buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
        }
        waitFor("Get started", timeoutMs = 30_000)
        checkpoint("signed out")
    }

    private val errorTexts = listOf("Something went wrong", "Our server had a problem", "You're offline", "Your session ended", "couldn't", "can't load")

    private fun assertNoError(where: String) {
        val screen = dump()
        errorTexts.firstOrNull { screen.contains(it, ignoreCase = true) }?.let { throw AssertionError("$where shows an error (\"$it\"): $screen") }
    }

    /** Lets the app work for a moment. Keeps the main looper running, as a device would. */
    private fun waitForScreen(fragment: String, problem: String, timeoutMs: Long = 20_000) {
        try {
            compose.waitUntil(timeoutMs) { dump().contains(fragment) }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("$problem: " + dump(), timeout)
        }
    }

    private fun settle(ms: Long = 2_000) {
        val until = System.currentTimeMillis() + ms
        compose.waitUntil(ms + 5_000) { System.currentTimeMillis() >= until }
        compose.waitForIdle()
    }

    private fun tapClickable(text: String) {
        val matcher = (androidx.compose.ui.test.hasText(text) or androidx.compose.ui.test.hasContentDescription(text)) and
            androidx.compose.ui.test.hasClickAction()
        try {
            compose.waitUntil(15_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() || run { bringIntoView(text, false); false } }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("No button \"$text\". Screen: " + dump(), timeout)
        }
        val node = compose.onAllNodes(matcher)[0]
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    private fun visitTab(tab: String) {
        tapClickable(tab)
        settle()
        if (tab != "Profile") {
            checkpoint(tab)
            assertNoError(tab)
        }
    }

    private var shots = 0

    /** Prints what's on screen, and with -Pascend.screenshots also saves it as a PNG. */
    private fun checkpoint(name: String) {
        compose.waitForIdle()
        println("E2E[$name]: " + dump())
        val dir = System.getProperty("ascend.screenshots") ?: return
        runCatching {
            val bitmap = compose.onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().asAndroidBitmap()
            java.io.File(dir).mkdirs()
            val file = "e2e-%02d-%s.png".format(++shots, name.lowercase().replace(Regex("[^a-z0-9]+"), "-"))
            java.io.File(dir, file).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Every onboarding section, the way a person fills it in. */
    private fun onboarding() {
        waitFor("About you"); checkpoint("about you")
        type("What should we call you?", "Tess")
        tap("18-24")
        tap("Continue")
        waitFor("Sleep"); checkpoint("sleep")
        tap("Continue")
        waitFor("Fixed commitments"); checkpoint("fixed commitments")
        tap("Continue")
        waitFor("Goals"); checkpoint("goals question")
        tap("Fitness")
        tap("Continue")
        waitFor("Free time"); checkpoint("free time")
        tap("Continue")
        waitFor("Activities"); checkpoint("activities")
        tap("Exercise")
        tap("Continue")
        waitFor("Routine style"); checkpoint("routine style")
        tap("Continue")
        waitFor("What gets in the way"); checkpoint("what gets in the way")
        tap("Keeping focus")
        tap("Continue")
        waitFor("Reminders"); checkpoint("reminders")
        tap("Continue")
        waitFor("Check your answers"); checkpoint("review")
        tap("Generate my plan")
        compose.waitUntil(90_000) { all("Generate my plan").fetchSemanticsNodes().isEmpty() }
    }

    private fun dump(): String = compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes()
        .joinToString("\n") { root -> texts(root).joinToString(" | ") }

    private fun texts(node: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        (node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.map { t -> t.text } ?: emptyList()) +
            node.children.flatMap(::texts)
}
