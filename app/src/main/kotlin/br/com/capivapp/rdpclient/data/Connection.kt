package br.com.capivapp.rdpclient.data

import java.util.UUID
import kotlinx.serialization.Serializable

/** A saved remote computer. Passwords are stored encrypted ([CredentialVault]), never in clear. */
@Serializable
data class Connection(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val username: String = "",
    val domain: String = "",
    val passwordSecret: String? = null,
    val security: SecurityMode = SecurityMode.AUTO,
    val gateway: Gateway = Gateway(),
    val display: DisplayOptions = DisplayOptions(),
    val performance: Performance = Performance(),
    val redirection: Redirection = Redirection(),
    val input: InputOptions = InputOptions(),
    val lastUsed: Long = 0,
) {
    /** What the list shows: the name, or the address when there is none. */
    val title: String get() = name.ifBlank { address }

    val address: String get() = if (port == DEFAULT_PORT) host else "$host:$port"

    companion object {
        const val DEFAULT_PORT = 3389

        /** "host", "host:port" or "[v6]:port", as typed in quick connect. */
        fun fromAddress(text: String): Connection? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            val match = ADDRESS.matchEntire(trimmed) ?: return null
            val host = match.groups["v6"]?.value ?: match.groups["host"]?.value ?: return null
            val port = match.groups["port"]?.value?.toIntOrNull() ?: DEFAULT_PORT
            if (port !in 1..65535) return null
            return Connection(host = host, port = port)
        }

        private val ADDRESS = Regex("""^(?:\[(?<v6>[0-9A-Fa-f:.]+)]|(?<host>[^\s:/\[\]]+))(?::(?<port>\d{1,5}))?$""")
    }
}

@Serializable
enum class SecurityMode { AUTO, NLA, TLS, RDP }

@Serializable
data class Gateway(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = 443,
    val sameCredentials: Boolean = true,
    val username: String = "",
    val domain: String = "",
    val passwordSecret: String? = null,
)

@Serializable
enum class ResolutionMode {
    /** The remote desktop follows the window size (display control channel). */
    MATCH_WINDOW,

    /** A fixed size, scaled into the window. */
    FIXED,
}

@Serializable
enum class ScalingMode {
    /** The whole desktop is visible, keeping its proportions. */
    FIT,

    /** One remote pixel per device pixel; the view pans. */
    ACTUAL_SIZE,
}

@Serializable
data class DisplayOptions(
    val resolution: ResolutionMode = ResolutionMode.MATCH_WINDOW,
    val width: Int = 1920,
    val height: Int = 1080,
    /** Desktop scale in percent; 0 follows the device density. */
    val scale: Int = 0,
    val colorDepth: Int = 32,
    val scaling: ScalingMode = ScalingMode.FIT,
)

@Serializable
enum class NetworkProfile { AUTO, LAN, BROADBAND, MOBILE }

@Serializable
data class Performance(
    val network: NetworkProfile = NetworkProfile.AUTO,
    val graphicsPipeline: Boolean = true,
    val h264: Boolean = true,
    val wallpaper: Boolean = false,
    val fontSmoothing: Boolean = true,
    val desktopComposition: Boolean = true,
    val animations: Boolean = false,
)

@Serializable
enum class AudioMode { LOCAL, REMOTE, OFF }

@Serializable
data class SharedFolder(val name: String, val uri: String)

@Serializable
data class Redirection(
    val clipboard: Boolean = true,
    val audio: AudioMode = AudioMode.LOCAL,
    val microphone: Boolean = false,
    val folders: List<SharedFolder> = emptyList(),
)

@Serializable
enum class TouchMode {
    /** The screen works like a laptop touchpad that moves a pointer. */
    TOUCHPAD,

    /** A tap clicks where the finger is. */
    DIRECT,
}

@Serializable
data class InputOptions(
    val touchMode: TouchMode = TouchMode.TOUCHPAD,
    val extraKeys: Boolean = true,
    val captureShortcuts: Boolean = false,
)
