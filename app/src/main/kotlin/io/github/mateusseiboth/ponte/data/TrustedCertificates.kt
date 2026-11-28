package io.github.mateusseiboth.ponte.data

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A server certificate the user chose to trust, as FreeRDP stored it. */
data class TrustedCertificate(val file: File, val host: String, val port: Int, val subject: String, val expires: Long, val fingerprint: String)

/**
 * FreeRDP remembers trusted certificates as "<host>_<port>.pem" under ConfigPath/server. This
 * lists them for the settings screen and forgets the ones the user removes.
 */
class TrustedCertificates(context: Context) {
    val configPath: File = File(context.filesDir, "freerdp").apply { mkdirs() }
    private val serverDir = File(configPath, "server")
    private val state = MutableStateFlow<List<TrustedCertificate>>(emptyList())

    val trusted: StateFlow<List<TrustedCertificate>> = state.asStateFlow()

    fun refresh() {
        state.value = serverDir.listFiles { f -> f.name.endsWith(".pem") }.orEmpty().mapNotNull(::read).sortedBy { it.host }
    }

    fun forget(certificate: TrustedCertificate) {
        certificate.file.delete()
        refresh()
    }

    private fun read(file: File): TrustedCertificate? {
        val base = file.name.removeSuffix(".pem")
        val host = base.substringBeforeLast('_')
        val port = base.substringAfterLast('_').toIntOrNull() ?: return null
        val certificate = runCatching {
            file.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate }
        }.getOrNull()
        val digest = certificate?.let { MessageDigest.getInstance("SHA-256").digest(it.encoded) }
        return TrustedCertificate(
            file = file,
            host = host,
            port = port,
            subject = certificate?.subjectX500Principal?.name.orEmpty(),
            expires = certificate?.notAfter?.time ?: 0,
            fingerprint = digest?.joinToString(":") { "%02X".format(it) }.orEmpty(),
        )
    }
}
