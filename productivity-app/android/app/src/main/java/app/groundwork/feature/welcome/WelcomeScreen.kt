package app.groundwork.feature.welcome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton

private val points = listOf(
    "A daily plan built around your school, work and sleep — not a template.",
    "Tasks, routines and habits that forgive a missed day.",
    "A focus timer that can keep chosen apps closed until it ends.",
    "Weekly reports that only say what your data actually shows.",
)

@Composable
fun WelcomeScreen(onGetStarted: () -> Unit, onSignIn: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
            Text("Groundwork", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(48.dp))
            Text(
                "Build the days you keep meaning to have.",
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Answer a few questions about your week. We'll draft a realistic plan you can edit, then help you follow it.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(32.dp))
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                points.forEach { point ->
                    Row(verticalAlignment = Alignment.Top) {
                        Surface(Modifier.padding(top = 8.dp).size(6.dp), shape = CircleShape, color = MaterialTheme.colorScheme.secondary) {}
                        Spacer(Modifier.padding(start = 12.dp))
                        Text(point, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
            PrimaryButton("Get started", onGetStarted, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            QuietButton("I already have an account", onSignIn, Modifier.fillMaxWidth())
        }
    }
}
