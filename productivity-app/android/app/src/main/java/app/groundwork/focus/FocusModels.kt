package app.groundwork.focus

import kotlinx.serialization.Serializable

/** Server-side focus modes (see backend FOCUS_MODES). */
enum class FocusMode(val wire: String, val label: String, val strict: Boolean) {
    Standard("standard", "Focus", false),
    Deep("deep", "Deep focus", false),
    Strict("strict", "Strict focus", true),
    TaskLock("task_lock", "Task lock", true),
    Attention("attention", "Attention practice", false),
}

@Serializable
data class RecordedEvent(val type: String, val occurredAtMs: Long, val packageName: String? = null)

/**
 * The one focus session that can be active on the device. It is written to
 * disk on every change so that it survives the process being killed and the
 * phone restarting. Time is measured against the wall clock from [startedAtMs];
 * the server separately caps credited time by what it observed.
 */
@Serializable
data class ActiveFocus(
    val clientSessionId: String,
    val mode: String,
    val plannedSeconds: Int,
    val startedAtMs: Long,
    val blockedPackages: List<String> = emptyList(),
    val taskInstanceId: String? = null,
    val taskTitle: String? = null,
    val enforcement: String = "none",
    val blockedAttempts: Int = 0,
    val events: List<RecordedEvent> = emptyList(),
    /** Set once the session has ended; the session stays stored until the server has it. */
    val endedAtMs: Long? = null,
    val endStatus: String? = null,
    val startSynced: Boolean = false,
    val finishSynced: Boolean = false,
    val reflection: Int? = null,
    val reflectionSynced: Boolean = true,
    /** The person has seen the result; the session can be forgotten once synced. */
    val dismissed: Boolean = false,
) {
    /** Nothing left to send and nothing left to show. */
    val canForget: Boolean get() = !isRunning && dismissed && startSynced && finishSynced && reflectionSynced

    val focusMode: FocusMode get() = FocusMode.entries.firstOrNull { it.wire == mode } ?: FocusMode.Standard
    val endsAtMs: Long get() = startedAtMs + plannedSeconds * 1000L
    val isRunning: Boolean get() = endedAtMs == null

    fun remainingSeconds(nowMs: Long): Int =
        if (!isRunning) 0 else ((endsAtMs - nowMs).coerceAtLeast(0) / 1000L).toInt()

    fun elapsedSeconds(nowMs: Long): Int =
        (((endedAtMs ?: nowMs) - startedAtMs).coerceIn(0, plannedSeconds * 1000L) / 1000L).toInt()

    fun hasElapsed(nowMs: Long): Boolean = isRunning && nowMs >= endsAtMs

    fun record(type: String, atMs: Long, packageName: String? = null): ActiveFocus =
        if (events.size >= MAX_EVENTS) this else copy(events = events + RecordedEvent(type, atMs, packageName))

    /** A blocked app came to the foreground. Repeats within [BLOCK_DEBOUNCE_MS] count once. */
    fun blockedAttempt(packageName: String, atMs: Long): ActiveFocus {
        val last = events.lastOrNull { it.type == "blocked_app" }
        if (last != null && last.packageName == packageName && atMs - last.occurredAtMs < BLOCK_DEBOUNCE_MS) return this
        return copy(blockedAttempts = blockedAttempts + 1).record("blocked_app", atMs, packageName)
    }

    fun finish(status: String, atMs: Long): ActiveFocus {
        if (!isRunning) return this
        val end = atMs.coerceAtMost(endsAtMs)
        return copy(endedAtMs = end, endStatus = status).record(status, end)
    }

    companion object {
        const val MAX_EVENTS = 450
        const val BLOCK_DEBOUNCE_MS = 5_000L
        val PRESET_MINUTES = listOf(5, 10, 15, 20, 25, 30, 45, 60, 90)
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 240
    }
}

/**
 * Decides whether an app in the foreground should be interrupted. Apps in
 * [alwaysAllowed] (phone, emergency, settings, launcher, this app) are never
 * blocked, even if they somehow ended up in the blocked list.
 */
fun shouldBlock(foregroundPackage: String?, session: ActiveFocus?, alwaysAllowed: Set<String>, nowMs: Long): Boolean {
    if (foregroundPackage == null || session == null) return false
    if (!session.isRunning || session.hasElapsed(nowMs)) return false
    if (foregroundPackage in alwaysAllowed) return false
    return foregroundPackage in session.blockedPackages
}

/**
 * Ending a strict session early takes a deliberate step: the person has to
 * wait out a short cool-down after asking. Standard sessions end immediately.
 * Emergency exits are always immediate and are never gated.
 */
object EarlyExit {
    const val STRICT_COOLDOWN_SECONDS = 20

    fun cooldownFor(mode: FocusMode): Int = if (mode.strict) STRICT_COOLDOWN_SECONDS else 0

    fun canConfirm(mode: FocusMode, requestedAtMs: Long, nowMs: Long): Boolean =
        nowMs - requestedAtMs >= cooldownFor(mode) * 1000L
}
