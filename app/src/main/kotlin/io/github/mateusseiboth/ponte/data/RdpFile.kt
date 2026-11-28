package io.github.mateusseiboth.ponte.data

import java.nio.charset.Charset

/**
 * Reads and writes Microsoft's .rdp connection files ("key:type:value" lines, usually UTF-16LE
 * with a byte order mark). Only the settings the app has are mapped; the rest is ignored on
 * import and not written on export. Passwords never travel in these files.
 */
object RdpFile {
    private class Field(
        val key: String,
        val type: Char,
        val read: (Connection, String) -> Connection,
        val write: (Connection) -> String?,
    )

    private fun Boolean.bit() = if (this) "1" else "0"
    private fun String.isOn() = trim() == "1"

    private val AUDIO_MODES = mapOf("0" to AudioMode.LOCAL, "1" to AudioMode.REMOTE, "2" to AudioMode.OFF)
    private val AUDIO_CODES = AUDIO_MODES.entries.associate { (code, mode) -> mode to code }
    private val NETWORKS = mapOf(
        "1" to NetworkProfile.MOBILE, "2" to NetworkProfile.MOBILE, "3" to NetworkProfile.MOBILE,
        "4" to NetworkProfile.BROADBAND, "5" to NetworkProfile.BROADBAND, "6" to NetworkProfile.LAN,
        "7" to NetworkProfile.AUTO,
    )
    private val NETWORK_CODES = mapOf(
        NetworkProfile.MOBILE to "2", NetworkProfile.BROADBAND to "4", NetworkProfile.LAN to "6",
        NetworkProfile.AUTO to "7",
    )

    private fun withAddress(c: Connection, value: String): Connection {
        val parsed = Connection.fromAddress(value) ?: return c
        val keepPort = c.port != Connection.DEFAULT_PORT && parsed.port == Connection.DEFAULT_PORT
        return c.copy(host = parsed.host, port = if (keepPort) c.port else parsed.port)
    }

    /** "DOMAIN\user" carries the domain inside the user name. */
    private fun withUser(c: Connection, value: String): Connection {
        val parts = value.split('\\', limit = 2)
        if (parts.size == 2) return c.copy(domain = parts[0], username = parts[1])
        return c.copy(username = value)
    }

    private fun withGateway(c: Connection, value: String): Connection {
        val parsed = Connection.fromAddress(value) ?: return c
        val port = if (parsed.port == Connection.DEFAULT_PORT) 443 else parsed.port
        return c.copy(gateway = c.gateway.copy(host = parsed.host, port = port))
    }

    private fun gatewayAddress(c: Connection): String? {
        if (c.gateway.host.isBlank()) return null
        return if (c.gateway.port == 443) c.gateway.host else "${c.gateway.host}:${c.gateway.port}"
    }

