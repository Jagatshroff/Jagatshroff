package app.groundwork.feature.routines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.LogStatus
import app.groundwork.core.network.NewActivity
import app.groundwork.core.network.NewRoutine
import app.groundwork.core.network.Routine
import app.groundwork.core.network.RoutineActivity
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.util.Dates
import app.groundwork.designsystem.DaysPicker
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.TimeField
import app.groundwork.feature.onboarding.SectionCheck
import app.groundwork.feature.tasks.DateStrip
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RoutinesUi(val date: LocalDate = LocalDate.now(), val loading: Boolean = true, val routines: List<Routine> = emptyList(), val error: String? = null)

@HiltViewModel
class RoutinesViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(RoutinesUi())
    val ui = _ui.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init { load() }

    fun select(date: LocalDate) { _ui.update { it.copy(date = date) }; load() }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = it.routines.isEmpty(), error = null) }
        apiCall { api.routines(_ui.value.date.toString()) }.fold(
            onSuccess = { day -> _ui.update { it.copy(loading = false, routines = day.routines) } },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }

    fun log(a: RoutineActivity, status: String?) = perform {
        val date = _ui.value.date.toString()
        if (status == null) api.clearActivityLog(a.id, date) else api.logActivity(a.id, date, LogStatus(status))
    }

    fun addRoutine(name: String) = perform { api.createRoutine(NewRoutine(name.trim())) }
    fun deleteRoutine(r: Routine) = perform { api.deleteRoutine(r.id) }
    fun deleteActivity(a: RoutineActivity) = perform { api.deleteActivity(a.id) }
    fun addActivity(routineId: String, body: NewActivity, done: () -> Unit) = perform { api.addActivity(routineId, body); done() }

    private fun perform(block: suspend () -> Unit) = viewModelScope.launch {
        apiCall { block() }.fold(onSuccess = { load() }, onFailure = { e -> messages.tryEmit(e.failure.message) })
    }
}

@Composable
fun RoutinesScreen(onBack: () -> Unit, vm: RoutinesViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var addingTo by remember { mutableStateOf<Routine?>(null) }
    var newRoutine by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Routine?>(null) }
    val isPast = ui.date.isBefore(LocalDate.now().minusDays(30))
    val isFuture = ui.date.isAfter(LocalDate.now())

    ScreenFrame(
        title = "Routines",
        onBack = onBack,
        snackbar = snackbar,
        floatingAction = { ExtendedFloatingActionButton(onClick = { newRoutine = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New routine") }) },
    ) {
        item { DateStrip(ui.date, vm::select) }
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        if (!ui.loading && ui.routines.isEmpty() && ui.error == null) item { EmptyState("No routines", "Routines group activities you repeat, like a morning or study routine.") }
        items(ui.routines, key = { it.id }) { r ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        if (r.fromPlan) Text("From your plan", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { removing = r }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${r.name}") }
                }
                val today = r.activities.filter { it.scheduledOnDate }
                if (today.isEmpty()) Text("Nothing scheduled on this day.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                today.forEach { a ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.bodyLarge)
                            Text("${Dates.clock(a.startTime)}–${Dates.clock(a.endTime)} · ${Dates.days(a.days)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!isPast && !isFuture) {
                            when (a.statusOnDate) {
                                "pending" -> {
                                    TextButton(onClick = { vm.log(a, "skipped") }) { Text("Skip") }
                                    TextButton(onClick = { vm.log(a, "completed") }) { Text("Done") }
                                }
                                else -> TextButton(onClick = { vm.log(a, null) }) { Text(if (a.statusOnDate == "completed") "Done · undo" else "Skipped · undo") }
                            }
                        }
                        IconButton(onClick = { vm.deleteActivity(a) }) { Icon(Icons.Outlined.Delete, contentDescription = "Remove ${a.name}") }
                    }
                }
                QuietButton("Add activity", { addingTo = r })
            }
        }
    }

    if (newRoutine) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newRoutine = false },
            title = { Text("New routine") },
            text = { OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.addRoutine(name); newRoutine = false }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { newRoutine = false }) { Text("Cancel") } },
        )
    }
    removing?.let { r ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete ${r.name}?") },
            text = { Text("Its activities stop appearing. What you already logged stays in your reports.") },
            confirmButton = { TextButton(onClick = { vm.deleteRoutine(r); removing = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    addingTo?.let { r -> ActivityEditor(onDismiss = { addingTo = null }, onSave = { vm.addActivity(r.id, it) { addingTo = null } }) }
}

@Composable
private fun ActivityEditor(onDismiss: () -> Unit, onSave: (NewActivity) -> Unit) {
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("07:00") }
    var end by remember { mutableStateOf("07:30") }
    var days by remember { mutableStateOf(listOf(1, 2, 3, 4, 5, 6, 7)) }
    val problem = when {
        name.isBlank() -> "Name the activity."
        SectionCheck.minutes(end) <= SectionCheck.minutes(start) -> "The end must be after the start."
        days.isEmpty() -> "Pick at least one day."
        else -> null
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New activity", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it.take(80) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Starts", start, { start = it }, Modifier.weight(1f))
                TimeField("Ends", end, { end = it }, Modifier.weight(1f))
            }
            DaysPicker(days, { days = it })
            if (name.isNotEmpty()) problem?.let { ErrorNotice(it) }
            PrimaryButton("Add", { onSave(NewActivity(name.trim(), start, end, days)) }, Modifier.fillMaxWidth(), enabled = problem == null)
        }
    }
}
