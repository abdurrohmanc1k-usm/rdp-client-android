package br.com.capivapp.rdpclient.ui.session

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardAlt
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import br.com.capivapp.rdpclient.R
import br.com.capivapp.rdpclient.data.ResolutionMode
import br.com.capivapp.rdpclient.data.TouchMode
import br.com.capivapp.rdpclient.ponte
import br.com.capivapp.rdpclient.data.SecurityMode
import br.com.capivapp.rdpclient.rdp.RdpErrors
import br.com.capivapp.rdpclient.rdp.RdpSession
import br.com.capivapp.rdpclient.rdp.Scancodes
import br.com.capivapp.rdpclient.rdp.SessionPrompt
import br.com.capivapp.rdpclient.rdp.SessionState
import br.com.capivapp.rdpclient.rdp.SessionStats
import kotlinx.coroutines.delay

/** Waits this long after the window stops changing before asking the server for a new size. */
private const val RESIZE_DEBOUNCE_MS = 400L

private val NEXT_TOUCH = mapOf(TouchMode.TOUCHPAD to TouchMode.DIRECT, TouchMode.DIRECT to TouchMode.TOUCHPAD)
private val TOUCH_ICONS = mapOf(TouchMode.TOUCHPAD to Icons.Filled.Mouse, TouchMode.DIRECT to Icons.Filled.TouchApp)
private val TOUCH_LABELS = mapOf(TouchMode.TOUCHPAD to R.string.touch_touchpad, TouchMode.DIRECT to R.string.touch_direct)

