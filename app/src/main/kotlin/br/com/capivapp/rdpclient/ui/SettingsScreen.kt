package br.com.capivapp.rdpclient.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.os.Build
import br.com.capivapp.rdpclient.BuildConfig
import br.com.capivapp.rdpclient.R
import br.com.capivapp.rdpclient.data.Preferences
import br.com.capivapp.rdpclient.ponte
import br.com.capivapp.rdpclient.rdp.RdpNative
import java.text.DateFormat
import java.util.Date

private val CARD = RoundedCornerShape(16.dp)

/** The app wide switches, each a label and how it reads and changes [Preferences]. */
private data class PreferenceSwitch(val label: Int, val hint: Int, val read: (Preferences) -> Boolean, val write: (Preferences, Boolean) -> Preferences)

private val SWITCHES = listOfNotNull(
    PreferenceSwitch(R.string.pref_wallpaper_colors, R.string.pref_wallpaper_colors_hint, { it.wallpaperColors }, { p, v -> p.copy(wallpaperColors = v) })
        .takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
    PreferenceSwitch(R.string.pref_keep_screen_on, R.string.pref_keep_screen_on_hint, { it.keepScreenOn }, { p, v -> p.copy(keepScreenOn = v) }),
    PreferenceSwitch(R.string.pref_full_screen, R.string.pref_full_screen_hint, { it.fullScreen }, { p, v -> p.copy(fullScreen = v) }),
    PreferenceSwitch(R.string.pref_haptics, R.string.pref_haptics_hint, { it.haptics }, { p, v -> p.copy(haptics = v) }),
)

private val ADVANCED_SWITCHES = listOf(
    PreferenceSwitch(R.string.pref_h264, R.string.pref_h264_hint, { it.experimentalH264 }, { p, v -> p.copy(experimentalH264 = v) }),
)

@Composable
private fun SwitchRows(switches: List<PreferenceSwitch>, prefs: Preferences, onChange: ((Preferences) -> Preferences) -> Unit) {
    switches.forEach { item ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(item.label), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(item.hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = item.read(prefs), onCheckedChange = { value -> onChange { item.write(it, value) } })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScaffold(vm: HomeViewModel, title: Int, content: @Composable () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title)) },
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
        }
    }
}

@Composable
private fun Card(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = CARD, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
fun SettingsScreen(vm: HomeViewModel) {
    val app = LocalContext.current.ponte
    val prefs by app.settings.preferences.collectAsState()
    val trusted by app.certificates.trusted.collectAsState()
    LaunchedEffect(Unit) { app.certificates.refresh() }

    PageScaffold(vm, R.string.title_settings) {
        Card(R.string.section_app_prefs) { SwitchRows(SWITCHES, prefs, app.settings::update) }
        Card(R.string.section_advanced) { SwitchRows(ADVANCED_SWITCHES, prefs, app.settings::update) }
        Card(R.string.section_certificates) {
            if (trusted.isEmpty()) {
                Text(stringResource(R.string.certificates_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trusted.forEach { cert ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${cert.host}:${cert.port}", style = MaterialTheme.typography.bodyLarge)
                        Text(cert.fingerprint, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (cert.expires > 0) {
                            Text(stringResource(R.string.certificate_expires, DateFormat.getDateInstance().format(Date(cert.expires))),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = { app.certificates.forget(cert) }) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_forget)) }
                }
            }
        }
    }
}

@Composable
fun AboutScreen(vm: HomeViewModel) {
    val engine = runCatching { RdpNative.version() }.getOrDefault("")
    PageScaffold(vm, R.string.title_about) {
        Card(R.string.app_name) {
            Image(
                painterResource(R.drawable.mascot),
                contentDescription = null,
                modifier = Modifier.size(160.dp).align(Alignment.CenterHorizontally),
            )
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME, engine), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.about_text), style = MaterialTheme.typography.bodyMedium)
        }
        Card(R.string.section_privacy) {
            Text(stringResource(R.string.privacy_text), style = MaterialTheme.typography.bodyMedium)
            val uriHandler = LocalUriHandler.current
            TextButton(onClick = { uriHandler.openUri(PRIVACY_POLICY_URL) }) {
                Text(stringResource(R.string.privacy_open_policy))
            }
        }
        Card(R.string.section_credits) {
            Text(stringResource(R.string.credits_text), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.brand_credits), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** The privacy policy CapivApp publishes for its apps (the Play Store listing links the same page). */
private const val PRIVACY_POLICY_URL = "https://capivapp.com.br/privacidade"
