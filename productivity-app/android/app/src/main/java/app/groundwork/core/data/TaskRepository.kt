package app.groundwork.core.data

import app.groundwork.core.network.ApiJson
import app.groundwork.core.network.CompleteBody
import app.groundwork.core.network.CompletionResult
import app.groundwork.core.network.CreateTask
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.TaskInstance
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.sync.SyncScheduler
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

sealed interface CompletionOutcome {
    data class Confirmed(val result: CompletionResult) : CompletionOutcome
    /** Saved on the device; it syncs (and any points are awarded) when back online. */
    data object Queued : CompletionOutcome
    data class Failed(val message: String) : CompletionOutcome
}

/**
 * Tasks are read from the local cache and refreshed from the server. Changes
 * are sent straight away when online; when offline they go into the outbox
 * with an idempotency key and are replayed by [app.groundwork.core.sync.SyncWorker].
 * Points are always decided by the server.
 */
@Singleton
class TaskRepository @Inject constructor(
    private val api: GroundworkApi,
    private val tasks: TaskDao,
    private val outbox: OutboxDao,
    private val sync: SyncScheduler,
) {
    fun observeDay(date: String): Flow<List<TaskInstanceEntity>> = tasks.observeDay(date)
    fun observeRange(from: String, to: String): Flow<List<TaskInstanceEntity>> = tasks.observeRange(from, to)
    val pendingChanges: Flow<Int> = outbox.observeCount()

    suspend fun refresh(from: String, to: String, query: String? = null, priority: String? = null): Result<List<TaskInstance>> =
        apiCall { api.taskInstances(from, to, query, priority).items }.onSuccess { items ->
            if (query == null && priority == null) tasks.replaceRange(from, to, items.map { it.toEntity() })
        }

    suspend fun complete(instanceId: String): CompletionOutcome {
        val key = UUID.randomUUID().toString()
        val at = Instant.now().toString()
        tasks.setStatus(instanceId, "completed", pending = true)
        val result = apiCall { api.completeInstance(instanceId, CompleteBody(at), key) }
        return result.fold(
            onSuccess = {
                tasks.setStatus(instanceId, "completed", pending = false)
                CompletionOutcome.Confirmed(it)
            },
            onFailure = { error ->
                if (error.failure.isOffline || (error.failure.status ?: 0) >= 500) {
                    enqueue("complete", instanceId, ApiJson.encodeToString(CompleteBody.serializer(), CompleteBody(at)), key)
                    CompletionOutcome.Queued
                } else {
                    tasks.setStatus(instanceId, "pending", pending = false)
                    CompletionOutcome.Failed(error.failure.message)
                }
            },
        )
    }

    suspend fun uncomplete(instanceId: String): Result<Unit> {
        tasks.setStatus(instanceId, "pending", pending = true)
        return apiCall { api.uncompleteInstance(instanceId) }.map { tasks.setStatus(instanceId, "pending", pending = false) }.recoverCatching { error ->
            if (error.failure.isOffline) {
                enqueue("uncomplete", instanceId, "{}", UUID.randomUUID().toString())
            } else {
                tasks.setStatus(instanceId, "completed", pending = false)
                throw error
            }
        }
    }

    suspend fun skip(instanceId: String): Result<Unit> =
        apiCall { api.skipInstance(instanceId) }.map { tasks.setStatus(instanceId, "skipped", pending = false) }

    suspend fun reschedule(instanceId: String, date: String): Result<Unit> =
        apiCall { api.rescheduleInstance(instanceId, app.groundwork.core.network.RescheduleBody(date)) }.map { tasks.delete(instanceId) }

    suspend fun duplicate(taskId: String): Result<Unit> = apiCall { api.duplicateTask(taskId) }.map { }

    /** Deletes the task and all its future occurrences. Past completions and points stay. */
    suspend fun delete(taskId: String, instanceId: String): Result<Unit> =
        apiCall { api.deleteTask(taskId) }.map { tasks.delete(instanceId) }

    suspend fun overdue(): Result<List<TaskInstance>> = apiCall { api.overdue().items }

    /** Creates a task; works offline thanks to the client-generated id. */
    suspend fun create(input: CreateTask): Result<Unit> {
        val placeholder = TaskInstanceEntity(
            id = "local-${input.id}", taskId = input.id, date = input.date, startTime = input.startTime, title = input.title,
            category = input.category, priority = input.priority, status = "pending", estimatedMinutes = input.estimatedMinutes,
            recurring = input.recurrence != null, pendingSync = true,
        )
        tasks.upsert(listOf(placeholder))
        val key = UUID.randomUUID().toString()
        return apiCall { api.createTask(input, key) }.map {
            tasks.delete(placeholder.id)
            refresh(input.date, input.date)
            Unit
        }.recoverCatching { error ->
            if (error.failure.isOffline) {
                enqueue("create", input.id, ApiJson.encodeToString(CreateTask.serializer(), input), key)
            } else {
                tasks.delete(placeholder.id)
                throw error
            }
        }
    }

    private suspend fun enqueue(kind: String, target: String, payload: String, key: String) {
        outbox.add(OutboxEntity(kind = kind, targetId = target, payload = payload, idempotencyKey = key, createdAt = System.currentTimeMillis()))
        sync.requestSync()
    }
}

fun TaskInstance.toEntity() = TaskInstanceEntity(
    id = id, taskId = taskId, date = date, startTime = startTime, title = title, category = category,
    priority = priority, status = status, estimatedMinutes = estimatedMinutes, recurring = recurring,
)
