package app.ascend.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.network.Plan
import app.ascend.core.network.ProposedActivity
import app.ascend.core.util.Dates
import app.ascend.core.util.minutesLabel
import app.ascend.designsystem.DaysPicker
import app.ascend.designsystem.EmptyState
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.TimeField

@Composable
fun PlanScreen(firstPlan: Boolean, onApproved: () -> Unit, onBack: (() -> Unit)?, vm: PlanViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.load(generateIfMissing = firstPlan) }
    var confirmRegenerate by rememberSaveable { mutableStateOf(false) }

    ScreenFrame(title = if (firstPlan) "Your plan" else "Plan", onBack = onBack, subtitle = "Built from your answers. Edit anything.") {
        when {
            ui.loading -> item { LoadingBlock() }
            ui.generating -> item {
                Panel {
                    Text("Drafting your plan…", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "We're fitting your activities around your sleep and commitments. This can take up to a minute.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LoadingBlock()
                }
            }
            ui.draft != null -> draftReview(ui, ui.draft!!, vm, onApproved, onRegenerate = { confirmRegenerate = true })
            else -> {
                ui.active?.let { active -> activePlan(active) }
                item {
                    if (ui.active == null) EmptyState("No plan yet", "Generate a plan from your answers.")
                    SecondaryButton(if (ui.active == null) "Generate a plan" else "Draft a new plan", vm::generate, Modifier.fillMaxWidth())
                    if (ui.active != null) {
                        Text(
                            "Your current plan keeps running until you approve a new one. Tasks you added yourself are never removed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
        ui.error?.let { item { ErrorNotice(it, onRetry = { vm.load(generateIfMissing = firstPlan) }) } }
    }

    if (confirmRegenerate) {
        AlertDialog(
            onDismissRequest = { confirmRegenerate = false },
            title = { Text("Draft a new plan?") },
            text = { Text("This replaces the draft below, including any changes you made to it. An approved plan isn't affected.") },
            confirmButton = { TextButton(onClick = { confirmRegenerate = false; vm.generate() }) { Text("Draft again") } },
            dismissButton = { TextButton(onClick = { confirmRegenerate = false }) { Text("Keep this draft") } },
        )
    }
}

private fun LazyListScope.activePlan(plan: Plan) {
    item {
        Panel {
            Text("Current plan", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(plan.title, style = MaterialTheme.typography.titleLarge)
            Text(plan.summary, style = MaterialTheme.typography.bodyMedium)
        }
    }
    items(plan.proposal.activities, key = { "active-" + it.ref }) { ActivityRow(it) }
}

private fun LazyListScope.draftReview(ui: PlanUi, draft: Plan, vm: PlanViewModel, onApproved: () -> Unit, onRegenerate: () -> Unit) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (draft.source == "ai") "Drafted with AI from your answers" else "Built from your answers",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(draft.title, style = MaterialTheme.typography.headlineSmall)
            Text(draft.summary, style = MaterialTheme.typography.bodyLarge)
            Text(
                "You said you have about ${minutesLabel(draft.dailyAvailableMinutes)} free on a typical day. Nothing is scheduled until you approve.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (draft.warnings.conflicts.isNotEmpty()) {
        item {
            Panel {
                SectionLabel("What we had to adjust")
                draft.warnings.conflicts.forEach { c ->
                    Text(
                        "${Dates.dayShort(c.day)}: you asked for ${minutesLabel(c.requestedMinutes)}, but only ${minutesLabel(c.availableMinutes)} is free, " +
                            "so we planned ${minutesLabel(c.suggestedMinutes)}. ${c.reason}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
    if (draft.warnings.messages.isNotEmpty()) item { InfoNotice(draft.warnings.messages.joinToString("\n")) }
    item { SectionLabel("Activities") }
    items(ui.editing, key = { it.ref }) { activity -> EditableActivity(activity, vm) }
    if (ui.problems.isNotEmpty()) item { ErrorNotice(ui.problems.joinToString("\n")) }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.dirty) {
                SecondaryButton("Save changes", { vm.save() }, Modifier.fillMaxWidth(), enabled = !ui.saving)
                QuietButton("Undo my changes", vm::discardEdits, Modifier.fillMaxWidth())
            }
            PrimaryButton("Approve plan", { vm.approve(onApproved) }, Modifier.fillMaxWidth(), loading = ui.approving || ui.saving)
            QuietButton("Draft a different plan", onRegenerate, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ActivityRow(a: ProposedActivity) {
    Panel {
        Text(a.name, style = MaterialTheme.typography.titleMedium)
        Text("${Dates.clock(a.startTime)}–${Dates.clock(a.endTime)} · ${Dates.days(a.days)}", style = MaterialTheme.typography.bodyMedium)
        if (a.description.isNotBlank()) Text(a.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EditableActivity(a: ProposedActivity, vm: PlanViewModel) {
    var editing by rememberSaveable(a.ref) { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(a.name, style = MaterialTheme.typography.titleMedium)
                Text("${Dates.clock(a.startTime)}–${Dates.clock(a.endTime)} · ${Dates.days(a.days)}", style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { editing = !editing }) { Icon(Icons.Outlined.Edit, contentDescription = "Change ${a.name}") }
            IconButton(onClick = { vm.removeActivity(a.ref) }) { Icon(Icons.Outlined.Delete, contentDescription = "Remove ${a.name}") }
        }
        if (a.description.isNotBlank()) Text(a.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (editing) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Starts", a.startTime, { v -> vm.editActivity(a.ref) { copy(startTime = v) } }, Modifier.weight(1f))
                TimeField("Ends", a.endTime, { v -> vm.editActivity(a.ref) { copy(endTime = v) } }, Modifier.weight(1f))
            }
            DaysPicker(a.days, { v -> vm.editActivity(a.ref) { copy(days = v) } })
        }
    }
}
