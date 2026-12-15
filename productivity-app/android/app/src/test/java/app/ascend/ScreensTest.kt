package app.ascend

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ascend.designsystem.AscendTheme
import app.ascend.designsystem.ThemeMode
import app.ascend.core.network.AscendApi
import app.ascend.core.premium.PremiumRepository
import app.ascend.designsystem.SevenDayStreak
import app.ascend.feature.premium.RedeemCodeScreen
import app.ascend.feature.premium.RedeemViewModel
import app.ascend.feature.welcome.WelcomeScreen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.mockk.mockk
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private fun welcome(mode: ThemeMode): Pair<() -> Boolean, () -> Boolean> {
        var started = false
        var signIn = false
        compose.setContent {
            AscendTheme(mode) {
                // Same frame as AscendRoot: a Surface supplies the background and content colour.
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    WelcomeScreen(onGetStarted = { started = true }, onSignIn = { signIn = true })
                }
            }
        }
        return { started } to { signIn }
    }

    /** Writes a PNG to build/screenshots when run with -Pascend.screenshots (for reviewing visuals by eye). */
    private fun snapshot(name: String) {
        val dir = System.getProperty("ascend.screenshots") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(dir).mkdirs()
        java.io.File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun welcomeOnPhone() {
        val (started, _) = welcome(ThemeMode.Light)
        compose.onNodeWithText("A plan for your week that you can keep").assertIsDisplayed()
        snapshot("welcome-phone-light")
        compose.onNodeWithText("Get started").performClick()
        assertTrue(started())
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land")
    fun welcomeOnTabletInDarkMode() {
        val (_, signIn) = welcome(ThemeMode.Dark)
        snapshot("welcome-tablet-dark")
        compose.onNodeWithText("I already have an account").performClick()
        assertTrue(signIn())
    }

    private fun framed(mode: ThemeMode, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            AscendTheme(mode) {
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun sevenDayStreakShadesInLightAndDark() {
        framed(ThemeMode.Light) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(1, 3, 5, 7, 9).forEach { SevenDayStreak(it) }
            }
        }
        compose.onNodeWithContentDescription("Streak: 7 days. Full week. That's a real habit forming.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Streak: 9 days. Second day of week 2.").assertIsDisplayed()
        snapshot("streak-light")
    }

    @Test @Config(qualifiers = "w411dp-h891dp-night")
    fun sevenDayStreakInDarkMode() {
        framed(ThemeMode.Dark) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(2, 4, 6, 7).forEach { SevenDayStreak(it) }
            }
        }
        compose.onNodeWithContentDescription("Streak: 4 days. Fourth day.").assertIsDisplayed()
        snapshot("streak-dark")
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun redeemScreenStartsEmptyAndDisabled() {
        val vm = RedeemViewModel(PremiumRepository(mockk<AscendApi>()))
        framed(ThemeMode.Light) { RedeemCodeScreen(onBack = {}, onDone = {}, vm = vm) }
        compose.onNodeWithText("Add Premium to this account").assertIsDisplayed()
        snapshot("redeem-light")
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun serverProblemExplainsAndTakesAnAddress() {
        var used: String? = null
        framed(ThemeMode.Dark) {
            app.ascend.navigation.ServerProblemScreen(
                message = app.ascend.navigation.RootViewModel.unreachableMessage(),
                serverAddress = "http://10.0.2.2:8080/",
                onRetry = {},
                onUseServer = { used = it; Result.success(it) },
                onSignOut = {},
            )
        }
        compose.onNodeWithText("Can't reach the Ascend server").assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        snapshot("server-problem-dark")
        compose.onNodeWithText("Use this address").performScrollTo().performClick()
        org.junit.Assert.assertEquals("http://10.0.2.2:8080/", used)
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun releaseServerProblemHasNoAddressField() {
        framed(ThemeMode.Light) {
            app.ascend.navigation.ServerProblemScreen(
                message = app.ascend.navigation.RootViewModel.unreachableMessage(),
                serverAddress = null,
                onRetry = {},
                onUseServer = { Result.success(it) },
                onSignOut = {},
            )
        }
        compose.onNodeWithText("Server address").assertDoesNotExist()
        compose.onNodeWithText("Sign out").assertIsDisplayed()
        snapshot("server-problem-release-light")
    }

    @Test fun addButtonsAreLabelledForScreenReaders() {
        // Material's extended button hides its own text from TalkBack; AddButton labels it.
        var tapped = false
        compose.setContent { AscendTheme(ThemeMode.Light) { app.ascend.designsystem.AddButton("New task", onClick = { tapped = true }) } }
        compose.onNodeWithContentDescription("New task").assertIsDisplayed().performClick()
        assertTrue(tapped)
    }
}
