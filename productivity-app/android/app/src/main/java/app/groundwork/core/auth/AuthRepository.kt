package app.groundwork.core.auth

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
    /** A code was sent to the email address; call the matching verify function. */
    data class CodeSent(val email: String) : AuthStep
    /** The account has a second factor that this build doesn't support yet. */
    data object SecondFactorRequired : AuthStep
    data class Error(val message: String, val field: String? = null) : AuthStep
}

/**
 * Authentication goes through Clerk only. The app never stores passwords; it
 * only passes them to Clerk's SDK. API calls send the short-lived session token
 * from [sessionToken], which the backend verifies.
 */
interface AuthRepository {
    val state: Flow<AuthState>
    suspend fun signInWithPassword(email: String, password: String): AuthStep
    suspend fun startEmailCodeSignIn(email: String): AuthStep
    suspend fun verifySignInCode(code: String): AuthStep
    suspend fun signUp(email: String, password: String, firstName: String): AuthStep
    suspend fun verifySignUpCode(code: String): AuthStep
    suspend fun resendSignUpCode(): AuthStep
    suspend fun startPasswordReset(email: String): AuthStep
    suspend fun completePasswordReset(code: String, newPassword: String): AuthStep
    suspend fun signOut()
    /** A fresh session token for API calls, or null when signed out. */
    suspend fun sessionToken(forceRefresh: Boolean = false): String?
}
