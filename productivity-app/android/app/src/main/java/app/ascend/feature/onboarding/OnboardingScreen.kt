package app.ascend.feature.onboarding

import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.text.style.TextAlign
import app.ascend.designsystem.HeaderButton
import app.ascend.designsystem.ProgressBar
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.ascend.designsystem.OutlinedTextField
import app.ascend.designsystem.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ascend.core.util.Dates
import app.ascend.core.util.minutesLabel
import app.ascend.designsystem.DaysPicker
import app.ascend.designsystem.ErrorNotice
import app.ascend.designsystem.InfoNotice
import app.ascend.designsystem.LoadingBlock
import app.ascend.designsystem.Panel
import app.ascend.designsystem.PrimaryButton
import app.ascend.designsystem.QuietButton
import app.ascend.designsystem.SecondaryButton
import app.ascend.designsystem.SectionLabel
import app.ascend.designsystem.SingleChoice
import app.ascend.designsystem.Stepper
import app.ascend.designsystem.SwitchRow
import app.ascend.designsystem.TimeField
import app.ascend.designsystem.ChoiceChips
import kotlin.math.roundToInt

@Composable
fun OnboardingScreen(onFinished: () -> Unit, onSignOut: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (ui.loading) return LoadingBlock(Modifier.fillMaxSize())
    ui.loadError?.let {
        return Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            ErrorNotice(it, onRetry = vm::load)
            QuietButton("Sign out", onSignOut)
        }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        // As designed: back on the left, "Step 3 of 10" in the middle, skip on the right, then the bar.
        val steps = Section.entries.size + 1
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(96.dp)) {
                    if (ui.position > 0) HeaderButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", vm::back)
                }
                Text(
                    "Step ${ui.position + 1} of $steps",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(96.dp), contentAlignment = Alignment.CenterEnd) {
                    if (ui.section?.required == false) QuietButton("Skip", vm::skip, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            ProgressBar(
                ui.progress,
                Modifier.semantics { stateDescription = "Step ${ui.position + 1} of $steps" },
                color = if (ui.section == null) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                height = 4.dp,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val section = ui.section
                item {
                    Text(
                        section?.title ?: "Check your answers",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                    Text(
                        if (section == null) "Nothing is saved as a plan until you confirm. Every answer stays editable."
                        else if (section.required) "Required · Private to your account" else "Optional · Skip anything you'd rather not answer",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (section) {
                    Section.Profile -> profile(ui.answers, vm)
                    Section.Sleep -> sleep(ui.answers, vm)
                    Section.Commitments -> commitments(ui.answers, vm)
                    Section.Goals -> goals(ui.answers, vm)
                    Section.Availability -> availability(ui.answers, vm)
                    Section.Activities -> activities(ui.answers, vm)
                    Section.RoutineStyle -> routineStyle(ui.answers, vm)
                    Section.Challenges -> challenges(ui.answers, vm)
                    Section.Notifications -> item { NotificationsSection(ui.answers, vm) }
                    null -> review(ui, vm, onFinished)
                }
                if (ui.problems.isNotEmpty()) item { ErrorNotice(ui.problems.joinToString("\n")) }
            }
        }
        if (ui.section != null) {
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                PrimaryButton("Continue", vm::next, Modifier.fillMaxWidth(), loading = ui.saving)
            }
        }
    }
}

private fun LazyListScope.profile(a: Answers, vm: OnboardingViewModel) {
    item {
        OutlinedTextField(
            value = a.profile.displayName,
            onValueChange = { v -> vm.edit { copy(profile = profile.copy(displayName = v.take(60))) } },
            label = { Text("What should we call you?") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    item {
        SectionLabel("Age range")
        SingleChoice(AGE_RANGES, a.profile.ageRange.ifEmpty { null }, { it }, { v -> vm.edit { copy(profile = profile.copy(ageRange = v)) } })
        Text(
            "Used to keep suggestions age-appropriate. It's never shown to other people.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    item {
        InfoNotice("Time zone: ${a.profile.timeZone}. Your days and streaks follow this zone.")
    }
}

private fun LazyListScope.sleep(a: Answers, vm: OnboardingViewModel) {
    item { Text("When do you usually wake up and go to sleep?", style = MaterialTheme.typography.bodyLarge) }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TimeField("Wake up", a.sleep.usual.wake, { v -> vm.edit { copy(sleep = sleep.copy(usual = sleep.usual.copy(wake = v))) } }, Modifier.weight(1f))
            TimeField("Sleep", a.sleep.usual.sleep, { v -> vm.edit { copy(sleep = sleep.copy(usual = sleep.usual.copy(sleep = v))) } }, Modifier.weight(1f))
        }
    }
    item {
        SectionLabel("On these days")
        DaysPicker(a.sleep.usualDays, { v -> vm.edit { copy(sleep = sleep.copy(usualDays = v)) } })
    }
    if (a.sleep.usualDays.size < 7) {
        item {
            val alt = a.sleep.alternate ?: SleepWindow("08:30", "23:30")
            SectionLabel("On the other days")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Wake up", alt.wake, { v -> vm.edit { copy(sleep = sleep.copy(alternate = alt.copy(wake = v))) } }, Modifier.weight(1f))
                TimeField("Sleep", alt.sleep, { v -> vm.edit { copy(sleep = sleep.copy(alternate = alt.copy(sleep = v))) } }, Modifier.weight(1f))
            }
        }
    }
    item {
        SectionLabel("How much sleep are you aiming for?")
        val hours = a.sleep.sleepGoalHours
        Text("${if (hours % 1.0 == 0.0) hours.toInt().toString() else hours.toString()} hours", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = hours.toFloat(),
            onValueChange = { v -> vm.edit { copy(sleep = sleep.copy(sleepGoalHours = (v * 2).roundToInt() / 2.0)) } },
            valueRange = 4f..12f,
            steps = 15,
        )
    }
}

private fun LazyListScope.commitments(a: Answers, vm: OnboardingViewModel) {
    item {
        Text(
            "Add things with fixed times, like school, work or classes. Your plan will work around them. Leave this empty if you have none.",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    itemsIndexed(a.commitments.items) { index, c ->
        fun update(t: Commitment.() -> Commitment) = vm.edit {
            copy(commitments = commitments.copy(items = commitments.items.toMutableList().also { it[index] = it[index].t() }))
        }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = c.name,
                    onValueChange = { v -> update { copy(name = v.take(80)) } },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { vm.edit { copy(commitments = commitments.copy(items = commitments.items.filterIndexed { i, _ -> i != index })) } }) {
                    Icon(Icons.Outlined.Delete, contentDescription = "Remove ${c.name.ifBlank { "commitment" }}")
                }
            }
            SingleChoice(COMMITMENT_KINDS.keys.toList(), c.kind, { COMMITMENT_KINDS.getValue(it) }, { v -> update { copy(kind = v) } })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("Starts", c.start, { v -> update { copy(start = v) } }, Modifier.weight(1f))
                TimeField("Ends", c.end, { v -> update { copy(end = v) } }, Modifier.weight(1f))
            }
            DaysPicker(c.days, { v -> update { copy(days = v) } })
            Stepper("Travel time each way", c.travelMinutes, { v -> update { copy(travelMinutes = v) } }, 0..240, step = 5, unit = "min")
        }
    }
    item {
        SecondaryButton(
            if (a.commitments.items.isEmpty()) "Add a commitment" else "Add another",
            { vm.edit { copy(commitments = commitments.copy(items = commitments.items + Commitment())) } },
            Modifier.fillMaxWidth(),
            enabled = a.commitments.items.size < 30,
        )
    }
}

