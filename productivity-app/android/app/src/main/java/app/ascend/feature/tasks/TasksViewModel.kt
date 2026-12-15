package app.ascend.feature.tasks

import app.ascend.core.util.Dates
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ascend.core.data.TaskInstanceEntity
import app.ascend.core.data.TaskRepository
import app.ascend.core.data.toEntity
import app.ascend.core.network.CreateTask
import app.ascend.core.network.Recurrence
import app.ascend.core.network.failure
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TaskFilters(val query: String = "", val priorities: Set<String> = emptySet(), val hideDone: Boolean = false)

data class TaskDraft(
    val title: String = "",
    val description: String = "",
    val priority: String = "medium",
    val category: String = "general",
    val date: LocalDate = LocalDate.now(),
    val startTime: String? = null,
    val estimatedMinutes: Int? = null,
    /** none, daily, weekdays, weekly */
    val repeat: String = "none",
    val repeatDays: List<Int> = emptyList(),
)

data class TasksUi(
    val date: LocalDate = LocalDate.now(),
    val filters: TaskFilters = TaskFilters(),
    val items: List<TaskInstanceEntity> = emptyList(),
    val searchResults: List<TaskInstanceEntity>? = null,
    val overdue: List<TaskInstanceEntity> = emptyList(),
    val refreshing: Boolean = false,
    val error: String? = null,
    val pendingChanges: Int = 0,
)

val PRIORITIES = linkedMapOf("critical" to "Critical", "high" to "High", "medium" to "Medium", "low" to "Low")
val CATEGORIES = linkedMapOf(
    "general" to "General", "study" to "Study", "work" to "Work", "health" to "Health",
    "personal" to "Personal", "home" to "Home", "creative" to "Creative",
)

/** Pure filter used by the list; search itself goes to the server. */
fun applyFilters(items: List<TaskInstanceEntity>, f: TaskFilters): List<TaskInstanceEntity> = items
    .filter { f.priorities.isEmpty() || it.priority in f.priorities }
    .filter { !f.hideDone || it.status == "pending" }
    .filter { it.status != "cancelled" }

fun TaskDraft.validate(): String? = when {
    title.isBlank() -> "Give the task a title."
    title.trim().length > 140 -> "Keep the title under 140 characters."
    repeat == "weekly" && repeatDays.isEmpty() -> "Pick the days it repeats on."
    else -> null
}

fun TaskDraft.toCreate(id: String = UUID.randomUUID().toString()) = CreateTask(
    id = id,
    title = title.trim(),
    description = description.trim().ifEmpty { null },
    category = category,
    priority = priority,
    estimatedMinutes = estimatedMinutes,
    date = date.toString(),
    startTime = startTime,
    recurrence = when (repeat) {
        "daily" -> Recurrence("daily")
        "weekdays" -> Recurrence("weekly", listOf(1, 2, 3, 4, 5))
        "weekly" -> Recurrence("weekly", repeatDays)
        else -> null
    },
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TasksViewModel @Inject constructor(private val repo: TaskRepository) : ViewModel() {
    private val date = MutableStateFlow(LocalDate.now())
    private val filters = MutableStateFlow(TaskFilters())
    private val extra = MutableStateFlow(TasksUi())
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val ui: StateFlow<TasksUi> = combine(
        date.flatMapLatest { repo.observeDay(it.toString()) },
        date, filters, extra, repo.pendingChanges,
    ) { items, d, f, e, pending ->
        e.copy(date = d, filters = f, items = applyFilters(items, f), pendingChanges = pending,
            searchResults = e.searchResults?.let { applyFilters(it, f.copy(hideDone = false)) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TasksUi())

    init { refresh() }

    fun selectDate(value: LocalDate) {
        date.value = value
        refresh()
    }

    fun setFilters(transform: TaskFilters.() -> TaskFilters) {
        filters.update(transform)
        val q = filters.value.query.trim()
        if (q.length < 2) extra.update { it.copy(searchResults = null) } else search(q)
    }

    private fun search(q: String) = viewModelScope.launch {
        val from = date.value.minusDays(30).toString()
        val to = date.value.plusDays(60).toString()
        repo.refresh(from, to, query = q).onSuccess { list -> extra.update { it.copy(searchResults = list.map { t -> t.toEntity() }) } }
            .onFailure { e -> _messages.tryEmit(if (e.failure.isOffline) "Search needs a connection." else e.failure.message) }
    }

    fun refresh() = viewModelScope.launch {
        extra.update { it.copy(refreshing = true, error = null) }
        val d = date.value
        val result = repo.refresh(d.minusDays(3).toString(), d.plusDays(3).toString())
        val overdue = repo.overdue().getOrNull()?.map { it.toEntity() }
        extra.update {
            it.copy(
                refreshing = false,
                overdue = overdue ?: it.overdue,
                error = result.exceptionOrNull()?.failure?.takeUnless { f -> f.isOffline }?.message,
            )
        }
    }

    fun toggle(task: TaskInstanceEntity) = viewModelScope.launch {
        if (task.id.startsWith("local-")) {
            _messages.tryEmit("This task is still waiting to sync.")
            return@launch
        }
        val message = if (task.status == "completed") {
            repo.uncomplete(task.id).exceptionOrNull()?.failure?.message ?: "Marked as not done."
        } else {
            completionMessage(repo.complete(task.id))
        }
        _messages.tryEmit(message)
        extra.update { e -> e.copy(overdue = e.overdue.filterNot { it.id == task.id }) }
    }

    fun skip(task: TaskInstanceEntity) = act(repo.let { { it.skip(task.id) } }, "Skipped. Skipping doesn't count against you.")
    fun reschedule(task: TaskInstanceEntity, to: LocalDate) = act({ repo.reschedule(task.id, to.toString()) }, "Moved to ${Dates.friendly(to).let { if (it in setOf("Today", "Tomorrow", "Yesterday")) it.lowercase() else it }}.")
    fun duplicate(task: TaskInstanceEntity) = act({ repo.duplicate(task.taskId) }, "Duplicated.")
    fun delete(task: TaskInstanceEntity) = act({ repo.delete(task.taskId, task.id) }, "Deleted.")

    private fun act(block: suspend () -> Result<Unit>, ok: String) = viewModelScope.launch {
        block().fold(
            onSuccess = { _messages.tryEmit(ok); refresh() },
            onFailure = { e -> _messages.tryEmit(if (e.failure.isOffline) "That needs a connection. Try again when you're online." else e.failure.message) },
        )
    }

    fun create(draft: TaskDraft, done: () -> Unit) {
        draft.validate()?.let { _messages.tryEmit(it); return }
        viewModelScope.launch {
            repo.create(draft.toCreate()).fold(
                onSuccess = { done(); _messages.tryEmit("Task added.") },
                onFailure = { e -> _messages.tryEmit(e.failure.message) },
            )
        }
    }
}
