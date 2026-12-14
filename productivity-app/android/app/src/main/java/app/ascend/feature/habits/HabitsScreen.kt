package app.ascend.feature.habits

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.ascend.core.util.plural
import app.ascend.designsystem.AscendColors
import app.ascend.designsystem.MonoLabelStyle
import app.ascend.designsystem.SectionHeader
import app.ascend.designsystem.StatTile
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.network.Habit
import app.ascend.core.util.Dates
import app.ascend.designsystem.AddButton
import app.ascend.designsystem.DaysPicker
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.SevenDayStreak
import app.ascend.designsystem.ProgressRing
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.Stepper

@Composable
fun HabitsScreen(vm: HabitsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Habit?>(null) }

    ScreenFrame(
        title = "Habits",
        snackbar = snackbar,
        subtitle = "Consistency builds momentum",
        actions = { AddButton("New habit", onClick = { creating = true }) },
    ) {
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        val active = ui.habits.filter { it.status == "active" }
        val paused = ui.habits.filter { it.status == "paused" }
        if (!ui.loading && ui.habits.isEmpty() && ui.error == null) {
            item {
                EmptyState(
                    "Your first streak starts here",
                    "Pick one small thing you'd like to do most days. Each day you keep it fills the next square of your week.",
                    action = { PrimaryButton("Add a habit", { creating = true }) },
                )
            }
        }
        if (active.isNotEmpty()) {
            val summaries = active.mapNotNull { it.last30Days }
            val done = summaries.sumOf { it.done }
            val scheduled = summaries.sumOf { it.scheduled }
            val leader = active.filter { it.last30Days?.streakUnit == "day" }.maxByOrNull { it.last30Days!!.currentStreak }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatTile(
                        "30-day rate",
                        if (scheduled == 0) "—" else "${(done * 100 / scheduled)}%",
                        Modifier.weight(1f),
                        detail = "$done of $scheduled check-ins",
                        accent = MaterialTheme.colorScheme.secondary,
                    )
                    val streak = leader?.last30Days?.currentStreak ?: 0
                    StatTile(
                        "Active streak",
                        plural(streak, "day", "days"),
                        Modifier.weight(1f),
                        detail = leader?.takeIf { streak > 0 }?.name ?: "Starts with a check-in",
                        accent = AscendColors.amber,
                    )
                }
            }
            val scheduledToday = active.filter { (it.today?.state ?: "not_scheduled") != "not_scheduled" }
            item {
                SectionHeader("Today") {
                    Text(
                        "${scheduledToday.count { it.today?.state == "done" }} / ${scheduledToday.size} completed",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(active, key = { it.id }) { HabitCard(it, vm, onDelete = { deleting = it }) }
        // The longest daily run right now, shown as this week's seven squares.
        val best = active.mapNotNull { it.last30Days }.filter { it.streakUnit == "day" }.maxOfOrNull { it.currentStreak }
        if (best != null) {
            item {
                Panel {
                    Text("Your week", style = MaterialTheme.typography.titleMedium)
                    SevenDayStreak(best)
                }
            }
        }
        if (paused.isNotEmpty()) {
            item { SectionLabel("Paused") }
            items(paused, key = { it.id }) { HabitCard(it, vm, onDelete = { deleting = it }) }
        }
    }

    if (creating) HabitEditor(onDismiss = { creating = false }, onSave = { vm.create(it) { creating = false } })
    deleting?.let { h ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${h.name}\"?") },
            text = { Text("This removes the habit and its history. To keep the history, archive it instead.") },
            confirmButton = { TextButton(onClick = { vm.delete(h); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { vm.archive(h); deleting = null }) { Text("Archive instead") } },
        )
    }
}

