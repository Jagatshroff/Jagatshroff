package app.groundwork

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.groundwork.core.data.GroundworkDatabase
import app.groundwork.core.data.OutboxEntity
import app.groundwork.core.data.TaskInstanceEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class TaskDaoTest {
    private lateinit var db: GroundworkDatabase

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), GroundworkDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun close() = db.close()

    private fun task(id: String, status: String = "pending", pending: Boolean = false, date: String = "2026-12-13") =
        TaskInstanceEntity(id, "t-$id", date, null, "Task $id", "general", "medium", status, null, false, pending)

    @Test fun refreshKeepsUnsyncedLocalChanges() = runTest {
        val dao = db.tasks()
        dao.upsert(listOf(task("a", "completed", pending = true), task("b"), task("old")))
        // The server still says "a" is pending (our completion hasn't reached it) and "old" is gone.
        dao.replaceRange("2026-12-13", "2026-12-13", listOf(task("a"), task("b", "completed")))
        val rows = dao.observeDay("2026-12-13").first().associateBy { it.id }
        assertEquals(setOf("a", "b"), rows.keys)
        assertEquals("completed", rows.getValue("a").status)
        assertEquals("completed", rows.getValue("b").status)
    }

    @Test fun refreshOnlyTouchesItsDateRange() = runTest {
        val dao = db.tasks()
        dao.upsert(listOf(task("x", date = "2026-12-20")))
        dao.replaceRange("2026-12-13", "2026-12-14", emptyList())
        assertEquals(1, dao.observeDay("2026-12-20").first().size)
    }

    @Test fun outboxKeepsInsertionOrder() = runTest {
        val outbox = db.outbox()
        outbox.add(OutboxEntity(kind = "complete", targetId = "1", payload = "{}", idempotencyKey = "k1", createdAt = 1))
        outbox.add(OutboxEntity(kind = "uncomplete", targetId = "1", payload = "{}", idempotencyKey = "k2", createdAt = 2))
        assertEquals(listOf("k1", "k2"), outbox.next().map { it.idempotencyKey })
        assertEquals(2, outbox.observeCount().first())
    }
}
