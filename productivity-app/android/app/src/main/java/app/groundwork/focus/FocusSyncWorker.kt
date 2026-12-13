package app.groundwork.focus

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.groundwork.core.network.FinishFocus
import app.groundwork.core.network.FocusEvent
import app.groundwork.core.network.GroundworkApi
import app.groundwork.core.network.ReflectionBody
import app.groundwork.core.network.StartFocus
import app.groundwork.core.network.apiCall
import app.groundwork.core.network.failure
import app.groundwork.core.sync.SyncDecision
import app.groundwork.core.sync.decide
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Instant

/**
 * Sends the focus session's start, finish and reflection to the server. Each
 * call is idempotent on the client session id, so retries are safe.
 */
@HiltWorker
class FocusSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val api: GroundworkApi,
    private val store: FocusStore,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val session = store.current() ?: return Result.success()
        val id = session.clientSessionId

        if (!session.startSynced) {
            val outcome = apiCall { api.startFocus(session.toStart()) }
            when (step(outcome)) {
                SyncDecision.Retry -> return Result.retry()
                // The server refused this session for good. Keep it running on the device but stop syncing it.
                SyncDecision.Drop -> {
                    store.update { it?.takeIf { s -> s.clientSessionId == id }?.copy(startSynced = true, finishSynced = true, reflectionSynced = true) ?: it }
                    return Result.success()
                }
                SyncDecision.Done -> store.update { it?.takeIf { s -> s.clientSessionId == id }?.copy(startSynced = true) ?: it }
            }
        }

        val afterStart = store.current()?.takeIf { it.clientSessionId == id } ?: return Result.success()
        if (!afterStart.isRunning && !afterStart.finishSynced) {
            val outcome = apiCall { api.finishFocus(id, afterStart.toFinish()) }
            when (step(outcome)) {
                SyncDecision.Retry -> return Result.retry()
                SyncDecision.Drop, SyncDecision.Done ->
                    store.update { it?.takeIf { s -> s.clientSessionId == id }?.copy(finishSynced = true, reflectionSynced = true) ?: it }
            }
        }

        val afterFinish = store.current()?.takeIf { it.clientSessionId == id } ?: return Result.success()
        val reflection = afterFinish.reflection
        if (afterFinish.finishSynced && !afterFinish.reflectionSynced && reflection != null) {
            val outcome = apiCall { api.focusReflection(id, ReflectionBody(reflection)) }
            if (step(outcome) == SyncDecision.Retry) return Result.retry()
            store.update { it?.takeIf { s -> s.clientSessionId == id }?.copy(reflectionSynced = true) ?: it }
        }
        store.update { current -> current?.takeUnless { it.canForget } }
        return Result.success()
    }

    private fun step(result: kotlin.Result<*>): SyncDecision {
        val error = result.exceptionOrNull()?.failure
        return decide(result.isSuccess, error?.status, error?.isOffline == true, runAttemptCount)
    }
}

internal fun ActiveFocus.toStart() = StartFocus(
    clientSessionId = clientSessionId,
    mode = mode,
    enforcement = enforcement,
    plannedSeconds = plannedSeconds,
    startedAt = Instant.ofEpochMilli(startedAtMs).toString(),
    taskInstanceId = taskInstanceId,
    blockedPackages = blockedPackages,
)

internal fun ActiveFocus.toFinish() = FinishFocus(
    status = endStatus ?: "completed",
    endedAt = Instant.ofEpochMilli(endedAtMs ?: System.currentTimeMillis()).toString(),
    blockedAttempts = blockedAttempts,
    reflection = reflection,
    events = events.map { FocusEvent(it.type, Instant.ofEpochMilli(it.occurredAtMs).toString(), it.packageName) },
)
