package br.com.capivapp.rdpclient.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import br.com.capivapp.rdpclient.R
import br.com.capivapp.rdpclient.data.AudioMode
import br.com.capivapp.rdpclient.data.Connection
import br.com.capivapp.rdpclient.data.NetworkProfile
import br.com.capivapp.rdpclient.data.ResolutionMode
import br.com.capivapp.rdpclient.data.ScalingMode
import br.com.capivapp.rdpclient.data.SecurityMode
import br.com.capivapp.rdpclient.data.SharedFolder
import br.com.capivapp.rdpclient.data.TouchMode

private val CARD_SHAPE = RoundedCornerShape(16.dp)

/** Label resources of each choice, in the order the menus list them. */
private val RESOLUTIONS = listOf(ResolutionMode.MATCH_WINDOW to R.string.resolution_match, ResolutionMode.FIXED to R.string.resolution_fixed)
private val SCALINGS = listOf(ScalingMode.FIT to R.string.scaling_fit, ScalingMode.ACTUAL_SIZE to R.string.scaling_actual)
private val SCALES = listOf(0 to R.string.scale_auto, 100 to R.string.scale_100, 125 to R.string.scale_125, 150 to R.string.scale_150,
    175 to R.string.scale_175, 200 to R.string.scale_200, 250 to R.string.scale_250, 300 to R.string.scale_300)
private val DEPTHS = listOf(32 to R.string.depth_32, 24 to R.string.depth_24, 16 to R.string.depth_16)
private val NETWORKS = listOf(NetworkProfile.AUTO to R.string.network_auto, NetworkProfile.LAN to R.string.network_lan,
    NetworkProfile.BROADBAND to R.string.network_broadband, NetworkProfile.MOBILE to R.string.network_mobile)
private val AUDIO = listOf(AudioMode.LOCAL to R.string.audio_local, AudioMode.REMOTE to R.string.audio_remote, AudioMode.OFF to R.string.audio_off)
private val SECURITY = listOf(SecurityMode.AUTO to R.string.security_auto, SecurityMode.NLA to R.string.security_nla,
    SecurityMode.TLS to R.string.security_tls, SecurityMode.RDP to R.string.security_rdp)
