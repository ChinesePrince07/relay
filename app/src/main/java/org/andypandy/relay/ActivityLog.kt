package org.andypandy.relay

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The activity log: one JSON file in filesDir, newest first, guarded by a Mutex. */
object ActivityLog {
    private val json = LOG_JSON
    private val mutex = Mutex()
    private val state = MutableStateFlow<List<LogEntry>>(emptyList())
    private var file: File? = null

    val entries: StateFlow<List<LogEntry>> = state.asStateFlow()

    suspend fun load(context: Context) {
        mutex.withLock {
            ensureLoaded(context)
        }
    }

    suspend fun add(context: Context, entry: LogEntry) {
        edit(context) { addCapped(it, entry) }
    }

    suspend fun update(context: Context, id: Long, change: (LogEntry) -> LogEntry) {
        edit(context) { log -> log.map { if (it.id == id) change(it) else it } }
    }

    suspend fun clear(context: Context) {
        edit(context) { emptyList() }
    }

    fun find(id: Long): LogEntry? = state.value.firstOrNull { it.id == id }

    private suspend fun edit(context: Context, change: (List<LogEntry>) -> List<LogEntry>) {
        mutex.withLock {
            val target = ensureLoaded(context)
            val next = change(state.value)
            withContext(Dispatchers.IO) {
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.writeText(json.encodeToString(next))
                tmp.renameTo(target)
            }
            state.value = next
        }
    }

    // ponytail: loaded once per process; receivers and the UI share the same process.
    private suspend fun ensureLoaded(context: Context): File {
        file?.let { return it }
        val target = File(context.applicationContext.filesDir, "activity.json")
        val loaded = withContext(Dispatchers.IO) {
            runCatching { json.decodeFromString<List<LogEntry>>(target.readText()) }
                .getOrDefault(emptyList())
        }
        state.value = loaded
        file = target
        return target
    }
}
