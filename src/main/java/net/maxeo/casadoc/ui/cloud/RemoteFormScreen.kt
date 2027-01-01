package net.maxeo.casadoc.ui.cloud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteStores
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Line
import net.maxeo.casadoc.ui.files.Place
import net.maxeo.casadoc.ui.files.rememberFilePicker

/** Un collegamento da aggiungere o modificare: prima il servizio, poi i suoi campi; si salva solo se la prova riesce. */
@Composable
fun Reserved.RemoteFormScreen(files: FilesViewModel, form: RemoteForm) = Column(Modifier.fillMaxSize()) {
    FilesTop(stringResource(if (form.saved != null) R.string.cloud_edit else R.string.cloud_add), files::back)
    LaunchedEffect(form.done) {
        val done = form.done ?: return@LaunchedEffect
        files.jobs.say(UiText(R.string.cloud_saved))
        files.go(if (form.saved == null) checkNotNull(files.remote).top(done.id, done.name) else Place.Home)
    }
    val scroll = rememberScrollState()
    // l'attesa e l'esito stanno in fondo: accettata un'impronta il modulo si allunga, e resterebbero fuori dallo schermo
    LaunchedEffect(form.busy, form.problem) {
        if (!form.busy && form.problem == null) return@LaunchedEffect
        withFrameNanos { }
        scroll.animateScrollTo(scroll.maxValue)
    }
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(12.dp)) {
            val kind = form.kind
            if (kind == null) for (k in RemoteStores.available) Line(iconOf(k), RemoteTexts.name(k), RemoteTexts.about(k).toString()) { form.choose(k) }
            else Fields(form, kind)
        }
    }
    form.asking?.let { FingerprintDialog(it, form) }
}

@Composable
private fun Fields(form: RemoteForm, kind: RemoteKind) {
    Text(RemoteTexts.name(kind), style = MaterialTheme.typography.headlineSmall)
    Text(RemoteTexts.about(kind).toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    for (f in kind.required) Field(form, kind, f)
    // per SFTP ci vuole la password o la chiave: non sono in più
    val needed = if (kind == RemoteKind.SFTP) listOf(RemoteField.PASSWORD, RemoteField.PRIVATE_KEY, RemoteField.PASSPHRASE) else if (kind == RemoteKind.SMB) listOf(RemoteField.USER, RemoteField.PASSWORD) else emptyList()
    if (kind == RemoteKind.SFTP) Text(stringResource(R.string.cloud_password_or_key), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (f in needed) Field(form, kind, f)
    if (!kind.signIn) SectionTitle(stringResource(R.string.cloud_optional), Modifier.padding(top = 6.dp))
    for (f in kind.optional - needed.toSet()) Field(form, kind, f)
    OutlinedTextField(form.name, { form.name = it }, Modifier.fillMaxWidth(), !form.busy, label = { Text(stringResource(R.string.cloud_field_name)) }, singleLine = true, shape = MaterialTheme.shapes.small,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done))
    form.trusted?.let { print ->
        Text(stringResource(R.string.cloud_trusted), style = MaterialTheme.typography.titleSmall)
        Fingerprint(print)
        TextButton(form::forgetTrusted, enabled = !form.busy) { Text(stringResource(R.string.cloud_forget_trusted)) }
    }
    if (form.plain) Banner(Icons.Warning, stringResource(R.string.cloud_plain_warning))
    form.problem?.let { Text(it.toString(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge) }
    if (form.busy) Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(28.dp))
        Text(stringResource(R.string.cloud_connecting), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        TextButton(form::stop) { Text(stringResource(R.string.common_cancel)) }
    }
    else Button(form::connect, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(if (kind.signIn) R.string.cloud_sign_in else if (form.saved != null) R.string.cloud_try_and_save else R.string.cloud_connect), style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun Field(form: RemoteForm, kind: RemoteKind, field: RemoteField) {
    val value = form.values[field].orEmpty()
    var visible by remember { mutableStateOf(false) }
    val key = field == RemoteField.PRIVATE_KEY
    val hidden = field.secret && !key
    val hint = when {
        field in form.wrong -> R.string.cloud_check_field
        form.kept(field) -> R.string.cloud_kept
        field == RemoteField.ADDRESS -> when (kind) {
            RemoteKind.WEBDAV -> R.string.cloud_hint_webdav
            RemoteKind.S3 -> R.string.cloud_hint_s3
            else -> R.string.cloud_hint_host
        }
        field == RemoteField.SHARE -> R.string.cloud_hint_share
        field == RemoteField.USER && kind == RemoteKind.SMB -> R.string.cloud_hint_guest
        field == RemoteField.FOLDER -> R.string.cloud_hint_folder
        else -> null
    }
    OutlinedTextField(value, { form.type(field, it) }, Modifier.fillMaxWidth(), !form.busy, label = { Text(stringResource(RemoteTexts.label(field))) },
        supportingText = hint?.let { { Text(stringResource(it)) } }, isError = field in form.wrong, singleLine = !key, maxLines = if (key) 4 else 1, shape = MaterialTheme.shapes.small,
        visualTransformation = if (hidden && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (hidden && value.isNotEmpty()) ({ IconAction(Icons.Eye, stringResource(if (visible) R.string.cloud_hide else R.string.common_show)) { visible = !visible } }) else null,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = if (key) ImeAction.Default else ImeAction.Next,
            keyboardType = if (field.secret) KeyboardType.Password else if (field == RemoteField.PORT) KeyboardType.Number else KeyboardType.Uri))
    if (key) KeyFile(form)
}

/** Una chiave è lunga: di solito sta in un file. */
@Composable
private fun KeyFile(form: RemoteForm) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pick = rememberFilePicker(PickKind.FILES, multiple = false) { uris ->
        val uri = uris.firstOrNull() ?: return@rememberFilePicker
        scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { s -> String(ByteArray(MAX_KEY).let { b -> b.copyOf(maxOf(0, s.read(b))) }) } }.getOrDefault("") }
            form.type(RemoteField.PRIVATE_KEY, text)
        }
    }
    TextButton(pick, enabled = !form.busy) { Text(stringResource(R.string.cloud_key_from_file)) }
}

private const val MAX_KEY = 32 * 1024

@Composable
private fun Fingerprint(print: String) = SelectionContainer { Text(print, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }

@Composable
private fun FingerprintDialog(print: String, form: RemoteForm) = AlertDialog({ form.answer(false) },
    icon = { Icon(Icons.Lock, null) },
    title = { Text(stringResource(R.string.cloud_trust_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (form.kind == RemoteKind.SFTP) R.string.cloud_trust_key else R.string.cloud_trust_certificate), style = MaterialTheme.typography.bodyLarge)
            Fingerprint(print)
            Text(stringResource(R.string.cloud_trust_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
    confirmButton = { TextButton({ form.answer(true) }) { Text(stringResource(R.string.cloud_trust)) } },
    dismissButton = { TextButton({ form.answer(false) }) { Text(stringResource(R.string.common_cancel)) } })
