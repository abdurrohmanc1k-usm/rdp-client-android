package br.com.capivapp.rdpclient.ui.session

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import br.com.capivapp.rdpclient.ponte
import br.com.capivapp.rdpclient.rdp.RdpSession
import br.com.capivapp.rdpclient.ui.PonteTheme

/**
 * One window per session. On a desktop each session is its own window; on a phone, its own entry
 * in recents. Closing the window ends the session.
 */
class SessionActivity : ComponentActivity() {
    private var session: RdpSession? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(EXTRA_SESSION, -1)
        val found = ponte.sessions.find(id)
        if (found == null) {
            finishAndRemoveTask()
            return
        }
        session = found
        setTaskDescription(taskDescription(found.connection.title))
        val prefs = ponte.settings.preferences.value
        if (prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setFullScreen(prefs.fullScreen)
        setContent {
            PonteTheme {
                SessionScreen(
                    session = found,
                    haptics = prefs.haptics,
                    onFullScreen = ::setFullScreen,
                    onKeyboardCapture = ::setKeyboardCapture,
                    onClose = ::finishAndRemoveTask,
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun taskDescription(label: String): ActivityManager.TaskDescription =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityManager.TaskDescription.Builder().setLabel(label).build()
        } else {
            ActivityManager.TaskDescription(label)
        }

    /** Windows with this attribute get the system shortcuts first (needs the CAPTURE_KEYBOARD permission). */
    fun setKeyboardCapture(on: Boolean) {
        val attributes = window.attributes
        attributes.setKeyboardCaptureEnabled(on)
        window.attributes = attributes
    }

    fun setFullScreen(on: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (on) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) session?.let { ponte.sessions.close(it.id) }
    }

    companion object {
        private const val EXTRA_SESSION = "session"

        /** Brings the session's window forward, opening it the first time. */
        fun show(context: Context, sessionId: Int) {
            val intent = Intent(context, SessionActivity::class.java)
                .setData(Uri.parse("ponte-session:$sessionId"))
                .putExtra(EXTRA_SESSION, sessionId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