@Composable
fun SessionScreen(session: RdpSession, haptics: Boolean, onFullScreen: (Boolean) -> Unit, onKeyboardCapture: (Boolean) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val state by session.state.collectAsState()
    val desktop by session.desktop.collectAsState()
    val pointer by session.pointer.collectAsState()
    val pointerPosition by session.pointerPosition.collectAsState()
    val hasFrame by session.hasFrame.collectAsState()
    val prompt by session.prompt.collectAsState()
    val connection = session.connection

    var touchMode by remember { mutableStateOf(connection.input.touchMode) }
    var extraKeys by remember { mutableStateOf(connection.input.extraKeys) }
    var capture by remember { mutableStateOf(connection.input.captureShortcuts) }
    var toolbar by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var fullScreen by remember { mutableStateOf(context.ponte.settings.preferences.value.fullScreen) }
    var askDisconnect by remember { mutableStateOf(false) }
    var windowSize by remember { mutableStateOf(0 to 0) }
    var latched by remember { mutableStateOf(emptySet<Int>()) }
    var keyboardOpen by remember { mutableStateOf(false) }
    val imeBottom = WindowInsets.ime.getBottom(density)

    val view = remember(session) {
        RemoteDesktopView(context, session).apply {
            this.haptics = haptics
            setScaling(connection.display.scaling)
            onWindowSize = { w, h -> windowSize = w to h }
            onLatchChanged = { latched = it }
        }
    }

    LaunchedEffect(desktop) { if (!desktop.isEmpty) view.setDesktop(desktop.width, desktop.height) }
    LaunchedEffect(pointer) { view.setPointer(pointer) }
    LaunchedEffect(pointerPosition) { view.movePointer(pointerPosition.first, pointerPosition.second) }
    LaunchedEffect(touchMode) { view.setTouchMode(touchMode) }
    LaunchedEffect(imeBottom) { if (imeBottom == 0) keyboardOpen = false }
    LaunchedEffect(fullScreen) { onFullScreen(fullScreen) }
    LaunchedEffect(capture) {
        onKeyboardCapture(capture)
        if (capture || session.state.value == SessionState.Connected) {
            Toast.makeText(context, if (capture) R.string.hint_capture_on else R.string.hint_capture_off, Toast.LENGTH_LONG).show()
        }
    }

    // The first size starts the session; later ones resize the remote desktop.
    LaunchedEffect(windowSize) {
        val (w, h) = windowSize
        if (w <= 0 || h <= 0) return@LaunchedEffect
        if (session.state.value == SessionState.Idle) {
            session.start(context.ponte.sessions.environment(session, w, h, density.density))
            return@LaunchedEffect
        }
        if (connection.display.resolution != ResolutionMode.MATCH_WINDOW) return@LaunchedEffect
        delay(RESIZE_DEBOUNCE_MS)
        val env = context.ponte.sessions.environment(session, w, h, density.density)
        session.requestLayout(w, h, connection.display.scale.takeIf { it > 0 } ?: env.scale)
    }

    // Ending on purpose closes the window; a failure stays on screen to explain it.
    LaunchedEffect(state) {
        val ended = state as? SessionState.Ended ?: return@LaunchedEffect
        if (RdpErrors.isUserEnded(ended.error)) onClose()
    }

    DisposableEffect(view) { onDispose { view.releaseKeys() } }

    BackHandler {
        if (toolbar) askDisconnect = true else toolbar = true
    }

    // The keyboard takes the bottom of the window: the session gets what is left above it and the
    // extra keys sit right on top of the keyboard. A floating keyboard takes nothing.
    Column(Modifier.fillMaxSize().background(Color.Black).imePadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { view },
                // Told before the new size is laid out, so the view keeps its scale while it shrinks.
                update = { it.setKeyboardVisible(imeBottom > 0) },
                modifier = Modifier.fillMaxSize(),
            )

            ConnectingOverlay(state, hasFrame, connection.title, onCancel = { session.disconnect() })

            Column(Modifier.align(Alignment.TopCenter).safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                AnimatedVisibility(toolbar, enter = slideInVertically() + fadeIn(), exit = slideOutVertically() + fadeOut()) {
                    Toolbar(
                        touchMode = touchMode,
                        fullScreen = fullScreen,
                        extraKeys = extraKeys,
                        capture = capture,
                        onCapture = { capture = !capture },
                        onShortcut = { session.chord(*it) },
                        onKeyboard = {
                            keyboardOpen = !keyboardOpen
                            if (keyboardOpen) view.showKeyboard() else view.hideKeyboard()
                        },
                        onExtraKeys = { extraKeys = !extraKeys },
                        onTouchMode = { touchMode = NEXT_TOUCH.getValue(touchMode) },
                        onCtrlAltDel = { session.chord(Scancodes.LEFT_CTRL, Scancodes.LEFT_ALT, Scancodes.DELETE) },
                        onFit = { view.setScaling(connection.display.scaling) },
                        onFullScreen = { fullScreen = !fullScreen },
                        onInfo = { info = !info },
                        onDisconnect = { askDisconnect = true },
                        onHide = { toolbar = false },
                    )
                }
                if (!toolbar) Handle { toolbar = true }
            }

            if (info) InfoCard(session, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 64.dp, end = 12.dp))
        }
        if (extraKeys && state == SessionState.Connected) {
            ExtraKeysBar(
                view,
                latched,
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            )
        }
    }

    prompt?.let { PromptDialog(it) }

    (state as? SessionState.Ended)?.takeIf { !RdpErrors.isUserEnded(it.error) }?.let { ended ->
        EndedDialog(ended.error, connection.security, onReconnect = { session.reconnect() }, onClose = onClose)
    }

    if (askDisconnect) {
        AlertDialog(
            onDismissRequest = { askDisconnect = false },
            title = { Text(stringResource(R.string.disconnect_title, connection.title)) },
            confirmButton = {
                TextButton(onClick = {
                    askDisconnect = false
                    session.disconnect()
                }) { Text(stringResource(R.string.action_disconnect)) }
            },
            dismissButton = { TextButton(onClick = { askDisconnect = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ConnectingOverlay(state: SessionState, hasFrame: Boolean, title: String, onCancel: () -> Unit) {
    val reconnecting = state as? SessionState.Reconnecting
    val visible = state == SessionState.Idle || state == SessionState.Connecting || reconnecting != null ||
        (state == SessionState.Connected && !hasFrame)
    if (!visible) return
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (hasFrame) 0.55f else 1f)), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.DesktopWindows, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(12.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(16.dp))
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                val text = reconnecting?.let { stringResource(R.string.state_reconnecting_attempt, it.attempt, it.max) } ?: stringResource(R.string.state_connecting)
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (reconnecting != null) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                }
            }
        }
    }
}

