package app.groundwork.feature.tasks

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
import androidx.compose.material3.OutlinedTextField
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
import app.groundwork.core.data.TaskInstanceEntity
import app.groundwork.core.util.Dates
import app.groundwork.designsystem.DateDialog
import app.groundwork.designsystem.DaysPicker
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.InfoNotice
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.SectionLabel
import app.groundwork.designsystem.SingleChoice
import app.groundwork.designsystem.Stepper
import app.groundwork.designsystem.SwitchRow
import app.groundwork.designsystem.TimeField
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
        title = "Tasks",
        snackbar = snackbar,
        actions = {
            IconButton(onClick = { searching = !searching; if (!searching) vm.setFilters { copy(query = "") } }) {
                Icon(Icons.Outlined.Search, contentDescription = if (searching) "Close search" else "Search tasks")
            }
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Outlined.Refresh, contentDescription = "Refresh") }
        },
        floatingAction = {
            ExtendedFloatingActionButton(onClick = { editing = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New task") })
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
                    FilterChip(
                        selected = key in ui.filters.priorities,
                        onClick = { vm.setFilters { copy(priorities = if (key in priorities) priorities - key else priorities + key) } },
                        label = { Text(label) },
                    )
                }
                FilterChip(selected = ui.filters.hideDone, onClick = { vm.setFilters { copy(hideDone = !hideDone) } }, label = { Text("Hide done") })
            }
        }
        if (ui.pendingChanges > 0) item { InfoNotice("${ui.pendingChanges} change(s) saved on this phone, waiting to sync.") }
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

@Composable
fun DateStrip(selected: LocalDate, onSelect: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val start = selected.minusDays(3)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        (0L..6L).map { start.plusDays(it) }.forEach { day ->
            FilterChip(
                selected = day == selected,
                onClick = { onSelect(day) },
                label = {
                    Column(Modifier.width(36.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(Dates.dayShort(day.dayOfWeek.value), style = MaterialTheme.typography.labelSmall)
                        Text("${day.dayOfMonth}", style = MaterialTheme.typography.titleMedium)
                    }
                },
                modifier = Modifier.heightIn(min = 56.dp),
            )
        }
        TextButton(onClick = { picking = true }) { Text("Pick date") }
        if (selected != LocalDate.now()) TextButton(onClick = { onSelect(LocalDate.now()) }) { Text("Today") }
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

