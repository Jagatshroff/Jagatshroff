package app.ascend.feature.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ascend.designsystem.ScreenFrame
import app.ascend.navigation.Routes

private data class Entry(val route: String, val title: String, val detail: String)

private val entries = listOf(
    Entry(Routes.ROUTINES, "Routines", "Your repeating activities"),
    Entry(Routes.GOALS, "Goals", "Milestones and targets"),
    Entry(Routes.REPORTS, "Reports", "Your week and month, from your own data"),
    Entry(Routes.CHALLENGES, "Challenges", "Optional short challenges"),
    Entry(Routes.LEADERBOARD, "Leaderboard", "Points from completed tasks"),
    Entry(Routes.DISCIPLINE, "Screen time", "Which apps take your time"),
    Entry(Routes.ATTENTION, "Attention training", "Short exercises to steady your focus"),
    Entry(Routes.CYCLE, "Break the Cycle", "Private support for changing a habit"),
    Entry(Routes.PLAN, "Plan", "Review or redraft your plan"),
    Entry(Routes.PREMIUM, "Premium", "Your plan, and redeeming a code"),
    Entry(Routes.SETTINGS, "Settings", "Theme, reminders, privacy and account"),
)

@Composable
fun MoreScreen(onOpen: (String) -> Unit) {
    ScreenFrame("More") {
        items(entries, key = { it.route }) { e ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = "Open ${e.title}") { onOpen(e.route) }
                    .padding(vertical = 10.dp),
            ) {
                Text(e.title, style = MaterialTheme.typography.titleMedium)
                Text(e.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider()
        }
    }
}