private fun LazyListScope.goals(a: Answers, vm: OnboardingViewModel) {
    item {
        SectionLabel("What do you want to improve?")
        ChoiceChips(
            GOAL_CATEGORIES.keys.toList(),
            a.goals.selected.map { it.category }.toSet(),
            { GOAL_CATEGORIES.getValue(it) },
            { cat ->
                vm.edit {
                    val has = goals.selected.any { it.category == cat }
                    val selected = if (has) goals.selected.filterNot { it.category == cat } else goals.selected + GoalChoice(cat, GOAL_CATEGORIES.getValue(cat))
                    val primary = goals.primary?.takeIf { p -> selected.any { it.matches(p) } } ?: selected.singleOrNull()
                    copy(goals = GoalsAnswers(selected, primary))
                }
            },
        )
    }
    a.goals.selected.firstOrNull { it.category == "other" }?.let { other ->
        item {
            OutlinedTextField(
                value = other.label,
                onValueChange = { v ->
                    vm.edit {
                        val updated = goals.selected.map { if (it.category == "other") it.copy(label = v.take(80)) else it }
                        val primary = if (goals.primary?.category == "other") goals.primary.copy(label = v.take(80)) else goals.primary
                        copy(goals = GoalsAnswers(updated, primary))
                    }
                },
                label = { Text("Describe it") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (a.goals.selected.size > 1) {
        item {
            SectionLabel("Which matters most right now?")
            SingleChoice(a.goals.selected, a.goals.selected.firstOrNull { it.matches(a.goals.primary) }, { it.label }, { v -> vm.edit { copy(goals = goals.copy(primary = v)) } })
        }
    }
}

private fun LazyListScope.availability(a: Answers, vm: OnboardingViewModel) {
    item {
        SectionLabel("On a typical day, how much free time could you give to your goals?")
        Text(minutesLabel(a.availability.dailyMinutes), style = MaterialTheme.typography.titleMedium)
        Slider(
            value = a.availability.dailyMinutes.toFloat(),
            onValueChange = { v -> vm.edit { copy(availability = availability.copy(dailyMinutes = ((v / 5).roundToInt() * 5).coerceIn(10, 720))) } },
            valueRange = 10f..360f,
        )
        Text("Be honest. A smaller plan you keep beats a big one you drop.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    item {
        SectionLabel("When do you have the most energy?")
        ChoiceChips(WINDOWS.keys.toList(), a.availability.preferredWindows.toSet(), { WINDOWS.getValue(it) }, { w ->
            vm.edit { copy(availability = availability.copy(preferredWindows = if (w in availability.preferredWindows) availability.preferredWindows - w else availability.preferredWindows + w)) }
        })
    }
    item {
        SwitchRow("Some days are different", a.availability.varies, { v -> vm.edit { copy(availability = availability.copy(varies = v, perDayMinutes = if (v) availability.perDayMinutes ?: emptyMap() else null)) } })
    }
    if (a.availability.varies) {
        items7(a, vm)
    }
}

private fun LazyListScope.items7(a: Answers, vm: OnboardingViewModel) {
    item {
        Panel {
            (1..7).forEach { day ->
                val value = a.availability.perDayMinutes?.get(day.toString()) ?: a.availability.dailyMinutes
                Stepper(Dates.dayShort(day), value, { v ->
                    vm.edit { copy(availability = availability.copy(perDayMinutes = (availability.perDayMinutes ?: emptyMap()) + (day.toString() to v))) }
                }, 0..720, step = 15, unit = "min")
            }
        }
    }
}

private fun LazyListScope.activities(a: Answers, vm: OnboardingViewModel) {
    item {
        SectionLabel("What would you like to make time for?")
        ChoiceChips(ACTIVITY_KEYS.keys.toList(), a.activities.selected.map { it.key }.toSet(), { ACTIVITY_KEYS.getValue(it) }, { key ->
            vm.edit {
                val has = activities.selected.any { it.key == key }
                copy(activities = ActivitiesAnswers(if (has) activities.selected.filterNot { it.key == key } else activities.selected + Activity(key, if (key == "custom") "" else ACTIVITY_KEYS.getValue(key))))
            }
        })
    }
    itemsIndexed(a.activities.selected) { index, act ->
        fun update(t: Activity.() -> Activity) = vm.edit {
            copy(activities = ActivitiesAnswers(activities.selected.toMutableList().also { it[index] = it[index].t() }))
        }
        Panel {
            if (act.key == "custom") {
                OutlinedTextField(act.label, { v -> update { copy(label = v.take(60)) } }, label = { Text("Name this activity") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                Text(act.label, style = MaterialTheme.typography.titleMedium)
            }
            Stepper("Minutes per session", act.minutesPerSession ?: Activity.DEFAULT_MINUTES, { v -> update { copy(minutesPerSession = v) } }, 10..180, step = 5)
            Stepper("Times per week", act.sessionsPerWeek ?: Activity.DEFAULT_PER_WEEK, { v -> update { copy(sessionsPerWeek = v) } }, 1..7)
        }
    }
}

private fun LazyListScope.routineStyle(a: Answers, vm: OnboardingViewModel) {
    item {
        SectionLabel("How structured should your days feel?")
        SingleChoice(listOf("flexible", "moderate", "structured"), a.routineStyle.feel, {
            feelLabel(it)
        }, { v -> vm.edit { copy(routineStyle = routineStyle.copy(feel = v)) } })
    }
    item {
        SectionLabel("Do you prefer fixed times or flexible blocks?")
        SingleChoice(listOf("fixed", "flexible", "mixed"), a.routineStyle.blocks, {
            blocksLabel(it)
        }, { v -> vm.edit { copy(routineStyle = routineStyle.copy(blocks = v)) } })
    }
}

private fun LazyListScope.challenges(a: Answers, vm: OnboardingViewModel) {
    item {
        Text("Pick anything that tends to get in your way. This shapes tips, not judgement.", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(8.dp))
        ChoiceChips(CHALLENGE_AREAS.keys.toList(), a.challenges.areas.toSet(), { CHALLENGE_AREAS.getValue(it) }, { area ->
            vm.edit { copy(challenges = ChallengesAnswers(if (area in challenges.areas) challenges.areas - area else challenges.areas + area)) }
        })
    }
}

@Composable
private fun NotificationsSection(a: Answers, vm: OnboardingViewModel) {
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Which reminders would help? You can change these later.", style = MaterialTheme.typography.bodyLarge)
        SwitchRow("Tasks", a.notifications.tasks, { v -> vm.edit { copy(notifications = notifications.copy(tasks = v)) } })
        SwitchRow("Routines", a.notifications.routines, { v -> vm.edit { copy(notifications = notifications.copy(routines = v)) } })
        SwitchRow("Habits", a.notifications.habits, { v -> vm.edit { copy(notifications = notifications.copy(habits = v)) } })
        SwitchRow("When a focus session ends", a.notifications.focus, { v -> vm.edit { copy(notifications = notifications.copy(focus = v)) } })
        if (Build.VERSION.SDK_INT >= 33) {
            SecondaryButton("Allow notifications on this phone", { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth())
        }
    }
}

private fun LazyListScope.review(ui: OnboardingUi, vm: OnboardingViewModel, onFinished: () -> Unit) {
    val a = ui.answers
    item { Text("Tap a section to change it. Nothing is final until you approve your plan.", style = MaterialTheme.typography.bodyLarge) }
    Section.entries.forEach { section ->
        item(key = section.key) {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${section.letter}. ${section.title}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (section !in ui.saved) (if (section.required) "Not answered yet" else "Skipped") else summary(section, a),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (section !in ui.saved && section.required) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    QuietButton("Edit", { vm.goTo(section) })
                }
            }
        }
    }
    ui.review?.let { r ->
        if (r.warnings.isNotEmpty()) item { InfoNotice(r.warnings.joinToString("\n")) }
        if (r.errors.isNotEmpty()) item { ErrorNotice(r.errors.joinToString("\n") { it.message }) }
    }
    ui.completeError?.let { item { ErrorNotice(it) } }
    item {
        val ready = Section.entries.filter { it.required }.all { it in ui.saved }
        PrimaryButton("Generate my plan", { vm.complete(onFinished) }, Modifier.fillMaxWidth(), enabled = ready, loading = ui.completing)
        QuietButton("Back", vm::back, Modifier.fillMaxWidth())
    }
}

private fun summary(section: Section, a: Answers): String = when (section) {
    Section.Profile -> "${a.profile.displayName} · ${a.profile.ageRange} · ${a.profile.timeZone}"
    Section.Sleep -> "Up ${Dates.clock(a.sleep.usual.wake)}, asleep ${Dates.clock(a.sleep.usual.sleep)} (${Dates.days(a.sleep.usualDays)}) · aiming for ${a.sleep.sleepGoalHours} h"
    Section.Commitments -> if (a.commitments.items.isEmpty()) "None" else a.commitments.items.joinToString { "${it.name} ${Dates.clock(it.start)}–${Dates.clock(it.end)}" }
    Section.Goals -> a.goals.selected.joinToString { it.label } + (a.goals.primary?.let { " · top: ${it.label}" } ?: "")
    Section.Availability -> "${minutesLabel(a.availability.dailyMinutes)} a day · ${a.availability.preferredWindows.joinToString { WINDOWS[it] ?: it }}"
    Section.Activities -> a.activities.selected.joinToString { it.label }
    Section.RoutineStyle -> "${feelLabel(a.routineStyle.feel)} · ${blocksLabel(a.routineStyle.blocks)}"
    Section.Challenges -> a.challenges.areas.joinToString { CHALLENGE_AREAS[it] ?: it }.ifEmpty { "None chosen" }
    Section.Notifications -> listOfNotNull(
        "tasks".takeIf { a.notifications.tasks }, "routines".takeIf { a.notifications.routines },
        "habits".takeIf { a.notifications.habits }, "focus".takeIf { a.notifications.focus },
    ).joinToString().ifEmpty { "No reminders" }
}

private fun feelLabel(feel: String) = when (feel) { "flexible" -> "Loose"; "moderate" -> "Balanced"; else -> "Structured" }
private fun blocksLabel(blocks: String) = when (blocks) { "fixed" -> "Fixed times"; "flexible" -> "Flexible"; else -> "A mix" }
