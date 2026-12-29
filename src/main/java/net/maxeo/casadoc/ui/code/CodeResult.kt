package net.maxeo.casadoc.ui.code

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.ContactsContract.Intents.Insert
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.code.CodeContent
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Come si chiama quello che c'è scritto. */
internal val CodeContent.label: Int
    get() = when (this) {
        is CodeContent.Link -> R.string.codes_kind_link
        is CodeContent.Address -> R.string.codes_kind_address
        is CodeContent.Wifi -> R.string.codes_wifi
        is CodeContent.Contact -> R.string.codes_contact
        is CodeContent.Event -> R.string.codes_kind_event
        is CodeContent.Email -> R.string.codes_email
        is CodeContent.Phone -> R.string.codes_phone
        is CodeContent.Sms -> R.string.codes_kind_message
        is CodeContent.Location -> R.string.codes_kind_location
        is CodeContent.Product -> R.string.codes_product
        is CodeContent.Text -> R.string.common_text
    }

/** Il contenuto di un codice e quello che se ne può fare. Niente si apre da solo: solo toccando un pulsante. */
@Composable
internal fun CodeResult(model: AppViewModel, code: FoundCode, again: () -> Unit) {
    val context = LocalContext.current
    val content = remember(code) { CodeContent.of(code.text, code.format) }
    // se sul telefono manca l'app, si dice; l'errore non si registra, porterebbe con sé quello che si è letto
    fun open(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            model.say(UiText(R.string.document_no_app))
        } catch (e: SecurityException) {
            model.say(UiText(R.string.document_no_app))
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(10.dp),
        Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Text("${stringResource(content.label)} · ${code.format.label}", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Panel(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(8.dp)) { Shown(code, content) }
                }
            }
            when (content) {
                is CodeContent.Link -> Main(Icons.Globe, R.string.common_open) {
                    open(Intent(Intent.ACTION_VIEW, Uri.parse(content.url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE))
                }
                is CodeContent.Wifi -> {
                    if (content.password.isNotEmpty()) Main(Icons.Copy, R.string.codes_copy_password) { copy(context, content.password, secret = true) }
                    Other(Icons.Settings, R.string.codes_wifi_settings) { open(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                }
                is CodeContent.Contact -> Main(Icons.Add, R.string.codes_add_contact) { open(contact(content)) }
                is CodeContent.Event -> Main(Icons.Add, R.string.codes_add_event) { open(event(content)) }
                is CodeContent.Email -> Main(Icons.Letter, R.string.codes_write_email) {
                    open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(content.to, "@")))
                        .putExtra(Intent.EXTRA_SUBJECT, content.subject).putExtra(Intent.EXTRA_TEXT, content.body))
                }
                // il numero si prepara soltanto: chiama chi usa l'app
                is CodeContent.Phone -> Main(Icons.Phone, R.string.codes_call) { open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", content.number, null))) }
                is CodeContent.Sms -> Main(Icons.Letter, R.string.codes_write_message) {
                    open(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", content.number, null)).putExtra("sms_body", content.body))
                }
                is CodeContent.Location -> Main(Icons.Globe, R.string.codes_open_map) {
                    val at = "${content.latitude},${content.longitude}"
                    open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at")))
                }
                else -> {}
            }
            // la password di una rete non si condivide né si copia insieme al resto
            if (content !is CodeContent.Wifi) {
                val value = when (content) {
                    is CodeContent.Link -> content.url
                    is CodeContent.Phone -> content.number
                    else -> code.text
                }
                Other(Icons.Copy, R.string.common_copy) { copy(context, value) }
                Other(Icons.Share, R.string.common_share) { open(share(context, value)) }
                if (content is CodeContent.Text || content is CodeContent.Product) Other(Icons.Search, R.string.common_search) {
                    open(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, code.text))
                }
            }
            TextButton(again, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.codes_again)) }
        }
    }
}