private val TOUCH = listOf(TouchMode.TOUCHPAD to R.string.touch_touchpad, TouchMode.DIRECT to R.string.touch_direct)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: HomeViewModel, screen: Screen.Edit) {
    val initial = remember(screen) { screen.draft ?: screen.id?.let { id -> vm.connections.value.firstOrNull { it.id == id } } ?: Connection() }
    var c by remember(screen) { mutableStateOf(initial) }
    var password by rememberSaveable(screen) { mutableStateOf<String?>(null) }
    var gatewayPassword by rememberSaveable(screen) { mutableStateOf<String?>(null) }
    val valid = c.host.isNotBlank() && c.port in 1..65535 && (!c.gateway.enabled || c.gateway.host.isNotBlank())
    val title = if (screen.id == null) R.string.title_new_connection else R.string.title_edit_connection

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title)) },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
                actions = {
                    TextButton(onClick = { vm.save(c, password, gatewayPassword) }, enabled = valid) {
                        Icon(Icons.Filled.Check, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_save))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GeneralSection(c, { c = it }, password ?: storedMask(c.passwordSecret)) { password = it }
                GatewaySection(c, { c = it }, gatewayPassword ?: storedMask(c.gateway.passwordSecret)) { gatewayPassword = it }
                DisplaySection(c) { c = it }
                RedirectionSection(c) { c = it }
                InputSection(c) { c = it }
                PerformanceSection(c) { c = it }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** A saved password shows as dots; typing replaces it. */
private const val MASK = "••••••••"

private fun storedMask(secret: String?) = if (secret.isNullOrEmpty()) "" else MASK

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    Surface(shape = CARD_SHAPE, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Field(label: Int, value: String, onValue: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text, supporting: Int? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        supportingText = supporting?.let { { Text(stringResource(it)) } },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PasswordField(label: Int, value: String, onValue: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val masked = value == MASK
    OutlinedTextField(
        value = value,
        onValueChange = { typed -> onValue(if (!masked) typed else if (typed.startsWith(MASK)) typed.removePrefix(MASK) else "") },
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (visible && !masked) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }, enabled = !masked) {
                Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = stringResource(R.string.action_show_password))
            }
        },
        supportingText = { Text(stringResource(R.string.password_hint)) },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SwitchRow(label: Int, checked: Boolean, supporting: Int? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onChange(!checked) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            supporting?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun <T> ChoiceRow(label: Int, options: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.first().second
    Box {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(current), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(stringResource(text)) },
                    trailingIcon = { if (value == selected) Icon(Icons.Filled.Check, contentDescription = null) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
private fun GeneralSection(c: Connection, onChange: (Connection) -> Unit, password: String, onPassword: (String) -> Unit) {
    Section(R.string.section_general) {
        Field(R.string.field_name, c.name, { onChange(c.copy(name = it)) })
        Field(R.string.field_host, c.host, { onChange(c.copy(host = it.trim())) }, KeyboardType.Uri)
        Field(R.string.field_port, c.port.toString(), { onChange(c.copy(port = it.filter(Char::isDigit).take(5).toIntOrNull() ?: 0)) }, KeyboardType.Number)
        Field(R.string.field_user, c.username, { onChange(c.copy(username = it)) })
        Field(R.string.field_domain, c.domain, { onChange(c.copy(domain = it)) })
        PasswordField(R.string.field_password, password, onPassword)
        ChoiceRow(R.string.field_security, SECURITY, c.security) { onChange(c.copy(security = it)) }
    }
}

@Composable
private fun GatewaySection(c: Connection, onChange: (Connection) -> Unit, password: String, onPassword: (String) -> Unit) {
    val g = c.gateway
    Section(R.string.section_gateway) {
        SwitchRow(R.string.gateway_enabled, g.enabled, R.string.gateway_hint) { onChange(c.copy(gateway = g.copy(enabled = it))) }
        if (!g.enabled) return@Section
        Field(R.string.field_gateway_host, g.host, { onChange(c.copy(gateway = g.copy(host = it.trim()))) }, KeyboardType.Uri)
        Field(R.string.field_port, g.port.toString(), { onChange(c.copy(gateway = g.copy(port = it.filter(Char::isDigit).take(5).toIntOrNull() ?: 0))) }, KeyboardType.Number)
        SwitchRow(R.string.gateway_same_credentials, g.sameCredentials) { onChange(c.copy(gateway = g.copy(sameCredentials = it))) }
        if (g.sameCredentials) return@Section
        Field(R.string.field_user, g.username, { onChange(c.copy(gateway = g.copy(username = it))) })
        Field(R.string.field_domain, g.domain, { onChange(c.copy(gateway = g.copy(domain = it))) })
        PasswordField(R.string.field_password, password, onPassword)
    }
}

@Composable
private fun DisplaySection(c: Connection, onChange: (Connection) -> Unit) {
    val d = c.display
    Section(R.string.section_display) {
        ChoiceRow(R.string.field_resolution, RESOLUTIONS, d.resolution) { onChange(c.copy(display = d.copy(resolution = it))) }
        if (d.resolution == ResolutionMode.FIXED) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Field(R.string.field_width, d.width.toString(), { onChange(c.copy(display = d.copy(width = it.digits()))) }, KeyboardType.Number) }
                Box(Modifier.weight(1f)) { Field(R.string.field_height, d.height.toString(), { onChange(c.copy(display = d.copy(height = it.digits()))) }, KeyboardType.Number) }
            }
            ChoiceRow(R.string.field_scaling, SCALINGS, d.scaling) { onChange(c.copy(display = d.copy(scaling = it))) }
        }
        ChoiceRow(R.string.field_scale, SCALES, d.scale) { onChange(c.copy(display = d.copy(scale = it))) }
        ChoiceRow(R.string.field_colors, DEPTHS, d.colorDepth) { onChange(c.copy(display = d.copy(colorDepth = it))) }
    }
}

private fun String.digits() = filter(Char::isDigit).take(5).toIntOrNull() ?: 0

@Composable
private fun RedirectionSection(c: Connection, onChange: (Connection) -> Unit) {
    val r = c.redirection
    val context = LocalContext.current
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onChange(c.copy(redirection = r.copy(microphone = granted)))
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { folderOf(context, it) }?.let { folder -> onChange(c.copy(redirection = r.copy(folders = r.folders + folder))) }
    }
    Section(R.string.section_redirection) {
        SwitchRow(R.string.field_clipboard, r.clipboard) { onChange(c.copy(redirection = r.copy(clipboard = it))) }
        ChoiceRow(R.string.field_audio, AUDIO, r.audio) { onChange(c.copy(redirection = r.copy(audio = it))) }
        SwitchRow(R.string.field_microphone, r.microphone) { on ->
            if (on) micPermission.launch(Manifest.permission.RECORD_AUDIO) else onChange(c.copy(redirection = r.copy(microphone = false)))
        }
        Text(stringResource(R.string.field_folders), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        r.folders.forEach { folder -> FolderRow(folder) { onChange(c.copy(redirection = r.copy(folders = r.folders - folder))) } }
        TextButton(onClick = { folderPicker.launch(null) }) {
            Icon(Icons.Filled.CreateNewFolder, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_add_folder))
        }
    }
}

