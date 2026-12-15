package app.ascend.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.AscendTile
import app.ascend.designsystem.LoadingPill
import app.ascend.designsystem.ReadableColumn
import app.ascend.feature.auth.AuthScreen
import app.ascend.feature.onboarding.OnboardingScreen
import app.ascend.feature.plan.PlanScreen
import app.ascend.feature.welcome.WelcomeScreen

@Composable
fun AscendRoot(root: RootViewModel, requestedRoute: String?, onRouteHandled: () -> Unit) {
    val state by root.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = state) {
            RootState.Loading -> Splash()
            RootState.NotConfigured -> ReadableColumn(Modifier.safeDrawingPadding().padding(16.dp)) {
                EmptyState(
                    title = "Sign-in isn't set up in this build",
                    body = "This copy of the app was built without a Clerk publishable key, so it can't sign anyone in. " +
                        "Rebuild it with ASCEND_CLERK_PUBLISHABLE_KEY set (see docs/AUTHENTICATION.md).",
                )
            }
            is RootState.Problem -> ServerProblemScreen(
                message = s.message,
                serverAddress = root.server.takeIf { it.canChange }?.current,
                onRetry = root::refresh,
                onUseServer = root::useServer,
                onSignOut = root::signOut,
            )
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

/** The Stitch splash: the app tile, the name and a small loading bar, while the session is restored. */
@Composable
private fun Splash() {
    Column(
        Modifier.fillMaxSize().semantics(mergeDescendants = true) { contentDescription = "Loading Ascend" },
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AscendTile(size = 88.dp)
        Text("Ascend", style = MaterialTheme.typography.headlineMedium)
        LoadingPill()
    }
}
