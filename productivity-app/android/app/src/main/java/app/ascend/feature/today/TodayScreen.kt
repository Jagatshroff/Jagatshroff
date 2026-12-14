package app.ascend.feature.today

import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.network.RoutineActivity
import app.ascend.core.util.Dates
import app.ascend.core.util.shortMinutes
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.Panel
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.Stat
import app.ascend.feature.tasks.TaskMenu
import app.ascend.feature.tasks.TaskRow
import app.ascend.navigation.Routes
import java.time.LocalTime
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import app.ascend.core.data.TaskInstanceEntity
import app.ascend.core.network.Dashboard
import app.ascend.core.util.minutesLabel
import app.ascend.designsystem.AscendColors
import app.ascend.designsystem.GroupLabel
import app.ascend.designsystem.HeaderButton
import app.ascend.designsystem.ListGroup
import app.ascend.designsystem.ListGroupScope
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.ProgressBar
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionHeader
import app.ascend.designsystem.StatTile
import kotlin.math.roundToInt

@Composable
fun TodayScreen(displayName: String?, onOpen: (String) -> Unit, onStartFocus: (String, String) -> Unit, vm: TodayViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // Coming back to Today (from another tab, or to the app) shows what changed elsewhere.
    LifecycleResumeEffect(vm) {
        vm.onResume()
        onPauseOrDispose { }
    }

    ScreenFrame(
        title = greeting(displayName),
        overline = Dates.brief(ui.date),
        subtitle = "Let's make today count.",
        snackbar = snackbar,
        actions = { HeaderButton(Icons.Outlined.Refresh, "Refresh", onClick = { vm.refresh() }) },
    ) {
        if (ui.offline) item { InfoNotice("You're offline. Showing what's saved on this phone; changes will sync later.") }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.refresh() }) } }

        ui.dashboard?.let { d ->
            item { ProgressCard(d) }
        }

        val next = nextUp(ui.tasks)
        next.firstOrNull()?.takeUnless { it.id.startsWith("local-") }?.let { first ->
            item(key = "up-next") { UpNextCard(first, onStart = { onStartFocus(first.id, first.title) }) }
        }

        if (ui.activities.isNotEmpty()) {
            item {
                SectionHeader("Today's schedule") {
                    QuietButton("All routines", { onOpen(Routes.ROUTINES) })
                }
            }
            item(key = "schedule") {
                ListGroup {
                    val upcoming = ui.activities.firstOrNull { it.statusOnDate == "pending" }
                    ui.activities.forEach { a -> ActivityRow(a, isNext = a == upcoming, vm = vm) }
                }
            }
        }

        item { SectionHeader("Next up") }
        if (next.isEmpty() && ui.loading && ui.tasks.isEmpty()) {
            // Don't claim "No tasks today" before today's tasks have loaded.
            item { LoadingBlock(Modifier.height(144.dp)) }
        } else if (next.isEmpty()) {
            item {
                EmptyState(
                    if (ui.tasks.isEmpty()) "No tasks today" else "All tasks done",
                    if (ui.tasks.isEmpty()) "Add one from the Planner tab, or enjoy the space." else "Nice. Anything else can wait for tomorrow.",
                )
            }
        }
        items(next, key = { it.id }) { task ->
            TaskRow(task, onToggle = { vm.toggleTask(task) }, menu = TaskMenu(onFocus = { onStartFocus(task.id, task.title) }.takeUnless { task.id.startsWith("local-") }))
        }

        ui.dashboard?.let { d ->
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(
                        "Focus", shortMinutes(d.focusMinutesToday), Modifier.weight(1f),
                        detail = "${shortMinutes(d.focusMinutesThisWeek)} this week",
                        icon = Icons.Outlined.Timer, iconTint = MaterialTheme.colorScheme.tertiary,
                    )
                    StatTile(
                        "Points", "${d.points}", Modifier.weight(1f),
                        detail = "From completed tasks",
                        icon = Icons.Outlined.EmojiEvents, iconTint = AscendColors.amber,
                    )
                }
            }
        }

        item { GroupLabel("Quick actions") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Goals", { onOpen(Routes.GOALS) }, icon = Icons.Outlined.Flag, iconTint = MaterialTheme.colorScheme.primary)
                SecondaryButton("This week's report", { onOpen(Routes.REPORTS) }, icon = Icons.Outlined.BarChart, iconTint = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

/** "Today's progress": one figure, one bar, and the three counts behind it. */
@Composable
private fun ProgressCard(d: Dashboard) {
    val planned = d.tasks.planned + d.routines.scheduled + d.habits.scheduled
    val done = d.tasks.completed + d.routines.completed + d.habits.done
    val fraction = if (planned == 0) 0f else done / planned.toFloat()
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Today's progress", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(
                if (planned == 0) "A clear day" else "${(fraction * 100).roundToInt()}%",
                style = MaterialTheme.typography.titleMedium.merge(NumericStyle),
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        ProgressBar(fraction, Modifier.semantics { contentDescription = "$done of $planned things done today" })
        // Equal columns, so the three numbers never run together on narrow phones.
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Tasks", "${d.tasks.completed} / ${d.tasks.planned}", Modifier.weight(1f))
            Stat("Habits", "${d.habits.done} / ${d.habits.scheduled}", Modifier.weight(1f))
            Stat("Routines", "${d.routines.completed} / ${d.routines.scheduled}", Modifier.weight(1f))
        }
    }
}

/** The next task, with one clear way to start on it. */
@Composable
private fun UpNextCard(task: TaskInstanceEntity, onStart: () -> Unit) {
    Panel(elevated = true, padding = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                listOfNotNull("Up next", task.startTime?.let { Dates.clock(it) }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
            )
            task.estimatedMinutes?.let { Text(minutesLabel(it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        PrimaryButton("Start Focus Session", onStart, Modifier.fillMaxWidth().padding(top = 4.dp), icon = Icons.Outlined.PlayArrow)
    }
}

@Composable
private fun ListGroupScope.ActivityRow(a: RoutineActivity, isNext: Boolean, vm: TodayViewModel) {
    val done = a.statusOnDate == "completed"
    Row(highlight = isNext) {
        Icon(
            when (a.statusOnDate) {
                "completed" -> Icons.Filled.CheckCircle
                "skipped" -> Icons.Outlined.RemoveCircleOutline
                else -> if (isNext) Icons.Outlined.Schedule else Icons.Outlined.Circle
            },
            contentDescription = null,
            tint = when {
                done -> MaterialTheme.colorScheme.secondary
                isNext -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Column(Modifier.weight(1f)) {
            Text(
                a.name,
                style = if (isNext) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                textDecoration = if (done) TextDecoration.LineThrough else null,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "${Dates.clock(a.startTime)}–${Dates.clock(a.endTime)}" + when (a.statusOnDate) { "completed" -> " · done"; "skipped" -> " · skipped"; else -> "" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (a.statusOnDate) {
            "pending" -> {
                QuietButton("Skip", { vm.logActivity(a, "skipped") }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                QuietButton("Done", { vm.logActivity(a, "completed") })
            }
            else -> QuietButton("Undo", { vm.logActivity(a, null) })
        }
    }
}

private fun greeting(name: String?): String {
    val hour = LocalTime.now().hour
    val part = when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" }
    return if (name.isNullOrBlank()) part else "$part, $name"
}