    private val FIELDS = listOf(
        Field("full address", 's', ::withAddress) { it.host },
        Field("server port", 'i', { c, v -> v.trim().toIntOrNull()?.let { c.copy(port = it) } ?: c }) { it.port.toString() },
        Field("username", 's', ::withUser) { it.username.ifBlank { null } },
        Field("domain", 's', { c, v -> c.copy(domain = v) }) { it.domain.ifBlank { null } },
        Field("gatewayhostname", 's', ::withGateway, ::gatewayAddress),
        Field("gatewayusagemethod", 'i', { c, v -> c.copy(gateway = c.gateway.copy(enabled = v.trim() in setOf("1", "2"))) }) {
            if (it.gateway.enabled) "1" else "0"
        },
        Field("promptcredentialonce", 'i', { c, v -> c.copy(gateway = c.gateway.copy(sameCredentials = v.isOn())) }) {
            it.gateway.sameCredentials.bit()
        },
        Field("dynamic resolution", 'i', { c, v ->
            c.copy(display = c.display.copy(resolution = if (v.isOn()) ResolutionMode.MATCH_WINDOW else ResolutionMode.FIXED))
        }) { (it.display.resolution == ResolutionMode.MATCH_WINDOW).bit() },
        Field("desktopwidth", 'i', { c, v -> v.trim().toIntOrNull()?.let { c.copy(display = c.display.copy(width = it)) } ?: c }) {
            it.display.width.toString()
        },
        Field("desktopheight", 'i', { c, v -> v.trim().toIntOrNull()?.let { c.copy(display = c.display.copy(height = it)) } ?: c }) {
            it.display.height.toString()
        },
        Field("desktopscalefactor", 'i', { c, v -> v.trim().toIntOrNull()?.let { c.copy(display = c.display.copy(scale = it)) } ?: c }) {
            it.display.scale.takeIf { s -> s > 0 }?.toString()
        },
        Field("smart sizing", 'i', { c, v ->
            c.copy(display = c.display.copy(scaling = if (v.isOn()) ScalingMode.FIT else ScalingMode.ACTUAL_SIZE))
        }) { (it.display.scaling == ScalingMode.FIT).bit() },
        Field("session bpp", 'i', { c, v -> v.trim().toIntOrNull()?.let { c.copy(display = c.display.copy(colorDepth = it)) } ?: c }) {
            it.display.colorDepth.toString()
        },
        Field("audiomode", 'i', { c, v -> c.copy(redirection = c.redirection.copy(audio = AUDIO_MODES[v.trim()] ?: AudioMode.LOCAL)) }) {
            AUDIO_CODES.getValue(it.redirection.audio)
        },
        Field("audiocapturemode", 'i', { c, v -> c.copy(redirection = c.redirection.copy(microphone = v.isOn())) }) {
            it.redirection.microphone.bit()
        },
        Field("redirectclipboard", 'i', { c, v -> c.copy(redirection = c.redirection.copy(clipboard = v.isOn())) }) {
            it.redirection.clipboard.bit()
        },
        Field("disable wallpaper", 'i', { c, v -> c.copy(performance = c.performance.copy(wallpaper = !v.isOn())) }) {
            (!it.performance.wallpaper).bit()
        },
        Field("allow font smoothing", 'i', { c, v -> c.copy(performance = c.performance.copy(fontSmoothing = v.isOn())) }) {
            it.performance.fontSmoothing.bit()
        },
        Field("allow desktop composition", 'i', { c, v -> c.copy(performance = c.performance.copy(desktopComposition = v.isOn())) }) {
            it.performance.desktopComposition.bit()
        },
        Field("disable menu anims", 'i', { c, v -> c.copy(performance = c.performance.copy(animations = !v.isOn())) }) {
            (!it.performance.animations).bit()
        },
        Field("connection type", 'i', { c, v -> c.copy(performance = c.performance.copy(network = NETWORKS[v.trim()] ?: NetworkProfile.AUTO)) }) {
            NETWORK_CODES.getValue(it.performance.network)
        },
        Field("enablecredsspsupport", 'i', { c, v -> if (v.trim() == "0") c.copy(security = SecurityMode.TLS) else c }) {
            (it.security != SecurityMode.TLS && it.security != SecurityMode.RDP).bit()
        },
    )

    private val BY_KEY = FIELDS.associateBy { it.key }

    fun parse(bytes: ByteArray, fallbackName: String): Connection {
        val text = decode(bytes)
        val parsed = text.lineSequence().mapNotNull(::splitLine).fold(Connection()) { connection, (key, value) ->
            BY_KEY[key]?.read?.invoke(connection, value) ?: connection
        }
        return parsed.copy(name = fallbackName.removeSuffix(".rdp"))
    }

    fun write(connection: Connection): ByteArray {
        val lines = FIELDS.mapNotNull { field -> field.write(connection)?.let { "${field.key}:${field.type}:$it" } }
        val body = lines.joinToString("\r\n", postfix = "\r\n")
        return byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + body.toByteArray(Charsets.UTF_16LE)
    }

    private fun splitLine(line: String): Pair<String, String>? {
        val parts = line.trim().split(':', limit = 3)
        if (parts.size < 3) return null
        return parts[0].lowercase() to parts[2]
    }

    private val BOMS: List<Pair<ByteArray, Charset>> = listOf(
        byteArrayOf(0xFF.toByte(), 0xFE.toByte()) to Charsets.UTF_16LE,
        byteArrayOf(0xFE.toByte(), 0xFF.toByte()) to Charsets.UTF_16BE,
        byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) to Charsets.UTF_8,
    )

    private fun decode(bytes: ByteArray): String {
        val (bom, charset) = BOMS.firstOrNull { (bom, _) -> bytes.size >= bom.size && bytes.copyOf(bom.size).contentEquals(bom) }
            ?: return guessCharset(bytes)
        return String(bytes, bom.size, bytes.size - bom.size, charset)
    }

    /** Without a mark, a zero in every second byte means UTF-16LE. */
    private fun guessCharset(bytes: ByteArray): String {
        val looksWide = bytes.size >= 2 && bytes[1] == 0.toByte()
        return String(bytes, if (looksWide) Charsets.UTF_16LE else Charsets.UTF_8)
    }
}
