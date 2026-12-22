package com.itachi.mobile.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import com.itachi.mobile.core.Confidence
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "tasks", indices = [Index("status"), Index("createdAt")])
data class TaskEntity(
    @PrimaryKey val id: String,
    val request: String,
    val objective: String,
    val origin: Origin,
    /** JSON list of commands: the allowed tools and their inputs, fixed at planning time. */
    val plan: String,
    val stepIndex: Int = 0,
    val status: TaskStatus = TaskStatus.QUEUED,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val timeoutMs: Long = 45_000,
    val maxRetries: Int = 0,
    val costLimitWon: Int = 0,
    val approvalReason: String? = null,
    val approvalExpiresAt: Long? = null,
    val approvedAt: Long? = null,
    val result: String? = null,
    val evidence: String? = null,
    val confidence: Confidence? = null,
    val recovery: String? = null,
    val neededCapability: String? = null,
)

/** Append-only history of every state change. */
@Entity(
    tableName = "task_events",
    foreignKeys = [ForeignKey(TaskEntity::class, ["id"], ["taskId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("taskId")],
)
data class TaskEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val at: Long,
    val status: TaskStatus,
    val detail: String,
)

/** Written before a step with side effects starts, so a crash can never cause it to run twice. */
@Entity(tableName = "effects")
data class EffectEntity(@PrimaryKey val key: String, val startedAt: Long, val finishedAt: Long? = null)

@Entity(tableName = "memories", indices = [Index("projectId"), Index("supersededBy")])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val kind: MemoryKind,
    val source: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val projectId: Long? = null,
    /** Set when a correction replaced this entry. */
    val supersededBy: Long? = null,
)

@Entity(tableName = "todos", indices = [Index("done")])
data class TodoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val dueAt: Long? = null,
    val done: Boolean = false,
    val createdAt: Long,
    val doneAt: Long? = null,
)

@Entity(tableName = "reminders", indices = [Index("firedAt")])
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val at: Long,
    val focus: Boolean = false,
    val firedAt: Long? = null,
)

@Entity(tableName = "messages", indices = [Index("at")])
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromOwner: Boolean,
    val text: String,
    val at: Long,
    val taskId: String? = null,
)

