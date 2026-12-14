package app.ascend.focus.ui

import app.ascend.core.util.plural
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import app.ascend.designsystem.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.util.minutesLabel
import app.ascend.core.util.percent
import app.ascend.designsystem.BarChart
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.NumericStyle
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.ProgressRing
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.ScreenFrame
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.Stat
import app.ascend.designsystem.Stepper
import app.ascend.focus.ActiveFocus
import app.ascend.focus.FocusMode
import app.ascend.focus.formatClock
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextAlign
import app.ascend.designsystem.ChoiceChips
import app.ascend.designsystem.OptionCard
import app.ascend.designsystem.SectionHeader
import app.ascend.designsystem.TimerStyle

@Composable
fun FocusScreen(taskInstanceId: String?, taskTitle: String?, vm: FocusViewModel = hiltViewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermissions() }

    val stats by vm.stats.collectAsStateWithLifecycle()
    val todayMinutes = stats?.perDay?.firstOrNull { it.date == java.time.LocalDate.now().toString() }?.minutes
    ScreenFrame(
        "Focus",
        subtitle = "Protect your attention",
        snackbar = snackbar,
        actions = { if (todayMinutes != null && todayMinutes > 0) Text("${minutesLabel(todayMinutes)} today", style = MaterialTheme.typography.bodyMedium.merge(NumericStyle), color = MaterialTheme.colorScheme.onSurfaceVariant) },
    ) {
        val s = session
        when {
            s != null && s.isRunning -> running(s, vm)
            s != null && !s.dismissed -> finished(s, vm)
            else -> setup(taskInstanceId, taskTitle, vm)
        }
    }
}

