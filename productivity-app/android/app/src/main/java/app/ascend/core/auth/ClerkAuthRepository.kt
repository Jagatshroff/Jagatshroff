package app.ascend.core.auth

import android.content.Context
import app.ascend.BuildConfig
import com.clerk.api.Clerk
import com.clerk.api.auth.types.MfaType
import com.clerk.api.auth.types.VerificationType
import com.clerk.api.network.model.error.ClerkErrorResponse
import com.clerk.api.network.serialization.ClerkResult
import com.clerk.api.network.serialization.errorMessage
import com.clerk.api.session.GetTokenOptions
import com.clerk.api.signin.SignIn
import com.clerk.api.signin.resetPassword
import com.clerk.api.signin.sendCode
import com.clerk.api.signin.sendMfaEmailCode
import com.clerk.api.signin.sendResetPasswordEmailCode
import com.clerk.api.signin.verifyCode
import com.clerk.api.signin.verifyMfaCode
import com.clerk.api.signup.SignUp
import com.clerk.api.signup.update
import com.clerk.api.sso.OAuthProvider
import com.clerk.api.sso.OAuthResult
import com.clerk.api.sso.SSOCancellationException
import com.clerk.api.signup.sendCode as sendSignUpCode
import com.clerk.api.signup.verifyCode as verifySignUp
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class ClerkAuthRepository @Inject constructor(@ApplicationContext private val context: Context) : AuthRepository {

    private val configured = BuildConfig.CLERK_PUBLISHABLE_KEY.startsWith("pk_")

    /** Called once from Application.onCreate. */
    fun initialize() {
        if (configured) Clerk.initialize(context, BuildConfig.CLERK_PUBLISHABLE_KEY)
    }

    override val state: Flow<AuthState> =
        if (!configured) {
            flowOf(AuthState.NotConfigured)
        } else {
            combine(Clerk.isInitialized, Clerk.initializationError, Clerk.userFlow, Clerk.sessionFlow) { ready, error, user, session ->
                when {
                    error != null && !ready -> AuthState.Failed("We couldn't reach the sign-in service. Check your connection.")
                    !ready -> AuthState.Initializing
                    user == null || session == null -> AuthState.SignedOut
                    else -> AuthState.SignedIn(
                        clerkUserId = user.id,
                        firstName = user.firstName,
                        email = user.emailAddresses?.firstOrNull { it.id == user.primaryEmailAddressId }?.emailAddress,
                    )
                }
            }
        }

    private var pendingSignIn: SignIn? = null
    private var pendingSignUp: SignUp? = null

    override suspend fun signInWithPassword(email: String, password: String): AuthStep {
        afterSignOut()
        return Clerk.auth.signInWithPassword {
            identifier = email.trim()
            this.password = password
        }.toStep { signIn -> signIn.outcome() }
    }

    override suspend fun startEmailCodeSignIn(email: String): AuthStep {
        afterSignOut()
        return Clerk.auth.signInWithOtp { this.email = email.trim() }.toStep { signIn ->
            pendingSignIn = signIn
            AuthStep.CodeSent(email.trim())
        }
    }

    override suspend fun verifySignInCode(code: String): AuthStep {
        val signIn = pendingSignIn ?: Clerk.auth.currentSignIn ?: return AuthStep.Error("Start again: the sign-in expired.")
        val verified = if (signIn.awaitsSecondFactor) signIn.verifyMfaCode(code.trim(), MfaType.EMAIL_CODE) else signIn.verifyCode(code.trim())
        return verified.toStep { it.outcome() }
    }

    override suspend fun resendSignInCode(email: String): AuthStep {
        val signIn = pendingSignIn ?: Clerk.auth.currentSignIn
        return if (signIn != null && signIn.awaitsSecondFactor) signIn.emailSecondFactor() else startEmailCodeSignIn(email)
    }

    override suspend fun signUp(email: String, password: String, firstName: String): AuthStep {
        afterSignOut()
        val created = Clerk.auth.signUp {
            this.email = email.trim()
            this.password = password
            this.firstName = firstName.trim().ifEmpty { null }
            legalAccepted = true
        }
        return created.toStep { signUp ->
            pendingSignUp = signUp
            if (signUp.status == SignUp.Status.COMPLETE) {
                AuthStep.Done
            } else {
                signUp.sendSignUpCode { this.email = email.trim() }.toStep { AuthStep.CodeSent(email.trim()) }
            }
        }
    }

    override suspend fun resendSignUpCode(): AuthStep {
        val signUp = pendingSignUp ?: Clerk.auth.currentSignUp ?: return AuthStep.Error("Start again: the sign-up expired.")
        val email = signUp.emailAddress ?: return AuthStep.Error("Start again: the sign-up expired.")
        return signUp.sendSignUpCode { this.email = email }.toStep { AuthStep.CodeSent(email) }
    }

    override suspend fun verifySignUpCode(code: String): AuthStep {
        val signUp = pendingSignUp ?: Clerk.auth.currentSignUp ?: return AuthStep.Error("Start again: the sign-up expired.")
        return signUp.verifySignUp(code.trim(), VerificationType.EMAIL).toStep { result ->
            if (result.status == SignUp.Status.COMPLETE) {
                AuthStep.Done
            } else {
                AuthStep.Error("Your account needs more details than this app collects. Contact support.")
            }
        }
    }

    override suspend fun startPasswordReset(email: String): AuthStep {
        afterSignOut()
        return Clerk.auth.signIn { this.email = email.trim() }.toStep { signIn ->
            signIn.sendResetPasswordEmailCode().toStep { prepared ->
                pendingSignIn = prepared
                AuthStep.CodeSent(email.trim())
            }
        }
    }

    override suspend fun completePasswordReset(code: String, newPassword: String): AuthStep {
        val signIn = pendingSignIn ?: return AuthStep.Error("Start again: the reset expired.")
        return signIn.verifyCode(code.trim()).toStep { verified ->
            verified.resetPassword(newPassword, true).toStep { it.outcome() }
        }
    }

    override fun socialProviders(): Set<SocialProvider> {
        if (!configured) return emptySet()
        val on = Clerk.socialProviders.values.filter { it.enabled && it.authenticatable }.map { it.strategy }.toSet()
        return SocialProvider.entries.filter { it.strategy in on }.toSet()
    }

    override suspend fun signInWith(provider: SocialProvider): AuthStep {
        afterSignOut()
        val result = when {
            // Google's own account picker when the instance has a One Tap client ID; otherwise a browser tab.
            provider == SocialProvider.Google && Clerk.isGoogleOneTapEnabled -> Clerk.auth.signInWithGoogleOneTap(transferable = true)
            else -> Clerk.auth.signInWithOAuth(provider.oauth, transferable = true)
        }
        if (result is ClerkResult.Failure && result.throwable is SSOCancellationException) return AuthStep.Cancelled
        return result.toStep { it.outcome() }
    }

    override suspend fun finishSocialSignUp(firstName: String): AuthStep {
        val signUp = pendingSignUp ?: Clerk.auth.currentSignUp ?: return AuthStep.Error("Start again: the sign-up expired.")
        return signUp.update {
            this.firstName = firstName.trim()
            legalAccepted = true
        }.toStep { it.socialOutcome(consentSent = true) }
    }

    private suspend fun OAuthResult.outcome(): AuthStep = when (val o = outcome) {
        is OAuthResult.Outcome.SignIn -> o.signIn.outcome()
        is OAuthResult.Outcome.SignUp -> o.signUp.socialOutcome()
        // The provider flow finished and Clerk already activated the session.
        OAuthResult.Outcome.Empty -> if (Clerk.session != null) AuthStep.Done else AuthStep.Error("We couldn't finish signing you in. Try again.")
    }

    /**
     * A new account from Google or Apple. Consent is given by tapping Continue under the
     * privacy notice, so it's sent here; a missing first name is asked for; anything else
     * this app doesn't collect is reported plainly.
     */
    private suspend fun SignUp.socialOutcome(consentSent: Boolean = false): AuthStep {
        pendingSignUp = this
        if (status == SignUp.Status.COMPLETE) return AuthStep.Done
        val missing = missingFields.toSet()
        return when {
            missing.isEmpty() || !socialFillable(missing) || consentSent ->
                AuthStep.Error("Your account needs more details than this app collects. Sign up with email instead.")
            "first_name" in missing -> AuthStep.NeedsFirstName
            else -> update { legalAccepted = true }.toStep { it.socialOutcome(consentSent = true) }
        }
    }

    private val SocialProvider.oauth: OAuthProvider get() = when (this) {
        SocialProvider.Google -> OAuthProvider.GOOGLE
        SocialProvider.Apple -> OAuthProvider.APPLE
    }

    /**
     * Held while signing out. Clerk replaces its client in the background after the session
     * ends; a sign-in started before that finishes is created on one client and continued on
     * another ("No sign in was found"). Every sign-in step waits for it first.
     */
    private val signingOut = Mutex()

    private suspend fun afterSignOut() = signingOut.withLock { }

    override suspend fun signOut() {
        signingOut.withLock {
            pendingSignIn = null
            pendingSignUp = null
            if (configured) Clerk.auth.signOut()
        }
    }

    override suspend fun sessionToken(forceRefresh: Boolean): String? {
        if (!configured || Clerk.session == null) return null
        val result = Clerk.auth.getToken(GetTokenOptions(skipCache = forceRefresh))
        return (result as? ClerkResult.Success)?.value
    }

    private suspend fun SignIn.outcome(): AuthStep = when (status) {
        SignIn.Status.COMPLETE -> AuthStep.Done
        // A password sign-in on a new device (Client Trust), or an account with email codes as its
        // second factor: Clerk emails a code. Other second factors aren't supported yet.
        SignIn.Status.NEEDS_SECOND_FACTOR, SignIn.Status.NEEDS_CLIENT_TRUST -> emailSecondFactor()
        SignIn.Status.NEEDS_NEW_PASSWORD -> AuthStep.Error("Choose a new password with “Forgot password”.")
        else -> AuthStep.Error("We couldn't finish signing you in. Try again.")
    }

    private val SignIn.awaitsSecondFactor: Boolean
        get() = status == SignIn.Status.NEEDS_SECOND_FACTOR || status == SignIn.Status.NEEDS_CLIENT_TRUST

    private suspend fun SignIn.emailSecondFactor(): AuthStep {
        val factor = supportedSecondFactors?.firstOrNull { it.strategy == "email_code" } ?: return AuthStep.SecondFactorRequired
        val newDevice = status == SignIn.Status.NEEDS_CLIENT_TRUST
        return sendMfaEmailCode(factor.emailAddressId).toStep { prepared ->
            pendingSignIn = prepared
            AuthStep.CodeSent(factor.safeIdentifier ?: identifier ?: "your email address", newDevice)
        }
    }

    private inline fun <T : Any> ClerkResult<T, ClerkErrorResponse>.toStep(onSuccess: (T) -> AuthStep): AuthStep = when (this) {
        is ClerkResult.Success -> onSuccess(value)
        is ClerkResult.Failure -> AuthStep.Error(friendly(this), error?.errors?.firstOrNull()?.meta?.get("param_name")?.toString()?.trim('"'))
    }

    private fun friendly(failure: ClerkResult.Failure<ClerkErrorResponse>): String {
        val code = failure.error?.errors?.firstOrNull()?.code
        return when (code) {
            "form_password_incorrect", "form_identifier_not_found" -> "That email and password don't match an account."
            "form_identifier_exists" -> "An account with this email already exists. Sign in instead."
            "form_password_pwned" -> "This password has appeared in a data breach. Choose a different one."
            // Clerk's own text names the minimum set in the dashboard, so show it as is.
            "form_password_length_too_short" -> failure.errorMessage.ifBlank { "Use a longer password." }
            "form_code_incorrect" -> "That code isn't right. Check the email and try again."
            "verification_expired" -> "That code has expired. Request a new one."
            "too_many_requests" -> "Too many attempts. Wait a moment and try again."
            null -> if (failure.throwable != null) "You seem to be offline. Check your connection." else "Something went wrong. Try again."
            else -> failure.errorMessage
        }
    }
}

private val SocialProvider.strategy: String get() = when (this) {
    SocialProvider.Google -> "oauth_google"
    SocialProvider.Apple -> "oauth_apple"
}

/** Fields a Google or Apple sign-up can still be completed with: consent and a first name. */
internal fun socialFillable(missing: Set<String>): Boolean = missing.all { it == "legal_accepted" || it == "first_name" }
