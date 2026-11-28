package io.github.mateusseiboth.ponte.ui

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
import io.github.mateusseiboth.ponte.ui.session.SessionActivity
import kotlinx.coroutines.launch

/** The connection list and its screens (editor, settings, about). Sessions open their own windows. */
class MainActivity : ComponentActivity() {
    private val vm: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            vm.openSession.collect {
                askNotifications()
                SessionActivity.show(this@MainActivity, it)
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
