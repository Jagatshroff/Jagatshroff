package app.ascend

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.ascend.core.auth.AuthRepository
import app.ascend.core.auth.AuthState
import app.ascend.core.auth.AuthStep
import app.ascend.core.auth.SocialProvider
import app.ascend.core.auth.socialFillable
import app.ascend.designsystem.AscendTheme
import app.ascend.designsystem.ThemeMode
import app.ascend.feature.auth.AuthMode
import app.ascend.feature.auth.AuthScreen
import app.ascend.feature.auth.AuthStage
import app.ascend.feature.auth.AuthUi
import app.ascend.feature.auth.AuthViewModel
import app.ascend.feature.auth.applyStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Stands in for Clerk: records what the screen asked for and answers with a set step. */
private class FakeAuth(
    private val providers: Set<SocialProvider>,
    var socialAnswer: AuthStep = AuthStep.Done,
    var finishAnswer: AuthStep = AuthStep.Done,
) : AuthRepository {
    val socialCalls = mutableListOf<SocialProvider>()
    var finishedWith: String? = null
    override val state: Flow<AuthState> = flowOf(AuthState.SignedOut)
    override fun socialProviders() = providers
    override suspend fun signInWith(provider: SocialProvider): AuthStep = socialAnswer.also { socialCalls += provider }
    override suspend fun finishSocialSignUp(firstName: String): AuthStep = finishAnswer.also { finishedWith = firstName }
    override suspend fun signInWithPassword(email: String, password: String) = AuthStep.Done
    override suspend fun startEmailCodeSignIn(email: String) = AuthStep.Done
    override suspend fun verifySignInCode(code: String) = AuthStep.Done
    override suspend fun resendSignInCode(email: String) = AuthStep.CodeSent(email)
    override suspend fun signUp(email: String, password: String, firstName: String) = AuthStep.Done
    override suspend fun verifySignUpCode(code: String) = AuthStep.Done
    override suspend fun resendSignUpCode() = AuthStep.Done
    override suspend fun startPasswordReset(email: String) = AuthStep.Done
    override suspend fun completePasswordReset(code: String, newPassword: String) = AuthStep.Done
    override suspend fun signOut() = Unit
    override suspend fun sessionToken(forceRefresh: Boolean): String? = null
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class SocialSignInTest {
    @get:Rule val compose = createComposeRule()

    // --- Pure step logic ------------------------------------------------------

    @Test fun cancellingTheProviderPageIsQuiet() {
        val ui = AuthUi(busy = true, mode = AuthMode.SignIn).applyStep(AuthStep.Cancelled)
        assertFalse(ui.busy)
        assertNull(ui.error)
        assertEquals(AuthStage.Form, ui.stage)
    }

    @Test fun aNewAccountWithoutANameAsksForOne() {
        val ui = AuthUi(busy = true).applyStep(AuthStep.NeedsFirstName)
        assertEquals(AuthStage.SocialFirstName, ui.stage)
        assertFalse(ui.busy)
    }

    @Test fun onlyConsentAndFirstNameCanBeFilledIn() {
        assertTrue(socialFillable(setOf("legal_accepted")))
        assertTrue(socialFillable(setOf("first_name", "legal_accepted")))
        assertFalse(socialFillable(setOf("phone_number")))
        assertFalse(socialFillable(setOf("first_name", "username")))
    }

    // --- The screen ------------------------------------------------------------

    private fun show(auth: FakeAuth, mode: ThemeMode = ThemeMode.Light, signUp: Boolean = false): AuthViewModel {
        val vm = AuthViewModel(auth)
        compose.setContent {
            AscendTheme(mode) {
                Surface(color = MaterialTheme.colorScheme.background) { AuthScreen(startWithSignUp = signUp, onBack = {}, vm = vm) }
            }
        }
        return vm
    }

    private fun snapshot(name: String) {
        val dir = System.getProperty("ascend.screenshots") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        java.io.File(dir).mkdirs()
        java.io.File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun showsBothButtonsWhenClerkHasThemOn() {
        val auth = FakeAuth(setOf(SocialProvider.Google, SocialProvider.Apple))
        show(auth)
        compose.onNodeWithText("Continue with Google").assertIsDisplayed()
        compose.onNodeWithText("Continue with Apple").assertIsDisplayed()
        snapshot("auth-social-light")
        compose.onNodeWithText("Continue with Apple").performClick()
        compose.waitForIdle()
        assertEquals(listOf(SocialProvider.Apple), auth.socialCalls)
    }

    @Test fun darkModeUsesTheInvertedButtons() {
        show(FakeAuth(setOf(SocialProvider.Google, SocialProvider.Apple)), ThemeMode.Dark, signUp = true)
        compose.onNodeWithText("Continue with Google").assertIsDisplayed()
        snapshot("auth-social-dark")
    }

    @Test fun hidesButtonsClerkHasOff() {
        show(FakeAuth(setOf(SocialProvider.Google)))
        compose.onNodeWithText("Continue with Google").assertIsDisplayed()
        compose.onNodeWithText("Continue with Apple").assertDoesNotExist()
    }

    @Test fun noProvidersMeansNoSocialSection() {
        show(FakeAuth(emptySet()))
        compose.onNodeWithText("Continue with Google").assertDoesNotExist()
        compose.onNodeWithText("or").assertDoesNotExist()
    }

    @Test fun cancelledGoogleLeavesTheFormAsItWas() {
        val auth = FakeAuth(setOf(SocialProvider.Google), socialAnswer = AuthStep.Cancelled)
        val vm = show(auth)
        compose.onNodeWithText("Continue with Google").performClick()
        compose.waitForIdle()
        assertEquals(listOf(SocialProvider.Google), auth.socialCalls)
        assertNull(vm.ui.value.error)
        assertFalse(vm.ui.value.busy)
        compose.onNodeWithText("Welcome back").assertIsDisplayed()
    }

    @Test fun newAppleAccountIsAskedForAFirstName() {
        val auth = FakeAuth(setOf(SocialProvider.Apple), socialAnswer = AuthStep.NeedsFirstName)
        val vm = show(auth)
        compose.onNodeWithText("Continue with Apple").performClick()
        compose.onNodeWithText("One last thing").assertIsDisplayed()
        // An empty name is caught before anything is sent.
        compose.onNodeWithText("Finish").performClick()
        assertEquals("Enter your first name.", vm.ui.value.error)
        compose.onNodeWithText("First name").performTextInput("Sam")
        compose.onNodeWithText("Finish").performClick()
        compose.waitForIdle()
        assertEquals("Sam", auth.finishedWith)
    }

    @Test fun providerErrorsAreShown() {
        val auth = FakeAuth(setOf(SocialProvider.Google), socialAnswer = AuthStep.Error("That Google account is blocked."))
        show(auth)
        compose.onNodeWithText("Continue with Google").performClick()
        compose.onNodeWithText("That Google account is blocked.").assertIsDisplayed()
    }
}