/** A small tab at the top edge that brings the toolbar down. */
@Composable
private fun Handle(onClick: () -> Unit) {
    Box(
        Modifier.padding(top = 2.dp).size(width = 56.dp, height = 20.dp).clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.ExpandMore, contentDescription = stringResource(R.string.action_show_toolbar), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Toolbar(
    touchMode: TouchMode,
    fullScreen: Boolean,
    extraKeys: Boolean,
    capture: Boolean,
    onCapture: () -> Unit,
    onShortcut: (IntArray) -> Unit,
    onKeyboard: () -> Unit,
    onExtraKeys: () -> Unit,
    onTouchMode: () -> Unit,
    onCtrlAltDel: () -> Unit,
    onFit: () -> Unit,
    onFullScreen: () -> Unit,
    onInfo: () -> Unit,
    onDisconnect: () -> Unit,
    onHide: () -> Unit,
) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.padding(8.dp)) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton(Icons.Filled.Keyboard, R.string.action_keyboard, onKeyboard)
            ToolButton(Icons.Filled.KeyboardAlt, R.string.action_extra_keys, onExtraKeys, selected = extraKeys)
            ToolButton(Icons.Filled.KeyboardCommandKey, R.string.action_capture_shortcuts, onCapture, selected = capture)
            ToolButton(TOUCH_ICONS.getValue(touchMode), TOUCH_LABELS.getValue(touchMode), onTouchMode)
            ToolButton(Icons.Filled.ZoomOutMap, R.string.action_fit, onFit)
            ToolButton(if (fullScreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, R.string.action_full_screen, onFullScreen)
            ToolButton(Icons.Filled.Info, R.string.action_info, onInfo)
            TextButton(onClick = onCtrlAltDel) { Text(stringResource(R.string.key_ctrl_alt_del)) }
            ShortcutsMenu(onShortcut)
            ToolButton(Icons.Filled.LinkOff, R.string.action_disconnect, onDisconnect)
            ToolButton(Icons.Filled.ExpandMore, R.string.action_hide_toolbar, onHide)
        }
    }
}

/** Common Windows shortcuts the local system may keep for itself; the menu sends them to the session. */
private class Shortcut(val label: String, vararg val keys: Int)

private val SHORTCUTS = listOf(
    Shortcut("Alt+Tab", Scancodes.LEFT_ALT, Scancodes.TAB),
    Shortcut("Win", Scancodes.LEFT_WIN),
    Shortcut("Win+E", Scancodes.LEFT_WIN, Scancodes.E),
    Shortcut("Win+R", Scancodes.LEFT_WIN, Scancodes.R),
    Shortcut("Win+D", Scancodes.LEFT_WIN, Scancodes.D),
    Shortcut("Win+L", Scancodes.LEFT_WIN, Scancodes.L),
    Shortcut("Alt+F4", Scancodes.LEFT_ALT, Scancodes.F4),
    Shortcut("Ctrl+Esc", Scancodes.LEFT_CTRL, Scancodes.ESCAPE),
    Shortcut("Ctrl+Shift+Esc", Scancodes.LEFT_CTRL, Scancodes.LEFT_SHIFT, Scancodes.ESCAPE),
    Shortcut("Ctrl+Alt+Del", Scancodes.LEFT_CTRL, Scancodes.LEFT_ALT, Scancodes.DELETE),
    Shortcut("Print Screen", Scancodes.PRINT_SCREEN),
)

