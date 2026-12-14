package app.ascend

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
import app.ascend.designsystem.AscendTheme
import app.ascend.navigation.AscendRoot
import app.ascend.navigation.RootState
import app.ascend.navigation.RootViewModel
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
        requestedRoute.value = safeRoute(intent)
        setContent {
            val theme by root.theme.collectAsStateWithLifecycle()
            AscendTheme(theme) {
                AscendRoot(root, requestedRoute.value, onRouteHandled = { requestedRoute.value = null })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        root.onResume()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        safeRoute(intent)?.let { requestedRoute.value = it }
    }

    private val createdAt = System.currentTimeMillis()
    // Never hold the splash screen for more than a moment; the app shows its own loading state.
    private fun splashShownLongEnough() = System.currentTimeMillis() - createdAt > 600

    companion object {
        const val EXTRA_ROUTE = "route"

        /**
         * Screens the app's own notifications and block screen may open. This activity is
         * exported (it's the launcher), so any app can send it an intent: an unknown or
         * deeper route (say, account deletion) is ignored rather than followed.
         */
        val ALLOWED_ROUTES = setOf("focus", "today")

        fun safeRoute(intent: Intent?): String? = intent?.getStringExtra(EXTRA_ROUTE)?.takeIf { it in ALLOWED_ROUTES }
    }
}
