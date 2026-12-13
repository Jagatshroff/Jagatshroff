package app.groundwork.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.groundwork.core.network.RoutineActivity
import app.groundwork.core.util.Dates
import app.groundwork.core.util.minutesLabel
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.InfoNotice
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.ProgressRing
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.SectionLabel
import app.groundwork.designsystem.Stat
import app.groundwork.feature.tasks.TaskMenu
import app.groundwork.feature.tasks.TaskRow
import app.groundwork.navigation.Routes
import java.time.LocalTime

@Composable
fun TodayScreen(displayName: String?, onOpen: (String) -> Unit, onStartFocus: (String, String) -> Unit, vm: TodayViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    ScreenFrame(
        title = Dates.long(ui.date),
        snackbar = snackbar,
        actions = { IconButton(onClick = { vm.refresh() }) { Icon(Icons.Outlined.Refresh, contentDescription = "Refresh") } },
    ) {
        item {
            Text(greeting(displayName), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        }
        if (ui.offline) item { InfoNotice("You're offline. Showing what's saved on this phone; changes will sync later.") }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.refresh() }) } }

        ui.dashboard?.let { d ->
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        val planned = d.tasks.planned + d.routines.scheduled + d.habits.scheduled
                        val done = d.tasks.completed + d.routines.completed + d.habits.done
                        ProgressRing(
                            fraction = if (planned == 0) 0f else done / planned.toFloat(),
                            size = 72.dp,
                            label = "$done of $planned things done today",
                        )
                        Column(Modifier.weight(1f)) {
                            Text(if (planned == 0) "A clear day" else "$done of $planned done", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Tasks ${d.tasks.completed}/${d.tasks.planned} · Routines ${d.routines.completed}/${d.routines.scheduled} · Habits ${d.habits.done}/${d.habits.scheduled}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Stat("Focus today", minutesLabel(d.focusMinutesToday))
                        Stat("This week", minutesLabel(d.focusMinutesThisWeek))
                        Stat("Points", "${d.points}")
                    }
                }
            }
        }

        item { SectionLabel("Next up") }
        val next = nextUp(ui.tasks)
        if (next.isEmpty()) {
            item {
                EmptyState(
                    if (ui.tasks.isEmpty()) "No tasks today" else "All tasks done",
                    if (ui.tasks.isEmpty()) "Add one from the Tasks tab, or enjoy the space." else "Nice. Anything else can wait for tomorrow.",
                )
            }
        }
        items(next, key = { it.id }) { task ->
            TaskRow(task, onToggle = { vm.toggleTask(task) }, menu = TaskMenu(onFocus = { onStartFocus(task.id, task.title) }.takeUnless { task.id.startsWith("local-") }))
        }

        if (ui.activities.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Routine", Modifier.weight(1f))
                    TextButton(onClick = { onOpen(Routes.ROUTINES) }) { Text("All routines") }
                }
            }
            items(ui.activities, key = { "a-" + it.id }) { ActivityRow(it, vm) }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onOpen(Routes.GOALS) }) { Text("Goals") }
                TextButton(onClick = { onOpen(Routes.REPORTS) }) { Text("This week's report") }
            }
        }
    }
}

@Composable
private fun ActivityRow(a: RoutineActivity, vm: TodayViewModel) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(a.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                "${Dates.clock(a.startTime)}–${Dates.clock(a.endTime)}" + when (a.statusOnDate) { "completed" -> " · done"; "skipped" -> " · skipped"; else -> "" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (a.statusOnDate) {
            "pending" -> {
                TextButton(onClick = { vm.logActivity(a, "skipped") }) { Text("Skip") }
                TextButton(onClick = { vm.logActivity(a, "completed") }) { Text("Done") }
            }
            else -> TextButton(onClick = { vm.logActivity(a, null) }) { Text("Undo") }
        }
    }
}

private fun greeting(name: String?): String {
    val hour = LocalTime.now().hour
    val part = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    return if (name.isNullOrBlank()) part else "$part, $name"
}
