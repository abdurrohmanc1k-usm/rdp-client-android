package br.com.capivapp.rdpclient.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import br.com.capivapp.rdpclient.ui.session.SessionActivity
import kotlinx.coroutines.launch

/** The connection list and its screens (editor, settings, about). Sessions open their own windows. */
class MainActivity : ComponentActivity() {
    private val vm: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            vm.openSession.collect { id ->
                askNotifications()
                withLocalNetwork { SessionActivity.show(this@MainActivity, id) }
            }
        }
        handleIntent(intent)
        setContent { PonteTheme { MainContent(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var afterLocalNetwork: (() -> Unit)? = null
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterLocalNetwork?.invoke()
        afterLocalNetwork = null
    }

    /**
     * Android 17 asks before an app reaches devices on the local network, where most remote
     * computers are. The session opens either way; without the permission only internet
     * addresses and gateways work.
     */
    private fun withLocalNetwork(open: () -> Unit) {
        if (Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK || checkSelfPermission(ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
            open()
            return
        }
        afterLocalNetwork = open
        localNetworkPermission.launch(ACCESS_LOCAL_NETWORK)
    }

    /** The notification of open sessions needs permission on Android 13 and later; asked once. */
    private fun askNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        if (prefs.getBoolean(ASKED_NOTIFICATIONS, false)) return
        prefs.edit().putBoolean(ASKED_NOTIFICATIONS, true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Opening an .rdp file elsewhere lands here. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        intent.data?.let(vm::importRdp)
    }

    private companion object {
        const val ASKED_NOTIFICATIONS = "asked_notifications"
        const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        const val LOCAL_NETWORK_SDK = 37
    }
}

/** Each screen draws itself; the table picks it by type. */
private val SCREENS: Map<Class<out Screen>, @Composable (HomeViewModel, Screen) -> Unit> = mapOf(
    Screen.Home::class.java to { vm, _ -> HomeScreen(vm) },
    Screen.Edit::class.java to { vm, screen -> EditorScreen(vm, screen as Screen.Edit) },
    Screen.Settings::class.java to { vm, _ -> SettingsScreen(vm) },
    Screen.About::class.java to { vm, _ -> AboutScreen(vm) },
)

@Composable
private fun MainContent(vm: HomeViewModel) {
    val stack by vm.stack.collectAsState()
    BackHandler(enabled = stack.size > 1) { vm.back() }
    AnimatedContent(targetState = stack.last(), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { screen ->
        SCREENS.getValue(screen.javaClass)(vm, screen)
    }
}
