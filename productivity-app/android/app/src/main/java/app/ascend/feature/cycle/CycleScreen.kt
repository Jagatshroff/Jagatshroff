package app.ascend.feature.cycle

import app.ascend.core.util.plural
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ascend.core.network.CycleGoal
import app.ascend.core.network.CycleInsights
import app.ascend.core.network.AscendApi
import app.ascend.core.network.NewCycleGoal
import app.ascend.core.network.NewCycleLog
import app.ascend.core.network.NewTrigger
import app.ascend.core.network.apiCall
import app.ascend.core.network.failure
import app.ascend.core.util.percent
import app.ascend.designsystem.SecureScreen
import app.ascend.designsystem.ChoiceChips
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.Stat
import app.ascend.designsystem.Stepper
import app.ascend.focus.formatClock
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val TRIGGER_KINDS = linkedMapOf(
    "boredom" to "Boredom", "stress" to "Stress", "loneliness" to "Loneliness", "procrastination" to "Avoiding something",
    "late_night" to "Late at night", "specific_app" to "A particular app", "situation" to "A situation", "other" to "Something else",
)
val TOOLS = linkedMapOf(
    "delay_timer" to "Wait 10 minutes", "breathing" to "Breathe slowly", "alternative_activity" to "Do something else",
    "goal_reminder" to "Remember why", "reflection" to "Write it down",
)

data class CycleUi(
    val loading: Boolean = true,
    val goals: List<CycleGoal> = emptyList(),
    val selected: String? = null,
    val insights: CycleInsights? = null,
    val error: String? = null,
) {
    val goal: CycleGoal? get() = goals.firstOrNull { it.id == selected } ?: goals.firstOrNull()
}

@HiltViewModel
class CycleViewModel @Inject constructor(private val api: AscendApi) : ViewModel() {
    private val _ui = MutableStateFlow(CycleUi())
    val ui = _ui.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 4)

    init { load() }

    fun load() = viewModelScope.launch {
        apiCall { api.cycleGoals() }.fold(
            onSuccess = { g ->
                _ui.update { it.copy(loading = false, goals = g.goals.filter { x -> x.status != "archived" }, error = null) }
                loadInsights()
            },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }

    fun select(id: String) { _ui.update { it.copy(selected = id, insights = null) }; loadInsights() }

    private fun loadInsights() = viewModelScope.launch {
        val goal = _ui.value.goal ?: return@launch
        apiCall { api.cycleInsights(goal.id) }.onSuccess { i -> _ui.update { it.copy(insights = i) } }
    }

    fun log(kind: String, intensity: Int?, triggerIds: List<String>, tool: String?, note: String?, done: () -> Unit) {
        val goal = _ui.value.goal ?: return
        viewModelScope.launch {
            val body = NewCycleLog(UUID.randomUUID().toString(), kind, Instant.now().toString(), intensity, triggerIds, tool, note?.trim()?.ifEmpty { null })
            apiCall { api.logCycle(goal.id, body) }.fold(
                onSuccess = {
                    done()
                    messages.tryEmit(
                        when (kind) {
                            "resisted" -> "Logged. That urge passed without you acting on it."
                            "lapse" -> "Logged. A lapse is information, not failure. What helped before can help again."
                            else -> "Logged."
                        },
                    )
                    load()
                },
                onFailure = { e -> messages.tryEmit(e.failure.message) },
            )
        }
    }

    fun create(label: String, approach: String, limit: Int?, triggers: List<String>, done: () -> Unit) = viewModelScope.launch {
        apiCall { api.createCycleGoal(NewCycleGoal(label.trim(), approach, limit, triggers.map { NewTrigger(it) })) }.fold(
            onSuccess = { g -> done(); _ui.update { it.copy(selected = g.id) }; load() },
            onFailure = { e -> messages.tryEmit(e.failure.message) },
        )
    }

    fun deleteEverything() = viewModelScope.launch {
        apiCall { api.deleteAllCycleData() }.fold(
            onSuccess = { _ui.value = CycleUi(loading = false); messages.tryEmit("All Break the Cycle data was deleted.") },
            onFailure = { e -> messages.tryEmit(e.failure.message) },
        )
    }
}

