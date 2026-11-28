package io.github.mateusseiboth.ponte.rdp

import io.github.mateusseiboth.ponte.data.AudioMode
import io.github.mateusseiboth.ponte.data.Connection
import io.github.mateusseiboth.ponte.data.NetworkProfile
import io.github.mateusseiboth.ponte.data.ResolutionMode
import io.github.mateusseiboth.ponte.data.SecurityMode

/** What a session needs besides the saved connection: the window, the device and the secrets. */
data class SessionEnvironment(
    val width: Int,
    val height: Int,
    val scale: Int,
    val configPath: String,
    val clientName: String,
    val keyboardLayout: Int,
    val hasH264: Boolean,
    val password: String?,
    val gatewayPassword: String?,
)

/** Turns a connection into FreeRDP settings (name without the "FreeRDP_" prefix to value). */
object SettingsMapper {
    private data class Security(val nla: Boolean, val tls: Boolean, val rdp: Boolean)

    private val SECURITY = mapOf(
        SecurityMode.AUTO to Security(nla = true, tls = true, rdp = true),
        SecurityMode.NLA to Security(nla = true, tls = false, rdp = false),
        SecurityMode.TLS to Security(nla = false, tls = true, rdp = false),
        SecurityMode.RDP to Security(nla = false, tls = false, rdp = true),
    )

    /** MS-RDPBCGR connection types. */
    private val CONNECTION_TYPE = mapOf(
        NetworkProfile.MOBILE to 2,
        NetworkProfile.BROADBAND to 4,
        NetworkProfile.LAN to 6,
        NetworkProfile.AUTO to 7,
    )

    private const val GATEWAY_DIRECT = 1
    private const val RECONNECT_TRIES = 30
    private const val OS_ANDROID = 7

    /** Windows accepts these device scale factors only. */
    private fun deviceScale(scale: Int) = when {
        scale >= 180 -> 180
        scale >= 140 -> 140
        else -> 100
    }

    fun build(c: Connection, env: SessionEnvironment): List<Pair<String, String>> {
        val security = SECURITY.getValue(c.security)
        val matchWindow = c.display.resolution == ResolutionMode.MATCH_WINDOW
        val width = if (matchWindow) env.width else c.display.width
        val height = if (matchWindow) env.height else c.display.height
        val scale = c.display.scale.takeIf { it > 0 } ?: env.scale
        val h264 = c.performance.graphicsPipeline && c.performance.h264 && env.hasH264
        val perf = c.performance
        val gateway = c.gateway

        val settings = mutableListOf(
            "ServerHostname" to c.host,
            "ServerPort" to c.port.toString(),
            "Username" to c.username,
            "Domain" to c.domain,
            "NlaSecurity" to security.nla.flag(),
            "TlsSecurity" to security.tls.flag(),
            "RdpSecurity" to security.rdp.flag(),
            "ExtSecurity" to "FALSE",
            "DesktopWidth" to (width and 1.inv()).coerceAtLeast(200).toString(),
            "DesktopHeight" to height.coerceAtLeast(200).toString(),
            "DesktopScaleFactor" to scale.toString(),
            "DeviceScaleFactor" to deviceScale(scale).toString(),
            "ColorDepth" to c.display.colorDepth.toString(),
            "SupportDisplayControl" to matchWindow.flag(),
            "DynamicResolutionUpdate" to matchWindow.flag(),
            "SupportGraphicsPipeline" to perf.graphicsPipeline.flag(),
            "GfxH264" to h264.flag(),
            "GfxAVC444" to h264.flag(),
            "GfxAVC444v2" to h264.flag(),
            "GfxProgressive" to "TRUE",
            "RemoteFxCodec" to "TRUE",
            "FrameMarkerCommandEnabled" to "TRUE",
            "SurfaceFrameMarkerEnabled" to "TRUE",
            "AudioPlayback" to (c.redirection.audio == AudioMode.LOCAL).flag(),
            "RemoteConsoleAudio" to (c.redirection.audio == AudioMode.REMOTE).flag(),
            "AudioCapture" to c.redirection.microphone.flag(),
            "RedirectClipboard" to c.redirection.clipboard.flag(),
            "DisableWallpaper" to (!perf.wallpaper).flag(),
            "AllowFontSmoothing" to perf.fontSmoothing.flag(),
            "AllowDesktopComposition" to perf.desktopComposition.flag(),
            "DisableFullWindowDrag" to (!perf.animations).flag(),
            "DisableMenuAnims" to (!perf.animations).flag(),
            "ConnectionType" to CONNECTION_TYPE.getValue(perf.network).toString(),
            "NetworkAutoDetect" to (perf.network == NetworkProfile.AUTO).flag(),
            "AutoReconnectionEnabled" to "TRUE",
            "AutoReconnectMaxRetries" to RECONNECT_TRIES.toString(),
            "TcpKeepAlive" to "TRUE",
            "ConfigPath" to env.configPath,
            "ClientHostname" to env.clientName,
            "KeyboardLayout" to env.keyboardLayout.toString(),
            "UnicodeInput" to "TRUE",
            "HasHorizontalWheel" to "TRUE",
            "HasExtendedMouseEvent" to "TRUE",
            "MultiTouchInput" to "TRUE",
            "OsMajorType" to OS_ANDROID.toString(),
            "GatewayEnabled" to gateway.enabled.flag(),
        )
        env.password?.let { settings += "Password" to it }
        if (gateway.enabled) settings += gatewaySettings(c, env)
        return settings
    }

    private fun gatewaySettings(c: Connection, env: SessionEnvironment): List<Pair<String, String>> {
        val gateway = c.gateway
        val same = gateway.sameCredentials
        val list = mutableListOf(
            "GatewayHostname" to gateway.host,
            "GatewayPort" to gateway.port.toString(),
            "GatewayUsageMethod" to GATEWAY_DIRECT.toString(),
            "GatewayHttpTransport" to "TRUE",
            "GatewayRpcTransport" to "TRUE",
            "GatewayUseSameCredentials" to same.flag(),
            "GatewayUsername" to if (same) c.username else gateway.username,
            "GatewayDomain" to if (same) c.domain else gateway.domain,
        )
        val password = if (same) env.password else env.gatewayPassword
        password?.let { list += "GatewayPassword" to it }
        return list
    }

    private fun Boolean.flag() = if (this) "TRUE" else "FALSE"
}