private fun LazyListScope.running(s: ActiveFocus, vm: FocusViewModel) {
    item {
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(s.clientSessionId) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
        val remaining = s.remainingSeconds(now)
        Panel(padding = 20.dp) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.focusMode.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                s.taskTitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
                TimerRing(
                    fraction = 1f - remaining / s.plannedSeconds.toFloat(),
                    label = "${remaining / 60} minutes left",
                ) {
                    Text(
                        formatClock(remaining),
                        style = TimerStyle,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Text("of ${minutesLabel(s.plannedSeconds / 60)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (s.blockedPackages.isNotEmpty()) {
                    Text(
                        "${plural(s.blockedPackages.size, "app", "apps")} paused · ${plural(s.blockedAttempts, "attempt", "attempts")} to open them",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    item { PermissionWarnings(s, vm) }
    item {
        val requested by vm.exitRequestedAt.collectAsStateWithLifecycle()
        val cooldown = vm.cooldownSeconds(s.focusMode)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (requested == null) {
                SecondaryButton(if (s.focusMode.strict) "I need to stop early" else "End session", {
                    if (cooldown == 0) { vm.requestExit(); vm.confirmExit() } else vm.requestExit()
                }, Modifier.fillMaxWidth())
            } else {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(requested) { while (true) { now = System.currentTimeMillis(); delay(250) } }
                val wait = (cooldown - ((now - requested!!) / 1000)).coerceAtLeast(0)
                Panel {
                    Text("Stopping early?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Take a breath first. If you still want to stop, you can in a moment. The session will be saved as ended early.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    PrimaryButton(if (wait > 0) "You can stop in $wait s" else "Stop the session", vm::confirmExit, Modifier.fillMaxWidth(), enabled = wait == 0L)
                    QuietButton("Keep going", vm::cancelExit, Modifier.fillMaxWidth())
                }
            }
            if (s.focusMode.strict) {
                var confirmEmergency by remember { mutableStateOf(false) }
                QuietButton("Emergency: stop now", { confirmEmergency = true }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                if (confirmEmergency) {
                    AlertDialog(
                        onDismissRequest = { confirmEmergency = false },
                        title = { Text("Stop immediately?") },
                        text = { Text("Use this if something urgent needs your phone. Calls and emergency services always work during focus, even without stopping.") },
                        confirmButton = { TextButton(onClick = { confirmEmergency = false; vm.emergencyExit() }) { Text("Stop now") } },
                        dismissButton = { TextButton(onClick = { confirmEmergency = false }) { Text("Keep going") } },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionWarnings(s: ActiveFocus, vm: FocusViewModel) {
    if (s.blockedPackages.isEmpty()) return
    val p by vm.permissions.collectAsStateWithLifecycle()
    val context = LocalContext.current
    if (!p.usageAccess) {
        ErrorNotice("Usage access is off, so blocked apps can't be detected right now. Turn it back on to keep them paused.")
        QuietButton("Open usage access settings", { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
    } else if (!p.overlay) {
        InfoNotice("Without \"display over other apps\", we can only count attempts, not cover blocked apps.")
        QuietButton("Allow display over other apps", {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        })
    }
}

private fun LazyListScope.finished(s: ActiveFocus, vm: FocusViewModel) {
    item {
        Panel {
            val completed = s.endStatus == "completed"
            Text(if (completed) "Session complete" else "Session ended early", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (completed) "${minutesLabel(s.plannedSeconds / 60)} of focus${s.taskTitle?.let { " on $it" } ?: ""}."
                else "You focused for ${minutesLabel(maxOf(1, s.elapsedSeconds(System.currentTimeMillis()) / 60))}. That still counts.",
                style = MaterialTheme.typography.bodyLarge,
            )
            if (s.blockedAttempts > 0) Text("You reached for a paused app ${plural(s.blockedAttempts, "time", "times")}.", style = MaterialTheme.typography.bodyMedium)
            SectionLabel("How focused did you feel?")
            SingleChoice((1..5).toList(), s.reflection, { listOf("", "Scattered", "Distracted", "Okay", "Focused", "Deep")[it] }, vm::reflect)
            if (!s.startSynced || !s.finishSynced) {
                Text("Saved on this phone. It syncs to your account automatically, even if you're offline now.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PrimaryButton("Done", vm::dismiss, Modifier.fillMaxWidth())
        }
    }
}

private fun LazyListScope.setup(taskInstanceId: String?, taskTitle: String?, vm: FocusViewModel) {
    item {
        val setup by vm.setup.collectAsStateWithLifecycle()
        val p by vm.permissions.collectAsStateWithLifecycle()
        val context = LocalContext.current
        var custom by remember { mutableStateOf(false) }
        var pickingApps by remember { mutableStateOf(false) }
        val modes = if (taskInstanceId != null) listOf(FocusMode.TaskLock, FocusMode.Strict, FocusMode.Standard)
        else listOf(FocusMode.Standard, FocusMode.Deep, FocusMode.Strict)
        LaunchedEffect(taskInstanceId) { if (taskInstanceId != null) vm.edit { copy(mode = FocusMode.TaskLock) } }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The timer card: what you're about to do, how long, and one button to start.
            Panel(padding = 20.dp) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ready to begin", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    Text(
                        taskTitle ?: setup.mode.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    TimerRing(fraction = 0f, label = "${minutesLabel(setup.minutes)} session") {
                        Text(formatClock(setup.minutes * 60), style = TimerStyle)
                        Text(setup.mode.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChoiceChips(
                        ActiveFocus.PRESET_MINUTES + listOf(-1),
                        setOf(if (custom) -1 else setup.minutes),
                        { if (it == -1) "Custom" else "${it}m" },
                        { m -> if (m == -1) custom = true else { custom = false; vm.edit { copy(minutes = m) } } },
                    )
                    if (custom) Stepper("Minutes", setup.minutes, { m -> vm.edit { copy(minutes = m) } }, ActiveFocus.MIN_MINUTES..ActiveFocus.MAX_MINUTES, step = 5)
                    PrimaryButton(
                        "Start ${minutesLabel(setup.minutes)}",
                        { vm.start(taskInstanceId, taskTitle) },
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        icon = Icons.Outlined.PlayArrow,
                    )
                }
            }

            SectionHeader("Mode")
            modes.forEach { m ->
                OptionCard(m.label, selected = setup.mode == m, onClick = { vm.edit { copy(mode = m) } }, detail = modeDescription(m))
            }

            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Apps to pause", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (setup.blocked.isEmpty()) "None chosen" else setup.blocked.joinToString { vm.label(it) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    QuietButton(if (setup.blocked.isEmpty()) "Choose apps" else "Change apps", { vm.loadApps(); pickingApps = true })
                }
                if (setup.blocked.isNotEmpty() && !p.usageAccess) {
                    InfoNotice("To pause apps, allow Usage access for Ascend. It only tells us which app is open; we never see what's inside it.")
                    QuietButton("Open usage access settings", { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
                } else if (setup.blocked.isNotEmpty() && !p.overlay) {
                    InfoNotice("Also allow \"display over other apps\" so the focus screen can appear over a paused app.")
                    QuietButton("Allow display over other apps", {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "Phone calls, emergency services, settings and your home screen are never paused.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (pickingApps) AppPicker(vm, onDismiss = { pickingApps = false })
    }
    item { StatsPanel(vm) }
}

@Composable
private fun StatsPanel(vm: FocusViewModel) {
    val stats by vm.stats.collectAsStateWithLifecycle()
    val s = stats ?: return
    Panel {
        Text("Last 7 days", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Focused", minutesLabel(s.focusMinutes), Modifier.weight(1f), accent = MaterialTheme.colorScheme.tertiary)
            Stat("Sessions", "${s.sessions}", Modifier.weight(1f))
            Stat("Finished", percent(s.completionRate), Modifier.weight(1f), accent = MaterialTheme.colorScheme.secondary)
        }
        if (s.perDay.isNotEmpty()) {
            BarChart(s.perDay.map { app.ascend.core.util.Dates.dayNarrow(java.time.LocalDate.parse(it.date).dayOfWeek.value) to it.minutes.toFloat() }, unit = "min")
        }
    }
}

@Composable
private fun AppPicker(vm: FocusViewModel, onDismiss: () -> Unit) {
    val apps by vm.installedApps.collectAsStateWithLifecycle()
    val setup by vm.setup.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apps to pause") },
        text = {
            val list = apps
            if (list == null) LoadingBlock()
            else androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                }
                items(list.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }, key = { it.packageName }) { app ->
                    val checked = app.packageName in setup.blocked
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) { on ->
                            vm.edit { copy(blocked = if (on) blocked + app.packageName else blocked - app.packageName) }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(app.label, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** The large timer dial: a hairline track, a blue arc for time spent, and the clock in the middle. */
@Composable
private fun TimerRing(fraction: Float, label: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.padding(vertical = 8.dp).size(216.dp), contentAlignment = Alignment.Center) {
        Surface(Modifier.matchParentSize(), shape = CircleShape, color = MaterialTheme.colorScheme.background) {}
        ProgressRing(fraction, size = 216.dp, stroke = 4.dp, label = label, color = MaterialTheme.colorScheme.tertiary)
        Column(horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

private fun modeDescription(mode: FocusMode) = when (mode) {
    FocusMode.Standard -> "A timer you can stop whenever you like."
    FocusMode.Deep -> "A longer, quieter session. Stopping is one tap."
    FocusMode.Strict -> "Chosen apps stay paused until the timer ends. Stopping early takes a 20-second pause to think it over."
    FocusMode.TaskLock -> "Stay with one task. Chosen apps stay paused, and stopping early takes a 20-second pause."
    FocusMode.Attention -> "A short attention practice."
}