@Composable
fun CycleScreen(onBack: () -> Unit, vm: CycleViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    SecureScreen()
    var creating by remember { mutableStateOf(false) }
    var urge by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    ScreenFrame("Break the Cycle", onBack = onBack, snackbar = snackbar, subtitle = "Private, at your own pace") {
        item {
            InfoNotice(
                "This space is private. It isn't part of your reports, the leaderboard or challenges, and what you write is encrypted. " +
                    "You can delete all of it at any time.",
            )
        }
        if (ui.loading) item { LoadingBlock() }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load() }) } }
        val goal = ui.goal
        if (!ui.loading && goal == null && ui.error == null) {
            item {
                EmptyState(
                    "Change a habit, at your pace",
                    "Name a habit you'd like to reduce or stop. When an urge comes, you'll have a few simple tools to ride it out.",
                ) { PrimaryButton("Get started", { creating = true }) }
            }
        }
        if (goal != null) {
            if (ui.goals.size > 1) item { SingleChoice(ui.goals.map { it.id }, goal.id, { id -> ui.goals.first { it.id == id }.label ?: "Habit" }, vm::select) }
            item {
                Panel {
                    Text(goal.label ?: "Your habit", style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (goal.approach == "stop") "Goal: stop" else "Goal: reduce" + (goal.dailyLimit?.let { " to $it a day" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Stat("Urges today", "${goal.today["urge"] ?: 0}")
                        Stat("Resisted", "${goal.today["resisted"] ?: 0}")
                        Stat("Lapses", "${goal.today["lapse"] ?: 0}")
                    }
                    PrimaryButton("I'm having an urge", { urge = true }, Modifier.fillMaxWidth())
                }
            }
            ui.insights?.let { i ->
                item {
                    Panel {
                        SectionLabel("Last 30 days")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Stat("Resisted", percent(i.resistanceRate))
                            Stat("Since last lapse", i.daysSinceLastLapse?.let { plural(it, "day", "days") } ?: "—")
                            Stat("Longest run", plural(i.longestLapseFreeDays, "day", "days"))
                        }
                        i.messages.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            item { QuietButton("Add another habit", { creating = true }) }
        }
        item {
            Text(
                "This isn't a medical or treatment service. If a habit is affecting your health or safety, please talk to someone you trust or a professional.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            QuietButton("Delete all Break the Cycle data", { confirmDelete = true })
        }
    }

    if (creating) CreateSheet(onDismiss = { creating = false }, onSave = { label, approach, limit, triggers -> vm.create(label, approach, limit, triggers) { creating = false } })
    if (urge && ui.goal != null) UrgeSheet(ui.goal!!, onDismiss = { urge = false }, vm = vm)
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete everything here?") },
            text = { Text("This permanently deletes your habits, logs, triggers and notes in Break the Cycle. It can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteEverything() }) { Text("Delete all") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CreateSheet(onDismiss: () -> Unit, onSave: (String, String, Int?, List<String>) -> Unit) {
    var label by remember { mutableStateOf("") }
    var approach by remember { mutableStateOf("reduce") }
    var limit by remember { mutableIntStateOf(3) }
    var triggers by remember { mutableStateOf(setOf<String>()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("What would you like to change?", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(label, { label = it.take(80) }, label = { Text("In your own words") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Only you can see this. It's stored encrypted.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoice(listOf("reduce", "stop"), approach, { if (it == "reduce") "Cut down" else "Stop" }, { approach = it })
            if (approach == "reduce") Stepper("Most times a day", limit, { limit = it }, 0..100)
            SectionLabel("When does it usually happen?")
            ChoiceChips(TRIGGER_KINDS.keys.toList(), triggers, { TRIGGER_KINDS.getValue(it) }, { t -> triggers = if (t in triggers) triggers - t else triggers + t })
            PrimaryButton("Save", { onSave(label, approach, if (approach == "reduce") limit else null, triggers.toList()) }, Modifier.fillMaxWidth(), enabled = label.isNotBlank())
        }
    }
}

@Composable
private fun UrgeSheet(goal: CycleGoal, onDismiss: () -> Unit, vm: CycleViewModel) {
    var intensity by remember { mutableIntStateOf(3) }
    var triggerIds by remember { mutableStateOf(setOf<String>()) }
    var tool by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Urges rise and fall. Let's give this one some time.", style = MaterialTheme.typography.titleLarge)
            SectionLabel("How strong is it?")
            SingleChoice((1..5).toList(), intensity, { listOf("", "Faint", "Mild", "Medium", "Strong", "Very strong")[it] }, { intensity = it })
            if (goal.triggers.isNotEmpty()) {
                SectionLabel("What set it off?")
                ChoiceChips(goal.triggers.map { it.id }, triggerIds, { id -> goal.triggers.first { it.id == id }.let { t -> t.label ?: TRIGGER_KINDS[t.kind] ?: t.kind } },
                    { id -> triggerIds = if (id in triggerIds) triggerIds - id else triggerIds + id })
            }
            SectionLabel("Try one")
            SingleChoice(TOOLS.keys.toList(), tool, { TOOLS.getValue(it) }, { tool = it })
            when (tool) {
                "delay_timer" -> DelayTimer()
                "breathing" -> Breathing()
                "alternative_activity" -> InfoNotice("Stand up and change rooms, drink a glass of water, message a friend, or take a 5-minute walk.")
                "goal_reminder" -> InfoNotice("You chose this because it matters to you: \"${goal.label ?: "your goal"}\". You don't have to win the whole day, just this moment.")
                "reflection" -> OutlinedTextField(note, { note = it.take(500) }, label = { Text("What's going on? (private)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
            Text("When you're ready:", style = MaterialTheme.typography.bodyMedium)
            PrimaryButton("It passed. I didn't act on it", { vm.log("resisted", intensity, triggerIds.toList(), tool, note, onDismiss) }, Modifier.fillMaxWidth())
            SecondaryButton("I gave in this time", { vm.log("lapse", intensity, triggerIds.toList(), tool, note, onDismiss) }, Modifier.fillMaxWidth())
            QuietButton("Just note the urge", { vm.log("urge", intensity, triggerIds.toList(), tool, note, onDismiss) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun DelayTimer() {
    var left by remember { mutableIntStateOf(600) }
    LaunchedEffect(Unit) { while (left > 0) { delay(1_000); left-- } }
    Panel {
        Text(formatClock(left), style = MaterialTheme.typography.displaySmall.merge(NumericStyle), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Text(if (left > 0) "Most urges fade within minutes. Do something else while this runs." else "Ten minutes. How does it feel now?", style = MaterialTheme.typography.bodyMedium)
    }
}

/** Slow breathing guide: in 4 s, hold 4 s, out 6 s. The circle grows and shrinks unless animations are reduced. */
@Composable
fun Breathing(modifier: Modifier = Modifier) {
    var phase by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            phase = 0; delay(4_000); phase = 1; delay(4_000); phase = 2; delay(6_000)
        }
    }
    val target = when (phase) { 0 -> 1f; 1 -> 1f; else -> 0.6f }
    val reduceMotion = app.ascend.designsystem.rememberReduceMotion()
    val scale by animateFloatAsState(target, tween(if (phase == 2) 6_000 else 4_000), label = "breath")
    Panel(modifier) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Surface(Modifier.size(120.dp).scale(if (reduceMotion) 1f else scale), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {}
            Text(
                when (phase) { 0 -> "Breathe in"; 1 -> "Hold"; else -> "Breathe out" },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
