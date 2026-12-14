package app.ascend.feature.tasks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.ascend.designsystem.ChoiceBox
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.SectionHeader
import app.ascend.core.util.plural
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.data.TaskInstanceEntity
import app.ascend.core.util.Dates
import app.ascend.designsystem.AddButton
import app.ascend.designsystem.HeaderButton
import app.ascend.designsystem.DateDialog
import app.ascend.designsystem.DaysPicker
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.Stepper
import app.ascend.designsystem.SwitchRow
import app.ascend.designsystem.TimeField
import java.time.LocalDate

@Composable
fun TasksScreen(onStartFocus: (String, String) -> Unit, vm: TasksViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var editing by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var moveTarget by remember { mutableStateOf<TaskInstanceEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<TaskInstanceEntity?>(null) }

    fun menu(task: TaskInstanceEntity) = TaskMenu(
        onSkip = { vm.skip(task) },
        onTomorrow = { vm.reschedule(task, Dates.parse(task.date).plusDays(1).coerceAtLeast(LocalDate.now().plusDays(1))) },
        onPickDate = { moveTarget = task },
        onDuplicate = { vm.duplicate(task) },
        onDelete = { deleteTarget = task },
        onFocus = { onStartFocus(task.id, task.title) }.takeUnless { task.id.startsWith("local-") },
    )

    ScreenFrame(
        title = "Planner",
        overline = Dates.brief(ui.date),
        snackbar = snackbar,
        actions = {
            HeaderButton(Icons.Outlined.Search, if (searching) "Close search" else "Search tasks", onClick = { searching = !searching; if (!searching) vm.setFilters { copy(query = "") } })
            AddButton("New task", onClick = { editing = true })
        },
    ) {
        if (searching) {
            item {
                OutlinedTextField(
                    value = ui.filters.query,
                    onValueChange = { v -> vm.setFilters { copy(query = v.take(100)) } },
                    label = { Text("Search titles") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item { DateStrip(ui.date, vm::selectDate) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PRIORITIES.forEach { (key, label) ->
                    ChoiceBox(label, key in ui.filters.priorities, onClick = { vm.setFilters { copy(priorities = if (key in priorities) priorities - key else priorities + key) } })
                }
                ChoiceBox("Hide done", ui.filters.hideDone, onClick = { vm.setFilters { copy(hideDone = !hideDone) } })
            }
        }
        if (ui.pendingChanges > 0) item { InfoNotice("${plural(ui.pendingChanges, "change", "changes")} saved on this phone, waiting to sync.") }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.refresh() }) } }

        val results = ui.searchResults
        if (results != null) {
            item { SectionLabel("Search results") }
            if (results.isEmpty()) item { Text("No tasks match.", style = MaterialTheme.typography.bodyMedium) }
            items(results, key = { "s-" + it.id }) { TaskRow(it, { vm.toggle(it) }, menu(it), showDate = true) }
        } else {
            if (ui.overdue.isNotEmpty() && ui.date == LocalDate.now()) {
                item { SectionLabel("From earlier days") }
                items(ui.overdue, key = { "o-" + it.id }) { TaskRow(it, { vm.toggle(it) }, menu(it), showDate = true) }
                item { SectionLabel(Dates.friendly(ui.date)) }
            }
            item {
                SectionHeader("Tasks") {
                    val left = ui.items.count { it.status == "pending" }
                    Text(if (left == 0) "All done" else "$left remaining", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (ui.items.isEmpty()) {
                item {
                    EmptyState(
                        if (ui.filters.priorities.isEmpty() && !ui.filters.hideDone) "Nothing planned" else "Nothing matches these filters",
                        "Add a task for ${Dates.friendly(ui.date).lowercase()} with the New task button.",
                    )
                }
            }
            items(ui.items, key = { it.id }) { TaskRow(it, { vm.toggle(it) }, menu(it)) }
        }
    }

    if (editing) TaskEditorSheet(ui.date, onDismiss = { editing = false }, onSave = { draft -> vm.create(draft) { editing = false } })
    moveTarget?.let { task ->
        DateDialog(Dates.parse(task.date).plusDays(1), onPick = { vm.reschedule(task, it) }, onDismiss = { moveTarget = null })
    }
    deleteTarget?.let { task ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete \"${task.title}\"?") },
            text = { Text(if (task.recurring) "This removes the task and its future repeats. Past completions and points are kept." else "Past completions and points are kept.") },
            confirmButton = { TextButton(onClick = { vm.delete(task); deleteTarget = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}

/**
 * The week containing the selected day, Monday first, as seven equal boxes; the
 * selected day is filled purple. Pick date and Today sit underneath.
 */
@Composable
fun DateStrip(selected: LocalDate, onSelect: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val monday = selected.minusDays((selected.dayOfWeek.value - 1).toLong())
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (0L..6L).map { monday.plusDays(it) }.forEach { day ->
                val on = day == selected
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(day) })
                        .semantics { contentDescription = Dates.friendly(day) + if (day == today) ", today" else "" },
                    shape = MaterialTheme.shapes.medium,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                    border = if (on) null else BorderStroke(1.dp, if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val ink = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        Text(Dates.dayNarrow(day.dayOfWeek.value), style = MaterialTheme.typography.labelSmall, color = ink)
                        Text("${day.dayOfMonth}", style = MaterialTheme.typography.titleMedium.merge(NumericStyle), color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            QuietButton("Pick date", { picking = true })
            if (selected != today) QuietButton("Today", { onSelect(today) })
        }
    }
    if (picking) DateDialog(selected, onSelect, onDismiss = { picking = false })
}

@Composable
fun TaskEditorSheet(date: LocalDate, onDismiss: () -> Unit, onSave: (TaskDraft) -> Unit) {
    var draft by remember { mutableStateOf(TaskDraft(date = date)) }
    var pickingDate by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New task", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = draft.title,
                onValueChange = { draft = draft.copy(title = it.take(140)) },
                label = { Text("Title") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.description,
                onValueChange = { draft = draft.copy(description = it.take(2000)) },
                label = { Text("Notes (optional)") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            SectionLabel("Priority")
            SingleChoice(PRIORITIES.keys.toList(), draft.priority, { PRIORITIES.getValue(it) }, { draft = draft.copy(priority = it) })
            SectionLabel("Category")
            SingleChoice(CATEGORIES.keys.toList(), draft.category, { CATEGORIES.getValue(it) }, { draft = draft.copy(category = it) })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("Day")
                    QuietButton(Dates.friendly(draft.date), { pickingDate = true })
                }
                if (draft.startTime != null) {
                    TimeField("Time", draft.startTime!!, { draft = draft.copy(startTime = it) }, Modifier.weight(1f))
                } else {
                    QuietButton("Add a time", { draft = draft.copy(startTime = "18:00") }, Modifier.weight(1f))
                }
            }
            SwitchRow("Estimate how long it takes", draft.estimatedMinutes != null, { draft = draft.copy(estimatedMinutes = if (it) 30 else null) })
            draft.estimatedMinutes?.let { m -> Stepper("Minutes", m, { draft = draft.copy(estimatedMinutes = it) }, 5..720, step = 5) }
            SectionLabel("Repeat")
            SingleChoice(listOf("none", "daily", "weekdays", "weekly"), draft.repeat, {
                when (it) { "none" -> "Once"; "daily" -> "Every day"; "weekdays" -> "Weekdays"; else -> "Chosen days" }
            }, { draft = draft.copy(repeat = it, repeatDays = if (it == "weekly" && draft.repeatDays.isEmpty()) listOf(draft.date.dayOfWeek.value) else draft.repeatDays) })
            if (draft.repeat == "weekly") DaysPicker(draft.repeatDays, { draft = draft.copy(repeatDays = it) })
            draft.validate()?.takeIf { draft.title.isNotEmpty() }?.let { ErrorNotice(it) }
            PrimaryButton("Add task", { onSave(draft) }, Modifier.fillMaxWidth(), enabled = draft.validate() == null)
        }
    }
    if (pickingDate) DateDialog(draft.date, { draft = draft.copy(date = it) }, onDismiss = { pickingDate = false })
}

