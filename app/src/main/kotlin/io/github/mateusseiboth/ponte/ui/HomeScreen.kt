package io.github.mateusseiboth.ponte.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mateusseiboth.ponte.R
import io.github.mateusseiboth.ponte.data.Connection
import io.github.mateusseiboth.ponte.rdp.RdpSession
import io.github.mateusseiboth.ponte.rdp.SessionState

private val PANEL_SHAPE = RoundedCornerShape(16.dp)
private val ROW_SHAPE = RoundedCornerShape(14.dp)
private val FIELD_SHAPE = RoundedCornerShape(28.dp)
private const val WIDE_DP = 840
private const val RDP_MIME = "application/x-rdp"

/** What a connection's menu offers; each entry runs against the view model. */
private data class RowAction(val icon: ImageVector, val label: Int, val run: (HomeActions, Connection) -> Unit)

/** The home screen's callbacks, gathered so rows and menus stay small. */
class HomeActions(
    val vm: HomeViewModel,
    val export: (Connection) -> Unit,
    val askDelete: (Connection) -> Unit,
)

private val ROW_ACTIONS = listOf(
    RowAction(Icons.Filled.Edit, R.string.action_edit) { a, c -> a.vm.navigate(Screen.Edit(c.id)) },
    RowAction(Icons.Filled.ContentCopy, R.string.action_duplicate) { a, c -> a.vm.duplicate(c) },
    RowAction(Icons.Filled.FileUpload, R.string.action_export) { a, c -> a.export(c) },
    RowAction(Icons.Filled.Delete, R.string.action_delete) { a, c -> a.askDelete(c) },
)

@Composable
fun HomeScreen(vm: HomeViewModel) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var exporting by remember { mutableStateOf<Connection?>(null) }
    var deleting by remember { mutableStateOf<Connection?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importRdp) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(RDP_MIME)) { uri ->
        val target = exporting
        if (uri != null && target != null) vm.exportRdp(target, uri)
        exporting = null
    }
    val actions = remember(vm) {
        HomeActions(
            vm = vm,
            export = { c ->
                exporting = c
                exporter.launch("${c.title}.rdp")
            },
            askDelete = { deleting = it },
        )
    }
    val import = { importer.launch(arrayOf(RDP_MIME, "application/octet-stream", "text/plain", "*/*")) }

    LaunchedEffect(Unit) {
        vm.messages.collect { message -> snackbar.showSnackbar(context.getString(message.text, *message.args.toTypedArray())) }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
        if (maxWidth >= WIDE_DP.dp) {
            WideHome(actions, import, snackbar)
        } else {
            CompactHome(actions, import, snackbar)
        }
    }

    deleting?.let { connection ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_title, connection.title)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(connection)
                    deleting = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun WideHome(actions: HomeActions, import: () -> Unit, snackbar: SnackbarHostState) {
    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.width(240.dp).fillMaxHeight().padding(horizontal = 12.dp, vertical = 16.dp)) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp, bottom = 16.dp))
            ExtendedFloatingActionButton(
                onClick = { actions.vm.navigate(Screen.Edit(null)) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.action_new_connection)) },
                modifier = Modifier.padding(bottom = 16.dp),
            )
            SideItem(Icons.Filled.DesktopWindows, R.string.section_connections, selected = true) {}
            SideItem(Icons.Filled.FileDownload, R.string.action_import) { import() }
            SideItem(Icons.Filled.Settings, R.string.title_settings) { actions.vm.navigate(Screen.Settings) }
            SideItem(Icons.Filled.Info, R.string.title_about) { actions.vm.navigate(Screen.About) }
        }
        Box(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, end = 8.dp, bottom = 8.dp).clip(PANEL_SHAPE).background(MaterialTheme.colorScheme.surface)) {
            HomeList(actions, import, Modifier.fillMaxSize(), PaddingValues(24.dp))
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun SideItem(icon: ImageVector, label: Int, selected: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun CompactHome(actions: HomeActions, import: () -> Unit, snackbar: SnackbarHostState) {
    var menu by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { actions.vm.navigate(Screen.Edit(null)) },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.action_new_connection)) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        MenuEntry(Icons.Filled.FileDownload, R.string.action_import) { menu = false; import() }
                        MenuEntry(Icons.Filled.Settings, R.string.title_settings) { menu = false; actions.vm.navigate(Screen.Settings) }
                        MenuEntry(Icons.Filled.Info, R.string.title_about) { menu = false; actions.vm.navigate(Screen.About) }
                    }
                }
            }
            HomeList(actions, import, Modifier.fillMaxSize(), PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp))
        }
    }
}

@Composable
private fun MenuEntry(icon: ImageVector, label: Int, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, leadingIcon = { Icon(icon, contentDescription = null) }, onClick = onClick)
}

