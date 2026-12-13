package app.groundwork.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.QuietButton
import app.groundwork.designsystem.ReadableColumn
import app.groundwork.feature.auth.AuthScreen
import app.groundwork.feature.onboarding.OnboardingScreen
import app.groundwork.feature.plan.PlanScreen
import app.groundwork.feature.welcome.WelcomeScreen

@Composable
fun GroundworkRoot(root: RootViewModel, requestedRoute: String?, onRouteHandled: () -> Unit) {
    val state by root.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = state) {
            RootState.Loading -> LoadingBlock(Modifier.fillMaxSize())
            RootState.NotConfigured -> ReadableColumn {
                EmptyState(
                    title = "Sign-in isn't set up in this build",
                    body = "This copy of the app was built without a Clerk publishable key, so it can't sign anyone in. " +
                        "Rebuild it with GROUNDWORK_CLERK_PUBLISHABLE_KEY set (see docs/AUTHENTICATION.md).",
                )
            }
            is RootState.Problem -> ReadableColumn {
                ErrorNotice(s.message, onRetry = root::refresh)
                QuietButton("Sign out", root::signOut)
            }
            RootState.SignedOut -> {
                var showAuth by rememberSaveable { mutableStateOf(false) }
                var startWithSignUp by rememberSaveable { mutableStateOf(true) }
                if (!showAuth) {
                    WelcomeScreen(
                        onGetStarted = { startWithSignUp = true; showAuth = true },
                        onSignIn = { startWithSignUp = false; showAuth = true },
                    )
                } else {
                    AuthScreen(startWithSignUp = startWithSignUp, onBack = { showAuth = false })
                }
            }
            RootState.Onboarding -> OnboardingScreen(onFinished = root::refresh, onSignOut = root::signOut)
            RootState.NeedsPlan -> PlanScreen(firstPlan = true, onApproved = root::refresh, onBack = null)
            is RootState.Ready -> MainShell(
                displayName = s.displayName,
                requestedRoute = requestedRoute,
                onRouteHandled = onRouteHandled,
                onSignedOut = root::signOut,
                onPlanChanged = root::refresh,
            )
        }
    }
}
