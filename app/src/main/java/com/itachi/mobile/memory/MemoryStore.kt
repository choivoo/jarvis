package com.itachi.mobile.memory

import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.data.AgendaDao
import com.itachi.mobile.data.MemoryDao
import com.itachi.mobile.data.MemoryEntity
import com.itachi.mobile.data.ReminderEntity
import com.itachi.mobile.data.TodoEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.sqrt

/**
 * Lexical ranking on character pairs. Korean attaches particles to words, so pairs match
 * "생일은" with "생일" without needing a morphological analyser or an embedding model.
 */
object TextRank {
    private val filler = Regex("(내|나의|제|저의|뭐였지|뭐지|뭐야|무엇|언제|어디|누구|알려줘|기억|이었지|였지|있어)")

    private fun grams(s: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.forEach { w ->
            if (w.length == 1) out.merge(w, 1, Int::plus)
            for (i in 0 until w.length - 1) out.merge(w.substring(i, i + 2), 1, Int::plus)
        }
        return out
    }

    fun score(query: String, text: String): Double {
        val q = grams(filler.replace(query, " ")).ifEmpty { grams(query) }
        val t = grams(text)
        if (q.isEmpty() || t.isEmpty()) return 0.0
        val dot = q.entries.sumOf { (g, n) -> n * (t[g] ?: 0) }.toDouble()
        if (dot == 0.0) return 0.0
        val coverage = q.keys.count { it in t }.toDouble() / q.size
        val norm = sqrt(q.values.sumOf { it * it }.toDouble()) * sqrt(t.values.sumOf { it * it }.toDouble())
        return 0.6 * coverage + 0.4 * dot / norm
    }
}

class MemoryStore(private val dao: MemoryDao, private val agenda: AgendaDao, private val clock: () -> Long = System::currentTimeMillis) {
    val flow = dao.observe()

    /** Saves and reads the row back; the returned entity is what is really on disk. */
    suspend fun remember(text: String, kind: MemoryKind, source: String): MemoryEntity? {
        dao.active().find { it.text == text && it.kind == kind }?.let { return it }
        return dao.get(dao.insert(MemoryEntity(text = text, kind = kind, source = source, createdAt = clock())))
    }

    suspend fun search(query: String, limit: Int = 5): List<MemoryEntity> =
        dao.active().map { it to TextRank.score(query, it.text) }
            .filter { it.second >= MIN_SCORE }
            .sortedWith(compareByDescending<Pair<MemoryEntity, Double>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit).map { it.first }

    suspend fun correct(id: Long, text: String, kind: MemoryKind) = dao.correct(id, text, kind, clock())
    suspend fun delete(id: Long) = dao.delete(id)
    suspend fun exists(id: Long) = dao.get(id) != null

    suspend fun export(): String = json.encodeToString(
        Backup.serializer(),
        Backup(
            createdAt = clock(),
            memories = dao.all().map { BMemory(it.id, it.text, it.kind, it.source, it.createdAt, it.updatedAt, it.supersededBy) },
            todos = agenda.allTodos().map { BTodo(it.title, it.dueAt, it.done, it.createdAt, it.doneAt) },
            reminders = agenda.pendingReminders().filter { !it.focus }.map { BReminder(it.text, it.at) },
        ),
    )

    /** Adds what is in the file and skips entries that already exist. Returns how many were added. */
    suspend fun import(text: String): Int {
        val b = json.decodeFromString(Backup.serializer(), text)
        require(b.format == FORMAT) { "ITACHI 백업 파일이 아닙니다." }
        var added = 0
        val existing = dao.active().map { it.text to it.kind }.toHashSet()
        b.memories.filter { it.supersededBy == null }.forEach {
            if (existing.add(it.text to it.kind)) {
                dao.insert(MemoryEntity(text = it.text, kind = it.kind, source = it.source, createdAt = it.createdAt, updatedAt = it.updatedAt)); added++
            }
        }
        val todos = agenda.allTodos().map { it.title to it.createdAt }.toHashSet()
        b.todos.forEach {
            if (todos.add(it.title to it.createdAt)) { agenda.insertTodo(TodoEntity(title = it.title, dueAt = it.dueAt, done = it.done, createdAt = it.createdAt, doneAt = it.doneAt)); added++ }
        }
        val reminders = agenda.pendingReminders().map { it.text to it.at }.toHashSet()
        b.reminders.filter { it.at > clock() }.forEach {
            if (reminders.add(it.text to it.at)) { agenda.insertReminder(ReminderEntity(text = it.text, at = it.at)); added++ }
        }
        return added
    }

    @Serializable private data class Backup(
        val format: String = FORMAT, val version: Int = 1, val createdAt: Long,
        val memories: List<BMemory>, val todos: List<BTodo>, val reminders: List<BReminder> = emptyList(),
    )
    @Serializable private data class BMemory(val id: Long, val text: String, val kind: MemoryKind, val source: String, val createdAt: Long, val updatedAt: Long, val supersededBy: Long? = null)
    @Serializable private data class BTodo(val title: String, val dueAt: Long? = null, val done: Boolean, val createdAt: Long, val doneAt: Long? = null)
    @Serializable private data class BReminder(val text: String, val at: Long)

    companion object {
        const val MIN_SCORE = 0.3
        private const val FORMAT = "itachi-mobile-backup"
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