@Composable
private fun Shown(code: FoundCode, content: CodeContent) {
    @Composable fun line(label: Int?, value: String) {
        if (value.isBlank()) return
        Column {
            if (label != null) Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(CodeContent.visible(value), style = MaterialTheme.typography.bodyLarge)
        }
    }
    when (content) {
        is CodeContent.Wifi -> {
            line(R.string.codes_network_name, content.name)
            if (content.password.isNotEmpty()) {
                var shown by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.codes_password), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Text(if (shown) CodeContent.visible(content.password) else "••••••••", style = MaterialTheme.typography.bodyLarge)
                    }
                    IconAction(Icons.Eye, stringResource(if (shown) R.string.common_password_hide else R.string.common_password_show)) { shown = !shown }
                }
            }
        }
        is CodeContent.Contact -> {
            line(R.string.common_name, content.name)
            content.phones.forEach { line(R.string.codes_phone, it) }
            content.emails.forEach { line(R.string.codes_email, it) }
            line(R.string.codes_company, content.company)
            line(null, content.title)
            line(R.string.codes_place, content.address)
            line(null, content.note)
        }
        is CodeContent.Event -> {
            line(null, content.summary)
            content.start?.let { line(R.string.codes_start, moment(it, content.allDay)) }
            // un giorno intero finisce a mezzanotte del giorno dopo: si mostra l'ultimo giorno
            content.end?.let { line(R.string.codes_end, moment(if (content.allDay) it - 1 else it, content.allDay)) }
            line(R.string.codes_place, content.location)
            line(null, content.description)
        }
        is CodeContent.Email -> {
            line(R.string.codes_email, content.to)
            line(null, content.subject)
            line(null, content.body)
        }
        is CodeContent.Sms -> {
            line(R.string.codes_phone, content.number)
            line(null, content.body)
        }
        is CodeContent.Phone -> line(null, content.number)
        is CodeContent.Link -> line(null, content.url)
        else -> line(null, code.text)
    }
}

private fun moment(millis: Long, allDay: Boolean): String = runCatching {
    val at = Instant.ofEpochMilli(millis).atZone(if (allDay) ZoneOffset.UTC else ZoneId.systemDefault())
    if (allDay) Formats.shortDate(at.toLocalDate()) else Formats.shortMoment(at.toLocalDateTime())
}.getOrDefault("")

@Composable
private fun Main(icon: ImageVector, label: Int, run: () -> Unit) = Button(run, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Labelled(icon, label) }

@Composable
private fun Other(icon: ImageVector, label: Int, run: () -> Unit) =
    OutlinedButton(run, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Labelled(icon, label) }

@Composable
private fun Labelled(icon: ImageVector, label: Int) {
    Icon(icon, null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(stringResource(label))
}

private fun copy(context: Context, text: String, secret: Boolean = false) {
    val clip = ClipData.newPlainText("CasaDoc", text)
    // Android non la mostra nell'anteprima di quello che si è copiato
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean(if (android.os.Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

private fun share(context: Context, text: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java), ComponentName(context.packageName, ShareOptions.OPENER)))

private fun contact(c: CodeContent.Contact): Intent {
    return Intent(Intent.ACTION_INSERT).setType(ContactsContract.RawContacts.CONTENT_TYPE).apply {
        fun put(key: String, value: String?) {
            if (!value.isNullOrBlank()) putExtra(key, value)
        }
        put(Insert.NAME, c.name)
        put(Insert.PHONE, c.phones.getOrNull(0))
        put(Insert.SECONDARY_PHONE, c.phones.getOrNull(1))
        put(Insert.EMAIL, c.emails.getOrNull(0))
        put(Insert.SECONDARY_EMAIL, c.emails.getOrNull(1))
        put(Insert.COMPANY, c.company)
        put(Insert.JOB_TITLE, c.title)
        put(Insert.POSTAL, c.address)
        put(Insert.NOTES, c.note)
    }
}

private fun event(e: CodeContent.Event): Intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
    putExtra(CalendarContract.Events.TITLE, e.summary)
    putExtra(CalendarContract.Events.EVENT_LOCATION, e.location)
    putExtra(CalendarContract.Events.DESCRIPTION, e.description)
    e.start?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
    e.end?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
    putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, e.allDay)
}