@Composable
private fun ShortcutsMenu(onShortcut: (IntArray) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(stringResource(R.string.action_shortcuts)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SHORTCUTS.forEach { shortcut ->
                DropdownMenuItem(text = { Text(shortcut.label) }, onClick = {
                    open = false
                    onShortcut(shortcut.keys)
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolButton(icon: ImageVector, label: Int, onClick: () -> Unit, selected: Boolean = false) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(stringResource(label)) } },
        state = rememberTooltipState(),
    ) {
        if (selected) {
            FilledTonalIconButton(onClick = onClick) { Icon(icon, contentDescription = stringResource(label)) }
        } else {
            IconButton(onClick = onClick) { Icon(icon, contentDescription = stringResource(label)) }
        }
    }
}

@Composable
private fun InfoCard(session: RdpSession, modifier: Modifier) {
    var stats by remember { mutableStateOf<SessionStats?>(null) }
    var previous by remember { mutableStateOf<SessionStats?>(null) }
    LaunchedEffect(session) {
        while (true) {
            val next = session.stats()
            previous = stats
            stats = next
            delay(1000)
        }
    }
    val current = stats ?: return
    val before = previous
    val kbIn = if (before == null) 0 else ((current.bytesIn - before.bytesIn) * 8 / 1000).coerceAtLeast(0)
    val kbOut = if (before == null) 0 else ((current.bytesOut - before.bytesOut) * 8 / 1000).coerceAtLeast(0)
    val codec = when {
        current.h264 && current.avc444 -> R.string.codec_avc444
        current.h264 -> R.string.codec_avc420
        current.graphicsPipeline -> R.string.codec_gfx
        else -> R.string.codec_bitmap
    }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f), modifier = modifier.widthIn(max = 280.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.info_title), style = MaterialTheme.typography.titleSmall)
            InfoLine(R.string.info_resolution, "${current.width} x ${current.height}, ${current.colorDepth} bits")
            InfoLine(R.string.info_codec, stringResource(codec))
            InfoLine(R.string.info_frames, current.frames.toString())
            InfoLine(R.string.info_traffic, stringResource(R.string.info_traffic_value, kbIn, kbOut))
        }
    }
}

