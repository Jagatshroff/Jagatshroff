package app.groundwork.focus

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

data class StartRequest(
    val mode: FocusMode,
    val minutes: Int,
    val blockedPackages: Set<String>,
    val taskInstanceId: String? = null,
    val taskTitle: String? = null,
)

/**
 * Starts and ends focus sessions. The session is saved first, then the
 * foreground service is started; the server learns about it through
 * [FocusSyncWorker], so starting works offline too.
 */
@Singleton
class FocusController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: FocusStore,
    private val apps: DeviceApps,
) {
    val session: StateFlow<ActiveFocus?> = store.session

    fun start(request: StartRequest, nowMs: Long = System.currentTimeMillis()): Result<ActiveFocus> {
        val existing = store.current()
        if (existing?.isRunning == true && !existing.hasElapsed(nowMs)) {
            return Result.failure(IllegalStateException("A focus session is already running."))
        }
        require(request.minutes in ActiveFocus.MIN_MINUTES..ActiveFocus.MAX_MINUTES) { "Choose between 1 and 240 minutes." }
        val allowed = apps.alwaysAllowed()
        val blocked = request.blockedPackages.filterNot { it in allowed }.sorted()
        val enforcing = blocked.isNotEmpty() && apps.hasUsageAccess()
        val session = ActiveFocus(
            clientSessionId = UUID.randomUUID().toString(),
            mode = request.mode.wire,
            plannedSeconds = request.minutes * 60,
            startedAtMs = nowMs,
            blockedPackages = blocked,
            taskInstanceId = request.taskInstanceId,
            taskTitle = request.taskTitle,
            enforcement = if (enforcing) "usage_access" else "none",
        ).record("started", nowMs)
        if (blocked.isNotEmpty()) store.lastBlockedPackages = blocked.toSet()
        store.update { session }
        startService()
        enqueueSync()
        return Result.success(session)
    }

    /** Ends the running session early. Strict sessions must have passed their cool-down. */
    fun endEarly(requestedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val current = store.current() ?: return false
        if (!EarlyExit.canConfirm(current.focusMode, requestedAtMs, nowMs)) return false
        store.update { it?.finish("ended_early", nowMs) }
        stopService()
        enqueueSync()
        return true
    }

    /** Emergency exit: always available, never delayed. Recorded as ended early. */
    fun emergencyExit(nowMs: Long = System.currentTimeMillis()) {
        store.update { it?.finish("ended_early", nowMs) }
        stopService()
        enqueueSync()
    }

    fun setReflection(rating: Int) {
        require(rating in 1..5)
        store.update { it?.copy(reflection = rating, reflectionSynced = false) }
        enqueueSync()
    }

    /** Clears a finished session from the screen once its result has been seen. */
    fun dismissFinished() {
        val current = store.current() ?: return
        if (!current.isRunning) store.update { s -> s?.copy(dismissed = true)?.takeUnless { it.canForget } }
        enqueueSync()
    }

    /** Called on app start and after reboot: restarts enforcement for a session that is still running. */
    fun resumeIfNeeded(afterRestart: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val current = store.current() ?: return
        if (current.isRunning) {
            if (afterRestart) store.update { it?.record("restored_after_restart", nowMs) }
            startService()
        }
        enqueueSync()
    }

    fun startService() {
        ContextCompat.startForegroundService(context, Intent(context, FocusService::class.java))
    }

    private fun stopService() {
        context.stopService(Intent(context, FocusService::class.java))
    }

    fun enqueueSync() {
        val request = OneTimeWorkRequestBuilder<FocusSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("focus-sync", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
