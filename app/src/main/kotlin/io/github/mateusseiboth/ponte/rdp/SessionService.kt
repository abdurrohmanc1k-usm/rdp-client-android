package io.github.mateusseiboth.ponte.rdp

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.mateusseiboth.ponte.R
import io.github.mateusseiboth.ponte.ponte
import io.github.mateusseiboth.ponte.ui.MainActivity

/**
 * Keeps sessions alive while their windows are in the background, with a notification that
 * says how many are open and ends them all.
 */
class SessionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT_ALL) ponte.sessions.closeAll()
        val count = ponte.sessions.activeCount
        if (count == 0) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(count), serviceTypes())
        return START_NOT_STICKY
    }

    private fun serviceTypes(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return 0
        val usesMic = ponte.sessions.sessions.value.any { it.isActive && it.connection.redirection.microphone } &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        return if (usesMic) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else base
    }

    private fun notification(count: Int): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 1, Intent(this, SessionService::class.java).setAction(ACTION_DISCONNECT_ALL), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(resources.getQuantityString(R.plurals.notification_sessions, count, count))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.action_disconnect_all), disconnect)
            .build()
    }

    companion object {
        private const val CHANNEL = "sessions"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_DISCONNECT_ALL = "io.github.mateusseiboth.ponte.DISCONNECT_ALL"

        /** Starts, refreshes or stops the service to match the open sessions. */
        fun update(context: Context) {
            val intent = Intent(context, SessionService::class.java)
            if (context.ponte.sessions.activeCount == 0) {
                context.stopService(intent)
                return
            }
            // Refreshing from the background can be refused; the next change tries again.
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}
