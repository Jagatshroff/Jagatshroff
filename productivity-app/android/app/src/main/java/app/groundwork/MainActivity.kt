package app.groundwork

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.groundwork.designsystem.GroundworkTheme
import app.groundwork.navigation.GroundworkRoot
import app.groundwork.navigation.RootState
import app.groundwork.navigation.RootViewModel
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val root: RootViewModel by viewModels()
    /** A screen requested by a notification or the block screen, e.g. "focus". */
    private val requestedRoute = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { root.state.value == RootState.Loading && savedInstanceState == null && !splashShownLongEnough() }
        enableEdgeToEdge()
        requestedRoute.value = intent?.getStringExtra(EXTRA_ROUTE)
        setContent {
            val theme by root.theme.collectAsStateWithLifecycle()
            GroundworkTheme(theme) {
                GroundworkRoot(root, requestedRoute.value, onRouteHandled = { requestedRoute.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_ROUTE)?.let { requestedRoute.value = it }
    }

    private val createdAt = System.currentTimeMillis()
    // Never hold the splash screen for more than a moment; the app shows its own loading state.
    private fun splashShownLongEnough() = System.currentTimeMillis() - createdAt > 600

    companion object {
        const val EXTRA_ROUTE = "route"
    }
}
