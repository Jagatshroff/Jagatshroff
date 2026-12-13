package app.groundwork.focus

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.groundwork.MainActivity
import app.groundwork.designsystem.GroundworkTheme
import app.groundwork.designsystem.NumericStyle
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.delay

/**
 * Shown on top of an app the person chose to block. It is an ordinary
 * activity: it says what happened, how long is left, and offers a way back to
 * the session. It never hides the system bars, never blocks the phone app,
 * and the home button always works.
 */
@AndroidEntryPoint
class BlockActivity : ComponentActivity() {
    @Inject lateinit var store: FocusStore
    @Inject lateinit var apps: DeviceApps

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        val label = pkg?.let(apps::label) ?: "This app"
        setContent {
            GroundworkTheme {
                val session by store.session.collectAsState()
                BlockScreen(
                    appLabel = label,
                    session = session,
                    onBackToFocus = {
                        startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "focus").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        finish()
                    },
                    onHome = { goHome() },
                    onDone = { finish() },
                )
                BackHandler { goHome() }
            }
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"
        fun intent(context: Context, packageName: String) = Intent(context, BlockActivity::class.java)
            .putExtra(EXTRA_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}

@Composable
private fun BlockScreen(appLabel: String, session: ActiveFocus?, onBackToFocus: () -> Unit, onHome: () -> Unit, onDone: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    val remaining = session?.remainingSeconds(now) ?: 0
    LaunchedEffect(remaining, session?.isRunning) { if (session == null || !session.isRunning || remaining == 0) onDone() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$appLabel is paused", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(
                    "You chose to keep it closed during this session.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(32.dp))
                Text(
                    formatClock(remaining),
                    style = MaterialTheme.typography.displaySmall.merge(NumericStyle),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Text("left", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(32.dp))
                PrimaryButton("Back to my session", onBackToFocus, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                QuietButton("Go to home screen", onHome, Modifier.fillMaxWidth())
                Spacer(Modifier.height(24.dp))
                Text(
                    "Calls, emergency services and settings are never blocked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

fun formatClock(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
