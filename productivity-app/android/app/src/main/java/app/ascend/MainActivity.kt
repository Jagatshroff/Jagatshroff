package app.ascend

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.designsystem.AscendTheme
import app.ascend.designsystem.ThemeMode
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
            val dark = when (theme) {
                ThemeMode.Dark -> true
                ThemeMode.Light -> false
                ThemeMode.System -> isSystemInDarkTheme()
            }
            // Status and navigation bar icons follow the app's theme, not the phone's.
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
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
