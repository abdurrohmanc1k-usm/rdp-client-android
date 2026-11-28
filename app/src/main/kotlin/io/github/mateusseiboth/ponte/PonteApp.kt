package io.github.mateusseiboth.ponte

import android.app.Application
import android.system.Os
import io.github.mateusseiboth.ponte.data.AppSettings
import io.github.mateusseiboth.ponte.data.ConnectionStore
import io.github.mateusseiboth.ponte.data.TrustedCertificates
import io.github.mateusseiboth.ponte.rdp.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** Holds what outlives windows: saved connections, settings and the running sessions. */
class PonteApp : Application() {
    val scope = CoroutineScope(SupervisorJob())
    lateinit var connections: ConnectionStore
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var sessions: SessionManager
        private set
    lateinit var certificates: TrustedCertificates
        private set

    override fun onCreate() {
        super.onCreate()
        // WinPR looks up HOME and TMPDIR for its own files; Android sets neither.
        runCatching {
            Os.setenv("HOME", filesDir.absolutePath, true)
            Os.setenv("TMPDIR", cacheDir.absolutePath, true)
        }
        connections = ConnectionStore(this, scope)
        settings = AppSettings(this)
        certificates = TrustedCertificates(this)
        sessions = SessionManager(this)
    }
}

val android.content.Context.ponte: PonteApp get() = applicationContext as PonteApp