@Composable
private fun HomeList(actions: HomeActions, import: () -> Unit, modifier: Modifier, padding: PaddingValues) {
    val vm = actions.vm
    val lists by vm.lists.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val query by vm.query.collectAsState()
    val all by vm.connections.collectAsState()

    LazyColumn(modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { QuickConnect(vm) }
        if (sessions.isNotEmpty()) {
            item { SectionTitle(R.string.section_sessions) }
            items(sessions, key = { "s${it.id}" }) { session -> SessionRow(vm, session) }
        }
        if (all.isNotEmpty()) item { SearchField(query) { vm.query.value = it } }
        if (lists.recent.isNotEmpty()) {
            item { SectionTitle(R.string.section_recent) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(lists.recent, key = { "r${it.id}" }) { connection -> RecentCard(vm, connection) }
                }
            }
        }
        if (all.isEmpty()) {
            item { EmptyConnections(vm, import) }
        } else {
            item { SectionTitle(if (query.isBlank()) R.string.section_connections else R.string.section_results) }
            if (lists.all.isEmpty()) item { Hint(R.string.empty_results) }
            items(lists.all, key = { it.id }) { connection -> ConnectionRow(actions, connection) }
        }
    }
}

@Composable
private fun SectionTitle(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hint(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
}

@Composable
private fun QuickConnect(vm: HomeViewModel) {
    var address by rememberSaveable { mutableStateOf("") }
    val connect = {
        if (address.isNotBlank()) {
            vm.quickConnect(address)
            address = ""
        }
    }
    Surface(shape = PANEL_SHAPE, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.quick_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PillField(
                    value = address,
                    onValue = { address = it },
                    placeholder = R.string.quick_hint,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    actions = KeyboardActions(onGo = { connect() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = connect, enabled = address.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_connect))
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    PillField(
        value = query,
        onValue = onQuery,
        placeholder = R.string.search_hint,
        leading = Icons.Filled.Search,
        trailing = if (query.isNotEmpty()) Icons.Filled.Close else null,
        onTrailing = { onQuery("") },
        keyboard = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@Composable
fun PillField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: Int,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    trailing: ImageVector? = null,
    onTrailing: () -> Unit = {},
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.height(52.dp).clip(FIELD_SHAPE).background(colors.surfaceContainerHighest).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let {
            Icon(it, contentDescription = null, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(stringResource(placeholder), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValue,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = keyboard,
                keyboardActions = actions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        trailing?.let {
            IconButton(onClick = onTrailing) { Icon(it, contentDescription = stringResource(R.string.action_clear), tint = colors.onSurfaceVariant) }
        }
    }
}

/** What a session row says about its state. */
private val SESSION_STATE_TEXT: Map<Class<out SessionState>, Int> = mapOf(
    SessionState.Idle::class.java to R.string.state_connecting,
    SessionState.Connecting::class.java to R.string.state_connecting,
    SessionState.Connected::class.java to R.string.state_connected,
    SessionState.Reconnecting::class.java to R.string.state_reconnecting,
    SessionState.Ended::class.java to R.string.state_ended,
)

@Composable
private fun SessionRow(vm: HomeViewModel, session: RdpSession) {
    val state by session.state.collectAsState()
    Surface(shape = ROW_SHAPE, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth().clickable { vm.show(session.id) }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ConnectionIcon(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(session.connection.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(SESSION_STATE_TEXT.getValue(state.javaClass)), style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedButton(onClick = { vm.disconnect(session) }) {
                Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_disconnect))
            }
        }
    }
}

@Composable
private fun ConnectionIcon(background: androidx.compose.ui.graphics.Color) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.DesktopWindows, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun RecentCard(vm: HomeViewModel, connection: Connection) {
    Surface(
        shape = ROW_SHAPE,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.widthIn(min = 160.dp, max = 220.dp).clickable { vm.connect(connection) },
    ) {
        Column(Modifier.padding(16.dp)) {
            ConnectionIcon(MaterialTheme.colorScheme.primaryContainer)
            Spacer(Modifier.height(12.dp))
            Text(connection.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(connection.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectionRow(actions: HomeActions, connection: Connection) {
    var menu by remember { mutableStateOf(false) }
    val subtitle = listOf(connection.username.takeIf { it.isNotBlank() }, connection.address.takeIf { connection.name.isNotBlank() })
        .filterNotNull().joinToString(" · ")
    Surface(
        shape = ROW_SHAPE,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = { actions.vm.connect(connection) }, onLongClick = { menu = true }),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ConnectionIcon(MaterialTheme.colorScheme.primaryContainer)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(connection.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (connection.gateway.enabled) {
                Icon(Icons.Filled.VpnLock, contentDescription = stringResource(R.string.label_gateway), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ROW_ACTIONS.forEach { action ->
                        MenuEntry(action.icon, action.label) {
                            menu = false
                            action.run(actions, connection)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyConnections(vm: HomeViewModel, import: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.DesktopWindows, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.empty_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.navigate(Screen.Edit(null)) }) { Text(stringResource(R.string.action_add_computer)) }
            OutlinedButton(onClick = import) { Text(stringResource(R.string.action_import)) }
        }
    }
}

@Composable
fun Divider() = HorizontalDivider(Modifier.padding(vertical = 4.dp))
