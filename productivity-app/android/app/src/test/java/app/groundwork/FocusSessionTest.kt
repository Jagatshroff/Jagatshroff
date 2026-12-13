package app.groundwork

import app.groundwork.focus.ActiveFocus
import app.groundwork.focus.EarlyExit
import app.groundwork.focus.FocusMode
import app.groundwork.focus.formatClock
import app.groundwork.focus.shouldBlock
import app.groundwork.focus.toFinish
import app.groundwork.focus.toStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusSessionTest {
    private val start = 1_700_000_000_000L
    private fun session(mode: FocusMode = FocusMode.Strict, minutes: Int = 25, blocked: List<String> = listOf("com.social")) =
        ActiveFocus("11111111-1111-1111-1111-111111111111", mode.wire, minutes * 60, start, blocked)

    @Test fun remainingCountsDownAgainstWallClock() {
        val s = session()
        assertEquals(1500, s.remainingSeconds(start))
        assertEquals(1440, s.remainingSeconds(start + 60_000))
        assertEquals(0, s.remainingSeconds(start + 26 * 60_000))
        assertTrue(s.hasElapsed(start + 25 * 60_000))
    }

    @Test fun survivesSerialisationRoundTrip() {
        val json = kotlinx.serialization.json.Json
        val s = session().blockedAttempt("com.social", start + 1000).record("restored_after_restart", start + 2000)
        val back = json.decodeFromString(ActiveFocus.serializer(), json.encodeToString(ActiveFocus.serializer(), s))
        assertEquals(s, back)
    }

    @Test fun finishCapsEndAtPlannedTime() {
        val s = session().finish("completed", start + 40 * 60_000)
        assertEquals(start + 25 * 60_000, s.endedAtMs)
        assertEquals(1500, s.elapsedSeconds(start + 99 * 60_000))
        assertFalse(s.isRunning)
        // Finishing twice keeps the first result.
        assertEquals(s, s.finish("ended_early", start + 50 * 60_000))
    }

    @Test fun blockedAttemptsAreDebounced() {
        var s = session()
        s = s.blockedAttempt("com.social", start + 1_000)
        s = s.blockedAttempt("com.social", start + 3_000) // same app within 5 s: one attempt
        s = s.blockedAttempt("com.social", start + 7_000)
        assertEquals(2, s.blockedAttempts)
        assertEquals(2, s.events.count { it.type == "blocked_app" })
    }

    @Test fun eventsAreCapped() {
        var s = session()
        repeat(600) { s = s.record("blocked_app", start + it) }
        assertEquals(ActiveFocus.MAX_EVENTS, s.events.size)
    }

    @Test fun neverBlocksAlwaysAllowedApps() {
        val s = session(blocked = listOf("com.social", "com.android.dialer"))
        val allowed = setOf("com.android.dialer", "com.android.settings")
        assertTrue(shouldBlock("com.social", s, allowed, start + 1000))
        assertFalse(shouldBlock("com.android.dialer", s, allowed, start + 1000))
        assertFalse(shouldBlock("com.other", s, allowed, start + 1000))
        assertFalse(shouldBlock(null, s, allowed, start + 1000))
    }

    @Test fun stopsBlockingWhenSessionEnds() {
        val s = session()
        assertFalse(shouldBlock("com.social", s, emptySet(), start + 25 * 60_000))
        assertFalse(shouldBlock("com.social", s.finish("ended_early", start + 1000), emptySet(), start + 2000))
        assertFalse(shouldBlock("com.social", null, emptySet(), start))
    }

    @Test fun strictModesNeedACooldownToEndEarly() {
        assertEquals(0, EarlyExit.cooldownFor(FocusMode.Standard))
        assertTrue(EarlyExit.canConfirm(FocusMode.Standard, start, start))
        assertFalse(EarlyExit.canConfirm(FocusMode.Strict, start, start + 19_000))
        assertTrue(EarlyExit.canConfirm(FocusMode.Strict, start, start + 20_000))
        assertFalse(EarlyExit.canConfirm(FocusMode.TaskLock, start, start + 5_000))
    }

    @Test fun canForgetOnlyAfterEverythingSynced() {
        val done = session().finish("completed", start + 1).copy(dismissed = true)
        assertFalse(done.canForget)
        assertTrue(done.copy(startSynced = true, finishSynced = true).canForget)
        assertFalse(done.copy(startSynced = true, finishSynced = true, reflectionSynced = false).canForget)
    }

    @Test fun mapsToApiBodies() {
        val s = session().blockedAttempt("com.social", start + 1000).finish("ended_early", start + 600_000).copy(reflection = 4)
        val startBody = s.toStart()
        assertEquals("strict", startBody.mode)
        assertEquals(1500, startBody.plannedSeconds)
        assertEquals("2023-11-14T22:13:20Z", startBody.startedAt)
        assertNull(startBody.taskInstanceId)
        val finish = s.toFinish()
        assertEquals("ended_early", finish.status)
        assertEquals(1, finish.blockedAttempts)
        assertEquals(4, finish.reflection)
        assertEquals(listOf("blocked_app", "ended_early"), finish.events.map { it.type })
    }

    @Test fun formatsClock() {
        assertEquals("25:00", formatClock(1500))
        assertEquals("1:05:09", formatClock(3909))
        assertEquals("00:00", formatClock(0))
    }
}
