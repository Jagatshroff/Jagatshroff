package app.ascend.feature.attention

import app.ascend.core.util.plural
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SingleChoice
import app.ascend.feature.cycle.Breathing
import app.ascend.focus.formatClock
import kotlinx.coroutines.delay

private enum class Exercise(val title: String, val body: String) {
    Anchor("Anchor practice", "Rest your attention on your breath. Each time you notice your mind has wandered, tap \"I drifted\" and come back. Noticing is the skill."),
    Breath("Slow breathing", "Follow the circle: in for 4, hold for 4, out for 6. A calm body makes focus easier."),
    Single("One thing", "Pick one small task and work on only that until the timer ends. No switching."),
}

/** Short attention exercises. They run on the phone only; nothing is sent or scored. */
@Composable
fun AttentionScreen(onBack: () -> Unit, onStartFocus: () -> Unit) {
    var exercise by rememberSaveable { mutableStateOf<Exercise?>(null) }
    var minutes by rememberSaveable { mutableIntStateOf(3) }
    ScreenFrame("Attention training", onBack = onBack, subtitle = "Short drills to steady your focus") {
        item {
            Text(
                "Attention is like a muscle: short, regular practice helps more than long, rare sessions. These exercises stay on your phone.",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        val current = exercise
        if (current == null) {
            Exercise.entries.forEach { e ->
                item(key = e.name) {
                    Panel {
                        Text(e.title, style = MaterialTheme.typography.titleMedium)
                        Text(e.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e == Exercise.Single) SecondaryButton("Use the focus timer", onStartFocus)
                        else QuietButton("Start", { exercise = e })
                    }
                }
            }
            item {
                Text("Length", style = MaterialTheme.typography.titleSmall)
                SingleChoice(listOf(1, 3, 5, 10), minutes, { "$it min" }, { minutes = it })
            }
        } else {
            item { Practice(current, minutes, onDone = { exercise = null }) }
        }
    }
}

@Composable
private fun Practice(exercise: Exercise, minutes: Int, onDone: () -> Unit) {
    var left by rememberSaveable { mutableIntStateOf(minutes * 60) }
    var drifts by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(exercise) { while (left > 0) { delay(1_000); left-- } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(exercise.title, style = MaterialTheme.typography.headlineSmall)
        Text(exercise.body, style = MaterialTheme.typography.bodyMedium)
        Text(
            formatClock(left),
            style = MaterialTheme.typography.displaySmall.merge(NumericStyle),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (exercise == Exercise.Breath) Breathing()
        if (left > 0) {
            if (exercise == Exercise.Anchor) PrimaryButton("I drifted ($drifts)", { drifts++ }, Modifier.fillMaxWidth().heightIn(min = 72.dp))
            QuietButton("Stop", onDone, Modifier.fillMaxWidth())
        } else {
            Panel {
                Text("Done.", style = MaterialTheme.typography.titleMedium)
                if (exercise == Exercise.Anchor) {
                    Text(
                        if (drifts == 0) "You didn't notice any drifting. That's fine too." else "You noticed your mind wander ${plural(drifts, "time", "times")} and came back each time. That's the practice working.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                PrimaryButton("Finish", onDone, Modifier.fillMaxWidth())
            }
        }
    }
}
