package app.groundwork.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.groundwork.core.data.OutboxDao
import app.groundwork.core.data.OutboxEntity
import app.groundwork.core.data.TaskDao
import app.groundwork.core.network.ApiJson
import app.groundwork.core.network.CompleteBody
import app.groundwork.core.network.CreateTask
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    fun requestSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("outbox-sync", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

/** What to do with an outbox entry after an attempt. */
enum class SyncDecision { Done, Retry, Drop }

/**
 * Pure rule, kept separate for testing: transient failures (offline, 5xx, 429,
 * or 401 while the person signs back in)
 * retry; other rejections (validation, not found, conflict) are dropped because
 * replaying them can never succeed, and the server state wins.
 */
fun decide(success: Boolean, status: Int?, offline: Boolean, attempts: Int, maxAttempts: Int = 20): SyncDecision = when {
    success -> SyncDecision.Done
    attempts + 1 >= maxAttempts -> SyncDecision.Drop
    offline || status == null || status == 401 || status == 429 || status >= 500 -> SyncDecision.Retry
    else -> SyncDecision.Drop
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val api: GroundworkApi,
    private val outbox: OutboxDao,
    private val tasks: TaskDao,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        for (entry in outbox.next()) {
            val result = send(entry)
            val error = result.exceptionOrNull()
            when (decide(result.isSuccess, error?.failure?.status, error?.failure?.isOffline == true, entry.attempts)) {
                SyncDecision.Done -> {
                    outbox.remove(entry.id)
                    settle(entry, confirmed = true)
                }
                SyncDecision.Drop -> {
                    outbox.remove(entry.id)
                    settle(entry, confirmed = false)
                }
                SyncDecision.Retry -> {
                    outbox.failed(entry.id, error?.failure?.message ?: "unknown")
                    return Result.retry() // keep order: stop at the first transient failure
                }
            }
        }
        return Result.success()
    }

    private suspend fun send(entry: OutboxEntity): kotlin.Result<Unit> = apiCall {
        when (entry.kind) {
            "complete" -> api.completeInstance(entry.targetId, ApiJson.decodeFromString(CompleteBody.serializer(), entry.payload), entry.idempotencyKey)
            "uncomplete" -> api.uncompleteInstance(entry.targetId)
            "create" -> api.createTask(ApiJson.decodeFromString(CreateTask.serializer(), entry.payload), entry.idempotencyKey)
            else -> Unit
        }
        Unit
    }

    private suspend fun settle(entry: OutboxEntity, confirmed: Boolean) {
        when (entry.kind) {
            "complete" -> tasks.setStatus(entry.targetId, if (confirmed) "completed" else "pending", pending = false)
            "uncomplete" -> tasks.setStatus(entry.targetId, if (confirmed) "pending" else "completed", pending = false)
            // The placeholder is replaced by the real occurrence on the next refresh.
            "create" -> tasks.delete("local-${entry.targetId}")
        }
    }
}
