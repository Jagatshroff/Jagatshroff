package app.groundwork.feature.goals

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.Goal
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.MilestonePatch
import app.groundwork.core.network.NewGoal
import app.groundwork.core.network.NewMilestone
import app.groundwork.core.network.ProgressBody
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.util.Dates
import app.groundwork.designsystem.DateDialog
import app.groundwork.designsystem.EmptyState
import app.groundwork.designsystem.ErrorNotice
import app.groundwork.designsystem.LoadingBlock
import app.groundwork.designsystem.Panel
import app.groundwork.designsystem.PrimaryButton
import app.groundwork.designsystem.QuietButton
import app.groundwork.designsystem.ScreenFrame
import app.groundwork.designsystem.SectionLabel
import app.groundwork.designsystem.SingleChoice
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val GOAL_CATEGORIES = linkedMapOf(
    "academic" to "Academic", "fitness" to "Fitness", "personal_development" to "Personal growth", "career" to "Career",
    "financial" to "Money", "creative" to "Creative", "reading" to "Reading", "skill" to "Skill", "other" to "Other",
)

data class GoalsUi(val loading: Boolean = true, val goals: List<Goal> = emptyList(), val error: String? = null)

@HiltViewModel
class GoalsViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(GoalsUi())
    val ui = _ui.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init { load() }

    fun load() = viewModelScope.launch {
        apiCall { api.goals() }.fold(
            onSuccess = { g -> _ui.update { it.copy(loading = false, goals = g.goals, error = null) } },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }

    fun setProgress(goal: Goal, value: Double) = perform { api.goalProgress(goal.id, ProgressBody(value)) }
    fun toggleMilestone(id: String, completed: Boolean) = perform { api.updateMilestone(id, MilestonePatch(completed)) }
    fun delete(goal: Goal) = perform { api.deleteGoal(goal.id) }
    fun create(goal: NewGoal, done: () -> Unit) = perform { api.createGoal(goal); done() }

    private fun perform(block: suspend () -> Unit) = viewModelScope.launch {
        apiCall { block() }.fold(onSuccess = { load() }, onFailure = { e -> messages.tryEmit(e.failure.message) })
    }
}

@Composable
fun GoalsScreen(onBack: () -> Unit, vm: GoalsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    var creating by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf<Goal?>(null) }
    var deleting by remember { mutableStateOf<Goal?>(null) }

    ScreenFrame(
        "Goals", onBack = onBack, snackbar = snackbar,
        floatingAction = { ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New goal") }) },
    ) {
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        if (!ui.loading && ui.goals.isEmpty() && ui.error == null) item { EmptyState("No goals yet", "A goal gives your tasks and habits a direction. Add one with milestones or a number to reach.") }
        items(ui.goals, key = { it.id }) { g ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(GOAL_CATEGORIES[g.category], g.deadline?.let { "by ${Dates.friendly(Dates.parse(it))}" }, "past its date".takeIf { g.overdue }, "achieved".takeIf { g.status == "completed" })
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (g.overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { deleting = g }) { Icon(Icons.Outlined.Delete, contentDescription = "Delete ${g.name}") }
                }
                g.progress?.let { p ->
                    LinearProgressIndicator(progress = { p.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Text(
                        when (g.measurement) {
                            "milestones" -> "${g.milestones.count { it.completedAt != null }} of ${g.milestones.size} milestones"
                            "percent" -> "${g.currentValue.toInt()}%"
                            else -> "${fmt(g.currentValue)} of ${fmt(g.targetValue ?: 0.0)} ${g.unit.orEmpty()}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                g.milestones.forEach { m ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = m.completedAt != null, onCheckedChange = { vm.toggleMilestone(m.id, it) })
                        Text(m.title + (m.targetDate?.let { " · ${Dates.friendly(Dates.parse(it))}" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (g.measurement != "milestones") QuietButton("Update progress", { updating = g })
            }
        }
    }

    if (creating) GoalEditor(onDismiss = { creating = false }, onSave = { vm.create(it) { creating = false } })
    updating?.let { g ->
        var text by remember { mutableStateOf(fmt(g.currentValue)) }
        val value = text.toDoubleOrNull()
        AlertDialog(
            onDismissRequest = { updating = null },
            title = { Text("Where are you now?") },
            text = {
                OutlinedTextField(
                    text, { text = it.take(12) },
                    label = { Text(if (g.measurement == "percent") "Percent done" else "Current ${g.unit ?: "value"}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
                )
            },
            confirmButton = { TextButton(enabled = value != null && value >= 0, onClick = { vm.setProgress(g, value!!); updating = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { updating = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { g ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${g.name}?") },
            text = { Text("Its milestones and progress history are removed too.") },
            confirmButton = { TextButton(onClick = { vm.delete(g); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toLong().toString() else "%.1f".format(v)

@Composable
private fun GoalEditor(onDismiss: () -> Unit, onSave: (NewGoal) -> Unit) {
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("personal_development") }
    var measurement by remember { mutableStateOf("milestones") }
    var target by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    var deadline by remember { mutableStateOf<LocalDate?>(null) }
    var picking by remember { mutableStateOf(false) }
    var milestones by remember { mutableStateOf(listOf("")) }
    val problem = when {
        name.isBlank() -> "Name the goal."
        measurement == "numeric" && (target.toDoubleOrNull() ?: 0.0) <= 0 -> "Set a number to reach."
        measurement == "milestones" && milestones.none { it.isNotBlank() } -> "Add at least one milestone."
        else -> null
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New goal", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it.take(100) }, label = { Text("Goal") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SectionLabel("Area")
            SingleChoice(GOAL_CATEGORIES.keys.toList(), category, { GOAL_CATEGORIES.getValue(it) }, { category = it })
            SectionLabel("Track it by")
            SingleChoice(listOf("milestones", "numeric", "percent"), measurement, {
                when (it) { "milestones" -> "Milestones"; "numeric" -> "A number"; else -> "Percent" }
            }, { measurement = it })
            when (measurement) {
                "numeric" -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(target, { target = it.take(12) }, label = { Text("Target") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(unit, { unit = it.take(20) }, label = { Text("Unit") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                "milestones" -> {
                    milestones.forEachIndexed { i, m ->
                        OutlinedTextField(m, { v -> milestones = milestones.toMutableList().also { it[i] = v.take(100) } },
                            label = { Text("Milestone ${i + 1}") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (milestones.size < 20) QuietButton("Add milestone", { milestones = milestones + "" })
                }
            }
            QuietButton(deadline?.let { "Target date: ${Dates.friendly(it)}" } ?: "Add a target date (optional)", { picking = true })
            PrimaryButton("Add goal", {
                onSave(
                    NewGoal(
                        id = UUID.randomUUID().toString(), name = name.trim(), category = category, measurement = measurement,
                        targetValue = when (measurement) { "numeric" -> target.toDoubleOrNull(); "percent" -> 100.0; else -> null },
                        unit = unit.trim().ifEmpty { null }.takeIf { measurement == "numeric" },
                        deadline = deadline?.toString(),
                        milestones = if (measurement == "milestones") milestones.filter { it.isNotBlank() }.map { NewMilestone(it.trim()) } else emptyList(),
                    ),
                )
            }, Modifier.fillMaxWidth(), enabled = problem == null)
        }
    }
    if (picking) DateDialog(deadline ?: LocalDate.now().plusMonths(1), { deadline = it }, onDismiss = { picking = false })
}