@Composable
private fun HabitCard(h: Habit, vm: HabitsViewModel, onDelete: () -> Unit) {
    val state = h.today?.state ?: "not_scheduled"
    val logged = h.today?.log?.value ?: 0.0
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val fraction = when (state) { "done" -> 1f; "partial" -> (logged / h.targetValue).toFloat().coerceIn(0f, 1f); else -> 0f }
            if (state == "done") {
                Icon(Icons.Filled.CheckCircle, contentDescription = "${h.name}: ${stateLabel(state)}", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(26.dp))
            } else {
                ProgressRing(fraction, size = 24.dp, stroke = 2.dp, label = "${h.name}: ${stateLabel(state)}")
            }
            Column(Modifier.weight(1f)) {
                Text(h.name, style = MaterialTheme.typography.titleMedium)
                Text(scheduleText(h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            h.last30Days?.takeIf { it.currentStreak > 0 && h.status == "active" }?.let {
                Text(
                    "${it.currentStreak}${if (it.streakUnit == "day") "d" else "w"}",
                    style = MonoLabelStyle,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.semantics { contentDescription = "${plural(it.currentStreak, it.streakUnit, it.streakUnit + "s")} in a row" },
                )
            }
            var open by remember { mutableStateOf(false) }
            IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More for ${h.name}") }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                if (h.status == "active") DropdownMenuItem(text = { Text("Pause") }, onClick = { open = false; vm.pause(h) })
                else DropdownMenuItem(text = { Text("Resume") }, onClick = { open = false; vm.resume(h) })
                DropdownMenuItem(text = { Text("Archive") }, onClick = { open = false; vm.archive(h) })
                DropdownMenuItem(text = { Text("Delete…") }, onClick = { open = false; onDelete() })
            }
        }
        Text(habitProgressText(h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (h.status == "active" && state != "not_scheduled") {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    state == "done" || state == "skipped" -> {
                        Text(stateLabel(state), style = MaterialTheme.typography.labelLarge, color = if (state == "done") MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 4.dp))
                        TextButton(onClick = { vm.clear(h) }) { Text("Undo") }
                    }
                    h.measurement == "binary" -> {
                        TextButton(onClick = { vm.log(h, status = "skipped") }) { Text("Skip today") }
                        Row(Modifier.weight(1f)) {}
                        TextButton(onClick = { vm.log(h, value = 1.0) }) { Text("Done") }
                    }
                    else -> {
                        var amount by remember(h.id, logged) { mutableIntStateOf(logged.toInt()) }
                        Stepper(
                            if (h.measurement == "duration") "Minutes" else (h.targetUnit ?: "Count"),
                            amount, { amount = it }, 0..100_000, step = if (h.measurement == "duration") 5 else 1,
                            unit = "/ ${h.targetValue.toInt()}", modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { vm.log(h, value = amount.toDouble()) }) { Text("Save") }
                    }
                }
            }
        }
    }
}

private fun stateLabel(state: String) = when (state) {
    "done" -> "Done today"
    "partial" -> "Partly done"
    "skipped" -> "Skipped today"
    "pending" -> "Not yet today"
    else -> "Not scheduled today"
}

private fun scheduleText(h: Habit): String {
    val f = h.frequency
    val target = when (h.measurement) {
        "count" -> "${h.targetValue.toInt()} ${h.targetUnit ?: "times"}"
        "duration" -> "${h.targetValue.toInt()} min"
        else -> null
    }
    val schedule = when (f.type) {
        "weekdays" -> Dates.days(f.days.orEmpty())
        "times_per_week" -> "${f.count} times a week"
        else -> "Every day"
    }
    return listOfNotNull(target, schedule).joinToString(" · ")
}

@Composable
private fun HabitEditor(onDismiss: () -> Unit, onSave: (HabitDraft) -> Unit) {
    var d by remember { mutableStateOf(HabitDraft()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New habit", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(d.name, { d = d.copy(name = it.take(80)) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SectionLabel("How do you track it?")
            SingleChoice(listOf("binary", "count", "duration"), d.measurement, {
                when (it) { "binary" -> "Done or not"; "count" -> "A number"; else -> "Minutes" }
            }, { d = d.copy(measurement = it, target = if (it == "duration") 20 else if (it == "count") 5 else 1) })
            if (d.measurement != "binary") {
                Stepper("Daily target", d.target, { d = d.copy(target = it) }, 1..1000, step = if (d.measurement == "duration") 5 else 1, unit = if (d.measurement == "duration") "min" else "")
                if (d.measurement == "count") OutlinedTextField(d.unit, { d = d.copy(unit = it.take(20)) }, label = { Text("Unit, e.g. pages, glasses") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            SectionLabel("How often?")
            SingleChoice(listOf("daily", "weekdays", "times_per_week"), d.frequency, {
                when (it) { "daily" -> "Every day"; "weekdays" -> "Chosen days"; else -> "Times per week" }
            }, { d = d.copy(frequency = it) })
            when (d.frequency) {
                "weekdays" -> DaysPicker(d.days, { d = d.copy(days = it) })
                "times_per_week" -> Stepper("Times per week", d.timesPerWeek, { d = d.copy(timesPerWeek = it) }, 1..7)
            }
            PrimaryButton("Add habit", { onSave(d) }, Modifier.fillMaxWidth(), enabled = d.validate() == null)
        }
    }
}
