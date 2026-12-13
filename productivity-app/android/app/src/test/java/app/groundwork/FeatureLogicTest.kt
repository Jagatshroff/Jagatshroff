package app.groundwork

import app.groundwork.core.data.CompletionOutcome
import app.groundwork.core.data.TaskInstanceEntity
import app.groundwork.core.network.Completion
import app.groundwork.core.network.CompletionResult
import app.groundwork.core.network.Score
import app.groundwork.core.reminders.Reminder
import app.groundwork.core.reminders.ReminderScheduler
import app.groundwork.feature.habits.HabitDraft
import app.groundwork.feature.reports.changeText
import app.groundwork.feature.tasks.TaskDraft
import app.groundwork.feature.tasks.TaskFilters
import app.groundwork.feature.tasks.applyFilters
import app.groundwork.feature.tasks.completionMessage
import app.groundwork.feature.tasks.toCreate
import app.groundwork.feature.tasks.validate
import app.groundwork.feature.today.nextUp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureLogicTest {
    private fun task(id: String, priority: String = "medium", status: String = "pending", time: String? = null) =
        TaskInstanceEntity(id, "t$id", "2026-12-13", time, "Task $id", "general", priority, status, null, false)

    @Test fun filtersByPriorityAndDone() {
        val items = listOf(task("1", "high"), task("2", "low", "completed"), task("3", "high", "cancelled"))
        assertEquals(listOf("1", "2"), applyFilters(items, TaskFilters()).map { it.id })
        assertEquals(listOf("1"), applyFilters(items, TaskFilters(priorities = setOf("high"))).map { it.id })
        assertEquals(listOf("1"), applyFilters(items, TaskFilters(hideDone = true)).map { it.id })
    }

    @Test fun nextUpPutsTimedTasksFirstThenPriority() {
        val items = listOf(task("a", "low"), task("b", "critical"), task("c", "low", time = "09:00"), task("d", "high", "completed"))
        assertEquals(listOf("c", "b", "a"), nextUp(items).map { it.id })
    }

    @Test fun taskDraftValidationAndRecurrence() {
        assertNotNull(TaskDraft().validate())
        assertNotNull(TaskDraft(title = "x".repeat(141)).validate())
        assertNotNull(TaskDraft(title = "Read", repeat = "weekly").validate())
        assertNull(TaskDraft(title = "Read", repeat = "weekly", repeatDays = listOf(2, 4)).validate())
        val date = LocalDate.of(2026, 12, 14)
        assertEquals("weekly", TaskDraft(title = " Read ", repeat = "weekdays", date = date).toCreate("id").recurrence?.freq)
        assertEquals(listOf(1, 2, 3, 4, 5), TaskDraft(title = "Read", repeat = "weekdays", date = date).toCreate("id").recurrence?.days)
        assertEquals("Read", TaskDraft(title = " Read ", date = date).toCreate("id").title)
        assertNull(TaskDraft(title = "Read", date = date).toCreate("id").recurrence)
    }

    @Test fun completionMessagesNeverClaimUnawardedPoints() {
        fun result(points: Int, reason: String?, already: Boolean = false) =
            CompletionOutcome.Confirmed(CompletionResult(Completion("c", points, reason, already), Score("all_time", 100)))
        assertEquals("Done. +10 points.", completionMessage(result(10, null)))
        assertTrue(completionMessage(result(0, "daily_limit")).contains("limit"))
        assertEquals("Already done.", completionMessage(result(10, null, already = true)))
        assertTrue(completionMessage(CompletionOutcome.Queued).contains("when you're back online"))
    }

    @Test fun habitDraftBuildsTheRightFrequency() {
        val n = HabitDraft(name = "Read", measurement = "duration", target = 20, frequency = "times_per_week", timesPerWeek = 4).toNew()
        assertEquals("times_per_week", n.frequency.type)
        assertEquals(4, n.frequency.count)
        assertEquals("min", n.targetUnit)
        assertEquals(20.0, n.targetValue, 0.0)
        assertEquals(1.0, HabitDraft(name = "Floss").toNew().targetValue, 0.0)
        assertNotNull(HabitDraft(name = " ").validate())
    }

    @Test fun reportChangeTextOnlyWithBothValues() {
        assertNull(changeText(0.5, null))
        assertEquals("up 10 pts", changeText(0.6, 0.5))
        assertEquals("down 20 pts", changeText(0.3, 0.5))
    }

    @Test fun remindersFireTenMinutesBeforeAndNeverInThePast() {
        val now = LocalDateTime.of(2026, 12, 13, 8, 0)
        val r = Reminder("1", "Study", LocalDate.of(2026, 12, 13), "09:00", "tasks")
        assertEquals(Duration.ofMinutes(50), ReminderScheduler.delayFor(r, now))
        assertNull(ReminderScheduler.delayFor(r.copy(time = "08:05"), now))
        assertNull(ReminderScheduler.delayFor(r.copy(time = "bad"), now))
    }
}