@Dao
interface TaskDao {
    @Insert suspend fun insert(task: TaskEntity)
    @Update suspend fun update(task: TaskEntity)
    @Insert suspend fun insertEvent(event: TaskEvent)
    @Query("SELECT * FROM tasks WHERE id = :id") suspend fun get(id: String): TaskEntity?
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC LIMIT 200") fun observe(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM task_events WHERE taskId = :id ORDER BY id") fun observeEvents(id: String): Flow<List<TaskEvent>>
    @Query("SELECT * FROM task_events WHERE taskId = :id ORDER BY id") suspend fun events(id: String): List<TaskEvent>
    @Query("SELECT * FROM tasks WHERE status NOT IN ('SUCCEEDED','FAILED','BLOCKED','CANCELLED')") suspend fun open(): List<TaskEntity>
    @Query("DELETE FROM tasks WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM tasks WHERE status IN ('SUCCEEDED','FAILED','BLOCKED','CANCELLED')") suspend fun clearFinished()

    /** Returns -1 when the step was already started once. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun claimEffect(effect: EffectEntity): Long
    @Query("UPDATE effects SET finishedAt = :at WHERE `key` = :key") suspend fun finishEffect(key: String, at: Long)
    @Query("SELECT * FROM effects WHERE `key` = :key") suspend fun effect(key: String): EffectEntity?

    @Transaction
    suspend fun move(task: TaskEntity, detail: String): TaskEntity {
        update(task)
        insertEvent(TaskEvent(taskId = task.id, at = task.updatedAt, status = task.status, detail = detail))
        return task
    }
}

@Dao
interface MemoryDao {
    @Insert suspend fun insert(m: MemoryEntity): Long
    @Update suspend fun update(m: MemoryEntity)
    @Query("SELECT * FROM memories WHERE id = :id") suspend fun get(id: Long): MemoryEntity?
    @Query("SELECT * FROM memories WHERE supersededBy IS NULL ORDER BY updatedAt DESC") fun observe(): Flow<List<MemoryEntity>>
    @Query("SELECT * FROM memories WHERE supersededBy IS NULL ORDER BY updatedAt DESC") suspend fun active(): List<MemoryEntity>
    @Query("SELECT * FROM memories") suspend fun all(): List<MemoryEntity>
    @Query("DELETE FROM memories WHERE id = :id OR supersededBy = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM memories") suspend fun clear()

    @Transaction
    suspend fun correct(id: Long, text: String, kind: MemoryKind, now: Long): Long {
        val old = get(id) ?: return -1
        val newId = insert(old.copy(id = 0, text = text, kind = kind, source = "정정", updatedAt = now))
        update(old.copy(supersededBy = newId, updatedAt = now))
        return newId
    }
}

@Dao
interface AgendaDao {
    @Insert suspend fun insertTodo(t: TodoEntity): Long
    @Update suspend fun updateTodo(t: TodoEntity)
    @Query("SELECT * FROM todos WHERE id = :id") suspend fun todo(id: Long): TodoEntity?
    @Query("SELECT * FROM todos ORDER BY done, dueAt IS NULL, dueAt, createdAt") fun observeTodos(): Flow<List<TodoEntity>>
    @Query("SELECT * FROM todos WHERE done = 0 ORDER BY dueAt IS NULL, dueAt, createdAt") suspend fun openTodos(): List<TodoEntity>
    @Query("SELECT * FROM todos") suspend fun allTodos(): List<TodoEntity>
    @Query("DELETE FROM todos WHERE id = :id") suspend fun deleteTodo(id: Long)

    @Insert suspend fun insertReminder(r: ReminderEntity): Long
    @Query("SELECT * FROM reminders WHERE id = :id") suspend fun reminder(id: Long): ReminderEntity?
    @Query("SELECT * FROM reminders WHERE firedAt IS NULL ORDER BY at") fun observeReminders(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM reminders WHERE firedAt IS NULL ORDER BY at") suspend fun pendingReminders(): List<ReminderEntity>
    /** Returns 1 only for the caller that fires it, so a reminder rings once. */
    @Query("UPDATE reminders SET firedAt = :now WHERE id = :id AND firedAt IS NULL") suspend fun markFired(id: Long, now: Long): Int
    @Query("DELETE FROM reminders WHERE id = :id") suspend fun deleteReminder(id: Long)
    @Query("DELETE FROM todos") suspend fun clearTodos()
    @Query("DELETE FROM reminders") suspend fun clearReminders()
}

@Dao
interface MessageDao {
    @Insert suspend fun insert(m: MessageEntity): Long
    @Query("SELECT * FROM (SELECT * FROM messages ORDER BY id DESC LIMIT 200) ORDER BY id") fun observe(): Flow<List<MessageEntity>>
    @Query("SELECT * FROM (SELECT * FROM messages ORDER BY id DESC LIMIT :n) ORDER BY id") suspend fun recent(n: Int): List<MessageEntity>
    @Query("DELETE FROM messages") suspend fun clear()
}

@Database(
    entities = [TaskEntity::class, TaskEvent::class, EffectEntity::class, MemoryEntity::class,
        TodoEntity::class, ReminderEntity::class, MessageEntity::class],
    version = 1,
)
abstract class ItachiDb : RoomDatabase() {
    abstract fun tasks(): TaskDao
    abstract fun memories(): MemoryDao
    abstract fun agenda(): AgendaDao
    abstract fun messages(): MessageDao

    companion object {
        fun open(context: Context): ItachiDb = Room.databaseBuilder(context, ItachiDb::class.java, "itachi.db").build()
    }
}
