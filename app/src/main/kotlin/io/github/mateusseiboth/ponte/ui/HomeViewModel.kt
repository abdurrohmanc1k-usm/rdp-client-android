package io.github.mateusseiboth.ponte.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mateusseiboth.ponte.R
import io.github.mateusseiboth.ponte.data.Connection
import io.github.mateusseiboth.ponte.data.CredentialVault
import io.github.mateusseiboth.ponte.data.RdpFile
import io.github.mateusseiboth.ponte.ponte
import io.github.mateusseiboth.ponte.rdp.RdpSession
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the main window is; the last entry is on screen. */
sealed interface Screen {
    data object Home : Screen
    data class Edit(val id: String?, val draft: Connection? = null) : Screen
    data object Settings : Screen
    data object About : Screen
}

/** A short message for the snackbar: a string resource and its arguments. */
data class UiMessage(val text: Int, val args: List<Any> = emptyList())

data class HomeLists(val recent: List<Connection>, val all: List<Connection>)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.ponte
    val query = MutableStateFlow("")
    val connections: StateFlow<List<Connection>> = app.connections.connections
    val sessions: StateFlow<List<RdpSession>> = app.sessions.sessions
    val stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))
    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    private val sessionChannel = Channel<Int>(Channel.BUFFERED)

    val messages = messageChannel.receiveAsFlow()

    /** Sessions to show in their own window. */
    val openSession = sessionChannel.receiveAsFlow()

    val lists: StateFlow<HomeLists> = combine(connections, query) { all, text ->
        val matches = all.filter { it.matches(text) }.sortedBy { it.title.lowercase() }
        val recent = if (text.isBlank()) all.filter { it.lastUsed > 0 }.sortedByDescending { it.lastUsed }.take(RECENT_COUNT) else emptyList()
        HomeLists(recent, matches)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeLists(emptyList(), emptyList()))

    private fun Connection.matches(text: String): Boolean {
        if (text.isBlank()) return true
        return listOf(name, host, username, domain).any { it.contains(text.trim(), ignoreCase = true) }
    }

    fun navigate(screen: Screen) {
        stack.value = stack.value + screen
    }

    fun back(): Boolean {
        if (stack.value.size <= 1) return false
        stack.value = stack.value.dropLast(1)
        return true
    }

    fun connect(connection: Connection) {
        val session = app.sessions.open(connection)
        sessionChannel.trySend(session.id)
    }

    /** "host[:port]" typed in quick connect: a one-off connection that is not saved. */
    fun quickConnect(address: String) {
        val connection = Connection.fromAddress(address)
        if (connection == null) {
            messageChannel.trySend(UiMessage(R.string.message_bad_address))
            return
        }
        val existing = connections.value.firstOrNull { it.host.equals(connection.host, true) && it.port == connection.port }
        connect(existing ?: connection)
    }

    fun save(connection: Connection, password: String?, gatewayPassword: String?) {
        // null keeps the saved password, an empty one forgets it.
        val withSecrets = connection.copy(
            passwordSecret = if (password == null) connection.passwordSecret else CredentialVault.seal(password),
            gateway = connection.gateway.copy(
                passwordSecret = if (gatewayPassword == null) connection.gateway.passwordSecret else CredentialVault.seal(gatewayPassword),
            ),
        )
        app.connections.save(withSecrets)
        back()
    }

    fun delete(connection: Connection) {
        app.connections.delete(connection.id)
        messageChannel.trySend(UiMessage(R.string.message_deleted, listOf(connection.title)))
    }

    fun duplicate(connection: Connection) {
        navigate(Screen.Edit(null, connection.copy(id = UUID.randomUUID().toString(), name = connection.title, lastUsed = 0)))
    }

    fun importRdp(uri: Uri) = viewModelScope.launch {
        val imported = withContext(Dispatchers.IO) {
            runCatching {
                val resolver = getApplication<Application>().contentResolver
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                RdpFile.parse(bytes, displayName(uri) ?: "")
            }.getOrNull()
        }
        if (imported == null || imported.host.isBlank()) {
            messageChannel.trySend(UiMessage(R.string.message_import_failed))
            return@launch
        }
        navigate(Screen.Edit(null, imported))
    }

    fun exportRdp(connection: Connection, uri: Uri) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(RdpFile.write(connection)) } != null
            }.getOrDefault(false)
        }
        messageChannel.trySend(UiMessage(if (ok) R.string.message_exported else R.string.message_export_failed))
    }

    fun disconnect(session: RdpSession) = app.sessions.close(session.id)

    fun show(sessionId: Int) {
        sessionChannel.trySend(sessionId)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    private companion object {
        const val RECENT_COUNT = 6
    }
}
