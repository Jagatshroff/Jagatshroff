package app.groundwork

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.groundwork.designsystem.GroundworkTheme
import app.groundwork.designsystem.ThemeMode
import app.groundwork.feature.welcome.WelcomeScreen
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
            GroundworkTheme(mode) {
                // Same frame as GroundworkRoot: a Surface supplies the background and content colour.
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    WelcomeScreen(onGetStarted = { started = true }, onSignIn = { signIn = true })
                }
            }
        }
        return { started } to { signIn }
    }

    /** Writes a PNG to build/screenshots when run with -Pgroundwork.screenshots (for reviewing visuals by eye). */
    private fun snapshot(name: String) {
        val dir = System.getProperty("groundwork.screenshots") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(dir).mkdirs()
        java.io.File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp")
    fun welcomeOnPhone() {
        val (started, _) = welcome(ThemeMode.Light)
        compose.onNodeWithText("Build the days you keep meaning to have.").assertIsDisplayed()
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
}