@Composable
private fun FolderRow(folder: SharedFolder, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(folder.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_remove)) }
    }
}

/** Keeps access to the picked tree across restarts and names it after the folder. */
private fun folderOf(context: Context, tree: Uri): SharedFolder? = runCatching {
    context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val name = context.contentResolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    SharedFolder(name = (name ?: "Android").take(32), uri = tree.toString())
}.getOrNull()

@Composable
private fun InputSection(c: Connection, onChange: (Connection) -> Unit) {
    val i = c.input
    Section(R.string.section_input) {
        ChoiceRow(R.string.field_touch, TOUCH, i.touchMode) { onChange(c.copy(input = i.copy(touchMode = it))) }
        SwitchRow(R.string.field_extra_keys, i.extraKeys) { onChange(c.copy(input = i.copy(extraKeys = it))) }
        SwitchRow(R.string.field_capture_shortcuts, i.captureShortcuts) { onChange(c.copy(input = i.copy(captureShortcuts = it))) }
    }
}

@Composable
private fun PerformanceSection(c: Connection, onChange: (Connection) -> Unit) {
    val p = c.performance
    Section(R.string.section_performance) {
        ChoiceRow(R.string.field_network, NETWORKS, p.network) { onChange(c.copy(performance = p.copy(network = it))) }
        SwitchRow(R.string.field_gfx, p.graphicsPipeline, R.string.gfx_hint) { onChange(c.copy(performance = p.copy(graphicsPipeline = it))) }
        if (p.graphicsPipeline) SwitchRow(R.string.field_h264, p.h264, R.string.h264_hint) { onChange(c.copy(performance = p.copy(h264 = it))) }
        SwitchRow(R.string.field_wallpaper, p.wallpaper) { onChange(c.copy(performance = p.copy(wallpaper = it))) }
        SwitchRow(R.string.field_font_smoothing, p.fontSmoothing) { onChange(c.copy(performance = p.copy(fontSmoothing = it))) }
        SwitchRow(R.string.field_composition, p.desktopComposition) { onChange(c.copy(performance = p.copy(desktopComposition = it))) }
        SwitchRow(R.string.field_animations, p.animations) { onChange(c.copy(performance = p.copy(animations = it))) }
    }
}