@Composable
private fun InfoLine(label: Int, value: String) {
    Row {
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

/** One key of the extra keys row: a label and the scancode it sends, or a modifier to latch. */
private data class ExtraKey(val label: String, val scancode: Int, val modifier: Boolean = false)

private val EXTRA_KEYS = listOf(
    ExtraKey("Esc", Scancodes.ESCAPE),
    ExtraKey("Tab", Scancodes.TAB),
    ExtraKey("Ctrl", Scancodes.LEFT_CTRL, modifier = true),
    ExtraKey("Alt", Scancodes.LEFT_ALT, modifier = true),
    ExtraKey("AltGr", Scancodes.RIGHT_ALT, modifier = true),
    ExtraKey("Shift", Scancodes.LEFT_SHIFT, modifier = true),
    ExtraKey("⊞", Scancodes.LEFT_WIN, modifier = true),
    ExtraKey("←", Scancodes.LEFT),
    ExtraKey("↑", Scancodes.UP),
    ExtraKey("↓", Scancodes.DOWN),
    ExtraKey("→", Scancodes.RIGHT),
    ExtraKey("Home", Scancodes.HOME),
    ExtraKey("End", Scancodes.END),
    ExtraKey("PgUp", Scancodes.PAGE_UP),
    ExtraKey("PgDn", Scancodes.PAGE_DOWN),
    ExtraKey("Del", Scancodes.DELETE),
    ExtraKey("PrtSc", Scancodes.PRINT_SCREEN),
    ExtraKey("Menu", Scancodes.MENU),
)

@Composable
private fun ExtraKeysBar(view: RemoteDesktopView, latched: Set<Int>, modifier: Modifier) {
    var functions by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f), modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EXTRA_KEYS.forEach { key ->
                val on = key.scancode in latched
                KeyCap(key.label, on) {
                    if (key.modifier) view.latch(key.scancode, !on) else view.pressKey(key.scancode)
                }
            }
            Box {
                KeyCap("F1-F12", functions) { functions = true }
                DropdownMenu(expanded = functions, onDismissRequest = { functions = false }) {
                    (1..12).forEach { n ->
                        DropdownMenuItem(text = { Text("F$n") }, onClick = {
                            functions = false
                            view.pressKey(Scancodes.function(n))
                        })
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.height(40.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
            .background(if (on) colors.primary else colors.surfaceContainerHighest)
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) colors.onPrimary else colors.onSurface)
    }
}

/** Short explanations for the ways a session can end. */
private val ERROR_TEXTS: Map<Int, Int> = mapOf(
    RdpErrors.DNS_ERROR to R.string.error_not_found,
    RdpErrors.DNS_NAME_NOT_FOUND to R.string.error_not_found,
    RdpErrors.CONNECT_FAILED to R.string.error_unreachable,
    RdpErrors.TRANSPORT_FAILED to R.string.error_network,
    RdpErrors.TLS_CONNECT_FAILED to R.string.error_security,
    RdpErrors.SECURITY_NEGOTIATION_FAILED to R.string.error_security,
    RdpErrors.HYBRID_REQUIRED to R.string.error_nla_required,
    RdpErrors.AUTHENTICATION_FAILED to R.string.error_credentials,
    RdpErrors.LOGON_FAILURE to R.string.error_credentials,
    RdpErrors.WRONG_PASSWORD to R.string.error_credentials,
    RdpErrors.NO_CREDENTIALS to R.string.error_credentials,
    RdpErrors.ACCESS_DENIED to R.string.error_denied,
    RdpErrors.INSUFFICIENT_PRIVILEGES to R.string.error_denied,
    RdpErrors.ACCOUNT_RESTRICTION to R.string.error_denied,
    RdpErrors.ACCOUNT_DISABLED to R.string.error_account,
    RdpErrors.ACCOUNT_LOCKED_OUT to R.string.error_account,
    RdpErrors.ACCOUNT_EXPIRED to R.string.error_account,
    RdpErrors.PASSWORD_EXPIRED to R.string.error_password_expired,
    RdpErrors.PASSWORD_MUST_CHANGE to R.string.error_password_expired,
    RdpErrors.DISCONNECTED_BY_SERVER to R.string.error_server_ended,
    RdpErrors.LOGGED_OFF_BY_SERVER to R.string.error_server_ended,
    RdpErrors.IDLE_TIMEOUT to R.string.error_idle,
    RdpErrors.LOGON_TIMEOUT to R.string.error_idle,
    RdpErrors.REPLACED_BY_OTHER to R.string.error_replaced,
    RdpErrors.ENDED_AFTER_LOGIN to R.string.error_ended_after_login,
)

/** With legacy RDP security, a server that requires NLA resets the connection or refuses the protocol. */
private val LEGACY_ERROR_TEXTS: Map<Int, Int> = mapOf(
    RdpErrors.TRANSPORT_FAILED to R.string.error_nla_legacy,
    RdpErrors.SECURITY_NEGOTIATION_FAILED to R.string.error_nla_legacy,
)

private fun readErrorText(error: Int, security: SecurityMode): Int {
    val legacy = LEGACY_ERROR_TEXTS.takeIf { security == SecurityMode.RDP }
    return legacy?.get(error) ?: ERROR_TEXTS[error] ?: R.string.error_generic
}

@Composable
private fun EndedDialog(error: Int, security: SecurityMode, onReconnect: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.ended_title)) },
        text = { Text(stringResource(readErrorText(error, security))) },
        confirmButton = { TextButton(onClick = onReconnect) { Text(stringResource(R.string.action_reconnect)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun PromptDialog(prompt: SessionPrompt<*>) {
    when (prompt) {
        is SessionPrompt.Credentials -> CredentialsDialog(prompt)
        is SessionPrompt.Certificate -> CertificateDialog(prompt)
    }
}
