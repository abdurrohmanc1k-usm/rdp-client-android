package io.github.mateusseiboth.ponte.data

import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/**
 * The saved connections, kept in one JSON file in the app's private storage. Reads happen once;
 * every change is written in the background through a temporary file, so a crash never leaves a
 * half written list.
 */
class ConnectionStore(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "connections.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val state = MutableStateFlow(load())

    val connections: StateFlow<List<Connection>> = state.asStateFlow()

    fun find(id: String): Connection? = state.value.firstOrNull { it.id == id }

    fun save(connection: Connection) = change { list ->
        val index = list.indexOfFirst { it.id == connection.id }
        if (index < 0) list + connection else list.toMutableList().also { it[index] = connection }
    }

    fun delete(id: String) = change { list -> list.filterNot { it.id == id } }

    fun markUsed(id: String, now: Long = System.currentTimeMillis()) = change { list ->
        list.map { if (it.id == id) it.copy(lastUsed = now) else it }
    }

    private fun change(transform: (List<Connection>) -> List<Connection>) {
        state.update(transform)
        val snapshot = state.value
        scope.launch(Dispatchers.IO) { write(snapshot) }
    }

    private fun load(): List<Connection> = runCatching {
        if (!file.exists()) return emptyList()
        json.decodeFromString<List<Connection>>(file.readText())
    }.getOrDefault(emptyList())

    @Synchronized
    private fun write(list: List<Connection>) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(list))
        temp.renameTo(file)
    }
}
