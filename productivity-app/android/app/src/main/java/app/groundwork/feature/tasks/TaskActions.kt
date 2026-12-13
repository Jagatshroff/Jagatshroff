package app.groundwork.feature.tasks

import app.groundwork.core.data.CompletionOutcome
import app.groundwork.core.data.TaskRepository

/** Turns a completion outcome into one short, honest sentence. */
fun completionMessage(outcome: CompletionOutcome): String = when (outcome) {
    is CompletionOutcome.Confirmed -> {
        val c = outcome.result.completion
        when {
            c.alreadyCompleted -> "Already done."
            c.pointsAwarded > 0 -> "Done. +${c.pointsAwarded} points."
            c.ineligibleReason != null -> "Done. ${ineligibleText(c.ineligibleReason)}"
            else -> "Done."
        }
    }
    CompletionOutcome.Queued -> "Saved on this phone. It will sync, and any points will be added, when you're back online."
    is CompletionOutcome.Failed -> outcome.message
}

fun ineligibleText(reason: String): String = when (reason) {
    "future_date" -> "Tasks for a future day earn points on their day."
    "outside_window" -> "Tasks completed long after their day don't earn points."
    "daily_limit" -> "You've reached today's points limit. The task still counts in your reports."
    else -> "No points for this one."
}

/** Shared action set for screens that list tasks. */
class TaskActionsDelegate(private val repo: TaskRepository) {
    suspend fun toggle(id: String, completed: Boolean): String? =
        if (completed) repo.uncomplete(id).exceptionOrNull()?.message else completionMessage(repo.complete(id))
}
