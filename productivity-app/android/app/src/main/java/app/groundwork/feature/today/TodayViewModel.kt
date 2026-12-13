package app.groundwork.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.groundwork.core.data.TaskInstanceEntity
import app.groundwork.core.data.TaskRepository
import app.groundwork.core.network.Dashboard
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.LogStatus
import app.groundwork.core.network.RoutineActivity
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.feature.tasks.completionMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TodayUi(
    val date: LocalDate = LocalDate.now(),
    val dashboard: Dashboard? = null,
    val tasks: List<TaskInstanceEntity> = emptyList(),
    val activities: List<RoutineActivity> = emptyList(),
    val loading: Boolean = true,
    val offline: Boolean = false,
    val error: String? = null,
)

/** Picks the next few things to do: pending tasks with a time first, then the rest by priority. */
fun nextUp(tasks: List<TaskInstanceEntity>, limit: Int = 5): List<TaskInstanceEntity> {
    val rank = mapOf("critical" to 0, "high" to 1, "medium" to 2, "low" to 3)
    return tasks.filter { it.status == "pending" }
        .sortedWith(compareBy({ it.startTime == null }, { it.startTime }, { rank[it.priority] ?: 4 }))
        .take(limit)
}

@HiltViewModel
class TodayViewModel @Inject constructor(
    private val api: GroundworkApi,
    private val tasks: TaskRepository,
    private val reminders: app.groundwork.core.reminders.ReminderScheduler,
) : ViewModel() {
    private val today = LocalDate.now()
    private val state = MutableStateFlow(TodayUi(date = today))
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val ui: StateFlow<TodayUi> = combine(state, tasks.observeDay(today.toString())) { s, list -> s.copy(tasks = list) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodayUi())

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        state.update { it.copy(loading = true, error = null) }
        val taskResult = tasks.refresh(today.toString(), today.toString())
        val dashboard = apiCall { api.dashboard() }
        val routines = apiCall { api.routines(today.toString()) }
        val offline = listOf(taskResult, dashboard, routines).any { it.exceptionOrNull()?.failure?.isOffline == true }
        state.update {
            it.copy(
                loading = false,
                offline = offline,
                dashboard = dashboard.getOrNull() ?: it.dashboard,
                activities = routines.getOrNull()?.routines?.flatMap { r -> r.activities }?.filter { a -> a.scheduledOnDate }?.sortedBy { a -> a.startTime }
                    ?: it.activities,
                error = if (offline) null else dashboard.exceptionOrNull()?.failure?.message,
            )
        }
        scheduleReminders()
    }

    private fun scheduleReminders() {
        val s = ui.value
        val timedTasks = taskResult(s).filter { it.startTime != null }.map {
            app.groundwork.core.reminders.Reminder(it.id, it.title, today, it.startTime!!, "tasks").let { r -> if (it.status == "pending") r else r.copy(time = "00:00") }
        }
        val activities = state.value.activities.map {
            app.groundwork.core.reminders.Reminder(it.id, it.name, today, if (it.statusOnDate == "pending") it.startTime else "00:00", "routines")
        }
        reminders.schedule(timedTasks + activities)
    }

    private fun taskResult(s: TodayUi) = s.tasks

    fun toggleTask(task: TaskInstanceEntity) = viewModelScope.launch {
        if (task.id.startsWith("local-")) return@launch run { _messages.tryEmit("This task is still waiting to sync.") }
        _messages.tryEmit(
            if (task.status == "completed") tasks.uncomplete(task.id).exceptionOrNull()?.failure?.message ?: "Marked as not done."
            else completionMessage(tasks.complete(task.id)),
        )
        refreshDashboard()
    }

    fun logActivity(activity: RoutineActivity, status: String?) = viewModelScope.launch {
        val result = if (status == null) apiCall { api.clearActivityLog(activity.id, today.toString()) }
        else apiCall { api.logActivity(activity.id, today.toString(), LogStatus(status)) }.map { }
        result.onSuccess {
            state.update { s -> s.copy(activities = s.activities.map { if (it.id == activity.id) it.copy(statusOnDate = status ?: "pending") else it }) }
            refreshDashboard()
        }.onFailure { e -> _messages.tryEmit(e.failure.message) }
    }

    private suspend fun refreshDashboard() {
        apiCall { api.dashboard() }.onSuccess { d -> state.update { it.copy(dashboard = d) } }
    }
}
