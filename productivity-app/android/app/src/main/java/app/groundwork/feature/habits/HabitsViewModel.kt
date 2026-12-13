package app.groundwork.feature.habits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.Habit
import app.groundwork.core.network.HabitFrequency
import app.groundwork.core.network.HabitLogBody
import app.groundwork.core.network.NewHabit
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HabitsUi(val loading: Boolean = true, val habits: List<Habit> = emptyList(), val error: String? = null, val date: String = LocalDate.now().toString())

data class HabitDraft(
    val name: String = "",
    val measurement: String = "binary",
    val target: Int = 1,
    val unit: String = "",
    /** daily, weekdays, times_per_week */
    val frequency: String = "daily",
    val days: List<Int> = listOf(1, 2, 3, 4, 5),
    val timesPerWeek: Int = 3,
) {
    fun validate(): String? = when {
        name.isBlank() -> "Name the habit."
        frequency == "weekdays" && days.isEmpty() -> "Pick at least one day."
        else -> null
    }

    fun toNew() = NewHabit(
        id = UUID.randomUUID().toString(),
        name = name.trim(),
        measurement = measurement,
        targetValue = if (measurement == "binary") 1.0 else target.toDouble(),
        targetUnit = when (measurement) { "duration" -> "min"; "count" -> unit.trim().ifEmpty { null }; else -> null },
        frequency = when (frequency) {
            "weekdays" -> HabitFrequency("weekdays", days = days)
            "times_per_week" -> HabitFrequency("times_per_week", count = timesPerWeek)
            else -> HabitFrequency("daily")
        },
    )
}

/** A short, non-judgemental description of a habit's last 30 days. */
fun habitProgressText(h: Habit): String {
    val s = h.last30Days ?: return "Just started"
    val unit = if (s.streakUnit == "week") "week" else "day"
    val streak = if (s.currentStreak > 0) "${s.currentStreak}-$unit streak" else "Ready for a fresh start"
    val consistency = s.consistency?.let { "${(it * 100).toInt()}% of scheduled days" } ?: "Not enough days yet"
    val skipped = if (s.skipped > 0) " · ${s.skipped} skipped (doesn't count against you)" else ""
    return "$streak · $consistency$skipped"
}

@HiltViewModel
class HabitsViewModel @Inject constructor(private val api: GroundworkApi) : ViewModel() {
    private val _ui = MutableStateFlow(HabitsUi())
    val ui: StateFlow<HabitsUi> = _ui.asStateFlow()
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    init { load() }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = it.habits.isEmpty(), error = null) }
        apiCall { api.habits() }.fold(
            onSuccess = { list -> _ui.update { it.copy(loading = false, habits = list.habits, date = list.date) } },
            onFailure = { e -> _ui.update { it.copy(loading = false, error = e.failure.message) } },
        )
    }

    /** Logs today. For count/duration, [value] is the amount; binary habits are just done. */
    fun log(habit: Habit, value: Double? = null, status: String? = null) =
        perform({ api.logHabit(habit.id, _ui.value.date, HabitLogBody(value = value, status = status)); Unit })

    fun clear(habit: Habit) = perform({ api.clearHabitLog(habit.id, _ui.value.date) })
    fun pause(habit: Habit) = perform({ api.habitAction(habit.id, "pause"); Unit }, "Paused. Paused days never count as missed.")
    fun resume(habit: Habit) = perform({ api.habitAction(habit.id, "resume"); Unit }, "Welcome back.")
    fun archive(habit: Habit) = perform({ api.habitAction(habit.id, "archive"); Unit }, "Archived. Its history is kept.")
    fun delete(habit: Habit) = perform({ api.deleteHabit(habit.id) }, "Deleted.")

    fun create(draft: HabitDraft, done: () -> Unit) {
        draft.validate()?.let { _messages.tryEmit(it); return }
        viewModelScope.launch {
            apiCall { api.createHabit(draft.toNew()) }.fold(
                onSuccess = { done(); load() },
                onFailure = { e -> _messages.tryEmit(e.failure.message) },
            )
        }
    }

    private fun perform(block: suspend () -> Unit, ok: String? = null) = viewModelScope.launch {
        apiCall { block() }.fold(
            onSuccess = { ok?.let(_messages::tryEmit); load() },
            onFailure = { e -> _messages.tryEmit(e.failure.message) },
        )
    }
}
