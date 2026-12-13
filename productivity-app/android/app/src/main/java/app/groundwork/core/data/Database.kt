package app.groundwork.core.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** Cached task occurrences, so today's plan works offline. */
@Entity(tableName = "task_instances")
data class TaskInstanceEntity(
    @PrimaryKey val id: String,
    val taskId: String,
    val date: String,
    val startTime: String?,
    val title: String,
    val category: String,
    val priority: String,
    val status: String,
    val estimatedMinutes: Int?,
    val recurring: Boolean,
    /** True while a local change hasn't been confirmed by the server. */
    val pendingSync: Boolean = false,
)

/**
 * Outgoing changes made offline. Each carries an idempotency key, so a retry
 * after a lost response can never apply (or reward) a change twice.
 */
@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val targetId: String,
    val payload: String,
    val idempotencyKey: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val lastError: String? = null,
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM task_instances WHERE date = :date ORDER BY CASE WHEN startTime IS NULL THEN 1 ELSE 0 END, startTime, title")
    fun observeDay(date: String): Flow<List<TaskInstanceEntity>>

    @Query("SELECT * FROM task_instances WHERE date BETWEEN :from AND :to ORDER BY date, startTime")
    fun observeRange(from: String, to: String): Flow<List<TaskInstanceEntity>>

    @Upsert suspend fun upsert(items: List<TaskInstanceEntity>)

    @Query("UPDATE task_instances SET status = :status, pendingSync = :pending WHERE id = :id")
    suspend fun setStatus(id: String, status: String, pending: Boolean)

    @Query("DELETE FROM task_instances WHERE date BETWEEN :from AND :to AND pendingSync = 0")
    suspend fun clearSynced(from: String, to: String)

    /** Replaces server state for a range without discarding unsynced local edits. */
    @Transaction
    suspend fun replaceRange(from: String, to: String, items: List<TaskInstanceEntity>) {
        val pending = pendingIds()
        clearSynced(from, to)
        upsert(items.filter { it.id !in pending })
    }

    @Query("SELECT id FROM task_instances WHERE pendingSync = 1")
    suspend fun pendingIds(): List<String>

    @Query("DELETE FROM task_instances WHERE id = :id") suspend fun delete(id: String)

    @Query("DELETE FROM task_instances") suspend fun clear()
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun add(entry: OutboxEntity): Long
    @Query("SELECT * FROM outbox ORDER BY id LIMIT :limit") suspend fun next(limit: Int = 50): List<OutboxEntity>
    @Query("DELETE FROM outbox WHERE id = :id") suspend fun remove(id: Long)
    @Query("UPDATE outbox SET attempts = attempts + 1, lastError = :error WHERE id = :id") suspend fun failed(id: Long, error: String)
    @Query("SELECT COUNT(*) FROM outbox") fun observeCount(): Flow<Int>
    @Query("DELETE FROM outbox") suspend fun clear()
}

@Database(entities = [TaskInstanceEntity::class, OutboxEntity::class], version = 1, exportSchema = true)
abstract class GroundworkDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    abstract fun outbox(): OutboxDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): GroundworkDatabase =
        Room.databaseBuilder(context, GroundworkDatabase::class.java, "groundwork.db").build()

    @Provides fun taskDao(db: GroundworkDatabase) = db.tasks()
    @Provides fun outboxDao(db: GroundworkDatabase) = db.outbox()
}
