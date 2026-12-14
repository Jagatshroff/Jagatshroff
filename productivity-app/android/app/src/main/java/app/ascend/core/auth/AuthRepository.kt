package app.ascend.core.auth

import kotlinx.coroutines.flow.Flow

sealed interface AuthState {
    data object Initializing : AuthState
    /** The app was built without a Clerk publishable key; sign-in can't work. */
    data object NotConfigured : AuthState
    data class Failed(val message: String) : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val clerkUserId: String, val firstName: String?, val email: String?) : AuthState
}

/** Outcome of one step of a sign-in, sign-up or reset flow. */
sealed interface AuthStep {
    data object Done : AuthStep
    /**
     * A code was sent to the email address; call the matching verify function. [newDevice] is
     * true when Clerk asks to confirm a sign-in from a device it hasn't seen (Client Trust).
     */
    data class CodeSent(val email: String, val newDevice: Boolean = false) : AuthStep
    /** The account has a second factor that this build doesn't support yet. */
    data object SecondFactorRequired : AuthStep
    data class Error(val message: String, val field: String? = null) : AuthStep
    /** The person closed the Google or Apple page without finishing. Not an error. */
    data object Cancelled : AuthStep
    /** A new Google or Apple account didn't share a first name; ask for one. */
    data object NeedsFirstName : AuthStep
}

/** Social sign-in providers the app has buttons for. Each shows only when it is on in Clerk. */
enum class SocialProvider(val label: String) { Google("Google"), Apple("Apple") }

/**
 * Authentication goes through Clerk only. The app never stores passwords; it
 * only passes them to Clerk's SDK. API calls send the short-lived session token
 * from [sessionToken], which the backend verifies.
 */
interface AuthRepository {
    val state: Flow<AuthState>
    suspend fun signInWithPassword(email: String, password: String): AuthStep
    suspend fun startEmailCodeSignIn(email: String): AuthStep
    /** Verifies a sign-in code: an email-code sign-in, or the new-device check after a password. */
    suspend fun verifySignInCode(code: String): AuthStep
    /** Sends the pending sign-in code again: the same kind of code that was sent last. */
    suspend fun resendSignInCode(email: String): AuthStep
    suspend fun signUp(email: String, password: String, firstName: String): AuthStep
    suspend fun verifySignUpCode(code: String): AuthStep
    suspend fun resendSignUpCode(): AuthStep
    suspend fun startPasswordReset(email: String): AuthStep
    suspend fun completePasswordReset(code: String, newPassword: String): AuthStep
    /** The providers switched on in the Clerk dashboard, read from Clerk's settings at runtime. */
    fun socialProviders(): Set<SocialProvider>
    /** Signs in, or signs up when the account is new. Opens Google's or Apple's own page. */
    suspend fun signInWith(provider: SocialProvider): AuthStep
    /** Completes a Google or Apple sign-up that returned [AuthStep.NeedsFirstName]. */
    suspend fun finishSocialSignUp(firstName: String): AuthStep
    suspend fun signOut()
    /** A fresh session token for API calls, or null when signed out. */
    suspend fun sessionToken(forceRefresh: Boolean = false): String?
}
