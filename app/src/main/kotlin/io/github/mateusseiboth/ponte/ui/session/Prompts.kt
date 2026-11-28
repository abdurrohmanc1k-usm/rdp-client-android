package io.github.mateusseiboth.ponte.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.mateusseiboth.ponte.R
import io.github.mateusseiboth.ponte.rdp.CertAnswer
import io.github.mateusseiboth.ponte.rdp.CredentialsAnswer
import io.github.mateusseiboth.ponte.rdp.SessionPrompt

@Composable
fun CredentialsDialog(prompt: SessionPrompt.Credentials) {
    var user by remember(prompt) { mutableStateOf(prompt.user) }
    var domain by remember(prompt) { mutableStateOf(prompt.domain) }
    var password by remember(prompt) { mutableStateOf("") }
    var save by remember(prompt) { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Filled.Key, contentDescription = null) },
        title = { Text(stringResource(if (prompt.gateway) R.string.credentials_gateway_title else R.string.credentials_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(user, { user = it }, label = { Text(stringResource(R.string.field_user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(domain, { domain = it }, label = { Text(stringResource(R.string.field_domain)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    password, { password = it },
                    label = { Text(stringResource(R.string.field_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { save = !save }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = save, onCheckedChange = { save = it })
                    Text(stringResource(R.string.credentials_save))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { prompt.respond(CredentialsAnswer(user, domain, password, save)) }, enabled = user.isNotBlank()) {
                Text(stringResource(R.string.action_connect))
            }
        },
        dismissButton = { TextButton(onClick = prompt::cancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun CertificateDialog(prompt: SessionPrompt.Certificate) {
    val title = if (prompt.changed) R.string.certificate_changed_title else R.string.certificate_title
    val text = if (prompt.changed) R.string.certificate_changed_text else R.string.certificate_text
    AlertDialog(
        onDismissRequest = {},
        icon = { Icon(Icons.Filled.GppMaybe, contentDescription = null, tint = if (prompt.changed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(text, "${prompt.host}:${prompt.port}"))
                Detail(R.string.certificate_name, prompt.commonName)
                Detail(R.string.certificate_issuer, prompt.issuer)
                Detail(R.string.certificate_fingerprint, prompt.fingerprint, mono = true)
                prompt.oldFingerprint?.let { Detail(R.string.certificate_old_fingerprint, it, mono = true) }
                TextButton(onClick = { prompt.respond(CertAnswer.TRUST_ONCE) }) { Text(stringResource(R.string.action_trust_once)) }
            }
        },
        confirmButton = { TextButton(onClick = { prompt.respond(CertAnswer.TRUST_ALWAYS) }) { Text(stringResource(R.string.action_trust)) } },
        dismissButton = { TextButton(onClick = prompt::cancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Detail(label: Int, value: String, mono: Boolean = false) {
    if (value.isBlank()) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall.let { if (mono) it.copy(fontFamily = FontFamily.Monospace) else it })
    }
}
