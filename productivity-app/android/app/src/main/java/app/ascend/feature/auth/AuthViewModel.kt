package app.ascend.feature.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ascend.core.auth.AuthRepository
import app.ascend.core.auth.AuthStep
import app.ascend.core.auth.SocialProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthMode { SignIn, SignUp, EmailCode, Reset }

/** Which step of the current flow is on screen. */
enum class AuthStage { Form, VerifySignUp, VerifySignIn, ResetCode, SecondFactor, SocialFirstName }

data class AuthUi(
    val mode: AuthMode = AuthMode.SignUp,
    val stage: AuthStage = AuthStage.Form,
    val email: String = "",
    val password: String = "",
    val firstName: String = "",
    val code: String = "",
    val newPassword: String = "",
    val busy: Boolean = false,
    /** Which social button is waiting on Google or Apple, so only that one shows progress. */
    val socialBusy: SocialProvider? = null,
    /** Google and Apple, when switched on in Clerk. */
    val social: List<SocialProvider> = emptyList(),
    val error: String? = null,
    val info: String? = null,
)

/** Pure checks before anything is sent to Clerk. Clerk does the real validation. */
object AuthInput {
    private val email = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    fun emailError(value: String): String? = if (email.matches(value.trim())) null else "Enter a valid email address."
    fun passwordError(value: String): String? = if (value.length >= 8) null else "Use at least 8 characters."
    fun codeError(value: String): String? = if (value.trim().length == 6 && value.trim().all(Char::isDigit)) null else "Enter the 6-digit code."
}

@HiltViewModel
class AuthViewModel @Inject constructor(private val auth: AuthRepository) : ViewModel() {
    private val _ui = MutableStateFlow(AuthUi(social = SocialProvider.entries.filter { it in auth.socialProviders() }))
    val ui: StateFlow<AuthUi> = _ui.asStateFlow()

    fun setMode(mode: AuthMode) = _ui.update { it.copy(mode = mode, stage = AuthStage.Form, error = null, info = null, code = "") }
    fun edit(transform: AuthUi.() -> AuthUi) = _ui.update { it.transform().copy(error = null) }
    fun backToForm() = _ui.update { it.copy(stage = AuthStage.Form, code = "", error = null, info = null) }

    fun submit() {
        val s = _ui.value
        if (s.busy) return
        val problem = when (s.stage) {
            AuthStage.Form -> when (s.mode) {
                AuthMode.SignIn -> AuthInput.emailError(s.email) ?: if (s.password.isEmpty()) "Enter your password." else null
                AuthMode.SignUp -> (if (s.firstName.isBlank()) "Enter your first name." else null)
                    ?: AuthInput.emailError(s.email) ?: AuthInput.passwordError(s.password)
                AuthMode.EmailCode, AuthMode.Reset -> AuthInput.emailError(s.email)
            }
            AuthStage.VerifySignUp, AuthStage.VerifySignIn -> AuthInput.codeError(s.code)
            AuthStage.ResetCode -> AuthInput.codeError(s.code) ?: AuthInput.passwordError(s.newPassword)
            AuthStage.SecondFactor -> null
            AuthStage.SocialFirstName -> if (s.firstName.isBlank()) "Enter your first name." else null
        }
        if (problem != null) {
            _ui.update { it.copy(error = problem) }
            return
        }
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val email = s.email.trim()
            val step = when (s.stage) {
                AuthStage.Form -> when (s.mode) {
                    AuthMode.SignIn -> auth.signInWithPassword(email, s.password)
                    AuthMode.SignUp -> auth.signUp(email, s.password, s.firstName.trim())
                    AuthMode.EmailCode -> auth.startEmailCodeSignIn(email)
                    AuthMode.Reset -> auth.startPasswordReset(email)
                }
                AuthStage.VerifySignUp -> auth.verifySignUpCode(s.code.trim())
                AuthStage.VerifySignIn -> auth.verifySignInCode(s.code.trim())
                AuthStage.ResetCode -> auth.completePasswordReset(s.code.trim(), s.newPassword)
                AuthStage.SecondFactor -> AuthStep.SecondFactorRequired
                AuthStage.SocialFirstName -> auth.finishSocialSignUp(s.firstName.trim())
            }
            _ui.update { it.applyStep(step) }
        }
    }

    fun signInWith(provider: SocialProvider) {
        if (_ui.value.busy) return
        _ui.update { it.copy(busy = true, socialBusy = provider, error = null, info = null) }
        viewModelScope.launch {
            val step = auth.signInWith(provider)
            _ui.update { it.copy(socialBusy = null).applyStep(step) }
        }
    }

    fun resend() {
        viewModelScope.launch {
            val s = _ui.value
            val step = when (s.stage) {
                AuthStage.VerifySignUp -> auth.resendSignUpCode()
                AuthStage.VerifySignIn -> auth.resendSignInCode(s.email.trim())
                AuthStage.ResetCode -> auth.startPasswordReset(s.email.trim())
                else -> return@launch
            }
            _ui.update {
                if (step is AuthStep.Error) it.copy(error = step.message) else it.copy(info = "We sent a new code to ${s.email.trim()}.")
            }
        }
    }
}

/** Moves the form to the next stage for a Clerk result. Pure, so it is unit tested. */
fun AuthUi.applyStep(step: AuthStep): AuthUi = when (step) {
    // Back to a clean form: after signing out, "Sign in" starts fresh rather than on an old code screen.
    AuthStep.Done -> copy(busy = false, password = "", newPassword = "", code = "", firstName = "", stage = AuthStage.Form, info = null, error = null)
    is AuthStep.CodeSent -> copy(
        busy = false,
        code = "",
        info = if (step.newDevice) {
            "This is a new device for your account, so we sent a 6-digit code to ${step.email} to confirm it's you."
        } else {
            "We sent a 6-digit code to ${step.email}."
        },
        stage = when (mode) {
            AuthMode.SignUp -> AuthStage.VerifySignUp
            AuthMode.Reset -> AuthStage.ResetCode
            else -> AuthStage.VerifySignIn
        },
    )
    AuthStep.SecondFactorRequired -> copy(busy = false, stage = AuthStage.SecondFactor)
    is AuthStep.Error -> copy(busy = false, error = step.message)
    AuthStep.Cancelled -> copy(busy = false)
    AuthStep.NeedsFirstName -> copy(busy = false, stage = AuthStage.SocialFirstName, info = null)
}
