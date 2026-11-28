package br.com.capivapp.rdpclient.rdp

import android.content.Context
import android.os.Build
import android.provider.Settings
import br.com.capivapp.rdpclient.PonteApp
import br.com.capivapp.rdpclient.data.Connection
import br.com.capivapp.rdpclient.data.CredentialVault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The open sessions, each shown by its own window (SessionActivity). */
class SessionManager(private val app: PonteApp) : RdpSession.Listener {
    private val list = MutableStateFlow<List<RdpSession>>(emptyList())
    private var nextId = 1

    val sessions: StateFlow<List<RdpSession>> = list.asStateFlow()

    val hasH264: Boolean by lazy { runCatching { RdpNative.hasH264Decoder() }.getOrDefault(false) }

    fun open(connection: Connection): RdpSession {
        val session = RdpSession(nextId++, connection, app, this)
        list.update { it + session }
        app.connections.markUsed(connection.id)
        SessionService.update(app)
        return session
    }

    fun find(id: Int): RdpSession? = list.value.firstOrNull { it.id == id }

    /** Ends and forgets a session (its window closed). */
    fun close(id: Int) {
        val session = find(id) ?: return
        list.update { it - session }
        session.disconnect()
        session.close()
        SessionService.update(app)
    }

    fun closeAll() = list.value.map { it.id }.forEach(::close)

    /** Sessions still open or about to connect. */
    val activeCount: Int get() = list.value.count { it.state.value !is SessionState.Ended }

    fun environment(session: RdpSession, width: Int, height: Int, density: Float): SessionEnvironment {
        val connection = app.connections.find(session.connection.id) ?: session.connection
        return SessionEnvironment(
            width = width,
            height = height,
            scale = scaleFor(density),
            configPath = app.certificates.configPath.absolutePath,
            clientName = clientName(app),
            keyboardLayout = KeyboardLayouts.current(app),
            // The connection's own H.264 option applies only when the app wide switch is on.
            hasH264 = hasH264 && app.settings.preferences.value.experimentalH264,
            password = CredentialVault.decrypt(connection.passwordSecret),
            gatewayPassword = CredentialVault.decrypt(connection.gateway.passwordSecret),
        )
    }

    override fun onSessionEnded(session: RdpSession) {
        SessionService.update(app)
    }

    override fun onCredentialsSaved(session: RdpSession, answer: CredentialsAnswer, gateway: Boolean) {
        val saved = app.connections.find(session.connection.id) ?: return
        val secret = CredentialVault.seal(answer.password)
        val updated = if (gateway) {
            saved.copy(gateway = saved.gateway.copy(username = answer.user, domain = answer.domain, passwordSecret = secret))
        } else {
            saved.copy(username = answer.user, domain = answer.domain, passwordSecret = secret)
        }
        app.connections.save(updated)
    }

    private companion object {
        /** Windows desktop scale steps; phones get a larger one so text stays readable. */
        val SCALE_STEPS = listOf(100, 125, 150, 175, 200, 250, 300)

        fun scaleFor(density: Float): Int {
            val wanted = (density / 1.5f * 100).toInt()
            return SCALE_STEPS.lastOrNull { it <= wanted } ?: 100
        }

        /** The name the remote computer sees: the device name, at most 15 characters. */
        fun clientName(context: Context): String {
            val name = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
            return name.filter { it.isLetterOrDigit() || it == '-' }.take(15).ifEmpty { "Android" }
        }
    }
}
