package net.maxeo.casadoc.ui.web

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SecretField
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.askNotifications
import net.maxeo.casadoc.ui.guides.HowToMenu
import net.maxeo.casadoc.web.Asking
import net.maxeo.casadoc.web.Entry
import net.maxeo.casadoc.web.Passwords
import net.maxeo.casadoc.web.Ports
import net.maxeo.casadoc.web.WebAccess
import java.security.SecureRandom

internal val ComputerIcon = Icons.stroke("Computer", "M5 5h14q1 0 1 1v9H4V6q0-1 1-1M2 19h20M9 11.500h6")

/** «Dal computer»: accendere la pagina che si apre dal browser, vedere chi c'è e scegliere come si entra. */
@Composable
internal fun Reserved.WebAccessScreen(model: AppViewModel) {
    val web = model.app.web
    val s by web.state.collectAsState()
    val context = LocalContext.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    val close = { model.webOpen = false }
    BackHandler(onBack = close)
    LaunchedEffect(Unit) { web.load() }
    fun start() {
        model.viewModelScope.launch { if (model.app.lock.ask()) web.start() }
    }
    // senza notifiche funziona lo stesso
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().imePadding()) {
            FilesTop(stringResource(R.string.web_title), close) { HowToMenu(model, "computer", "otherphone", "webphoto", "webvideo") }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 24.dp), Arrangement.spacedBy(10.dp)) {
                s.problem?.let { Banner(Icons.Info, it.toString()) }
                if (s.address == null) {
                    Text(stringResource(R.string.web_about), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                    Button({ if (askNotifications(context)) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else start() }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !s.starting) {
                        Text(stringResource(R.string.dev_turn_on), style = MaterialTheme.typography.titleMedium)
                    }
                } else On(web, s) { scanning = true }
                Banner(Icons.Warning, stringResource(R.string.web_unencrypted))
                if (model.app.lock.on) Banner(Icons.Lock, stringResource(R.string.web_protected))
                Ways(web, s)
                Port(web, s)
            }
        }
    }
    s.proposed?.let { p ->
        ConfirmDialog(stringResource(R.string.cloud_field_port), stringResource(R.string.web_port_used, p), stringResource(R.string.dev_turn_on), danger = false, web::refuse) {
            web.move(p)
            start()
        }
    }
    if (scanning) ScanScreen({ text ->
        scanning = false
        val guest = web.scanned(text)
        model.say(if (guest == null) UiText(R.string.web_bad_code) else UiText(R.string.web_connected, "${guest.name}, ${guest.address}"))
    }) { scanning = false }
}

@Composable
private fun Reserved.On(web: WebAccess, s: WebAccess.State, scan: () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.web_how), style = MaterialTheme.typography.bodyLarge)
            SelectionContainer { Text(s.address.orEmpty(), color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.headlineSmall) }
            if (s.entry == Entry.PASSWORD) s.password?.let {
                Text(stringResource(R.string.files_password), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge) }
            }
            if (web.canScan) Button(scan, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.web_scan), style = MaterialTheme.typography.titleMedium) }
            OutlinedButton(web::stop, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.web_stop), style = MaterialTheme.typography.titleMedium) }
        }
    }
    if (s.shut) {
        Banner(Icons.Warning, web.shutText.map { stringResource(it) }.joinToString(" "))
        OutlinedButton(web::reopen, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.web_reopen)) }
    }
    s.watching?.let { g ->
        Panel(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.screen_open_on, g.name), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.screen_open_note), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(web.screens::end) { Text(stringResource(R.string.common_close)) }
            }
        }
    }
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (s.guests.isEmpty()) Text(stringResource(R.string.web_nobody), Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (g in s.guests) Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.web_connected, g.name), style = MaterialTheme.typography.bodyLarge)
                    Text(g.address, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton({ web.disconnect(g) }) { Text(stringResource(R.string.web_disconnect)) }
            }
        }
    }
}

@Composable
private fun Reserved.Ways(web: WebAccess, s: WebAccess.State) {
    var writing by remember { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.web_entry), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp).selectableGroup()) {
            if (web.canScan) Way(R.string.web_entry_code, R.string.web_entry_code_note, s.entry == Entry.CODE) { web.choose(Entry.CODE) }
            Way(R.string.files_password, if (web.canScan) R.string.web_entry_password_note else R.string.web_no_camera, s.entry == Entry.PASSWORD) { web.choose(Entry.PASSWORD) }
            if (s.entry == Entry.PASSWORD) Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                SelectionContainer(Modifier.weight(1f)) { Text(s.password.orEmpty(), fontFamily = FontFamily.Monospace) }
                TextButton({ writing = true }) { Text(stringResource(R.string.web_password_change)) }
            }
            Way(R.string.web_entry_open, R.string.web_entry_open_note, s.entry == Entry.OPEN) { web.choose(Entry.OPEN) }
            if (s.guests.isNotEmpty()) Text(stringResource(R.string.web_change_clears), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (writing) PasswordDialog(web) { writing = false }
}

@Composable
private fun Reserved.Way(title: Int, note: Int, on: Boolean, choose: () -> Unit) = Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = choose).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    RadioButton(on, null)
    Column(Modifier.weight(1f)) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(note), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Reserved.PasswordDialog(web: WebAccess, close: () -> Unit) {
    // non si salva: ruotando il telefono si riscrive
    var text by remember { mutableStateOf("") }
    var weak by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sent) {
        web.change(sent ?: return@LaunchedEffect)
        close()
    }
    AlertDialog(close,
        title = { Text(stringResource(R.string.files_password), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SecretField(text, stringResource(R.string.files_password), if (weak) stringResource(R.string.web_password_weak) else null) {
                    text = it.take(Passwords.MAX)
                    weak = false
                }
                TextButton({ sent = Passwords.create(SecureRandom()) }) { Text(stringResource(R.string.web_password_create)) }
                Text(stringResource(R.string.web_change_clears), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            TextButton({ if (!weak && Passwords.weak(text)) weak = true else sent = text }, enabled = text.isNotBlank() && sent == null) {
                Text(stringResource(if (weak) R.string.web_password_anyway else R.string.common_save))
            }
        },
        dismissButton = { if (weak) TextButton({ text = ""; weak = false }) { Text(stringResource(R.string.web_password_change)) } else TextButton(close) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
private fun Reserved.Port(web: WebAccess, s: WebAccess.State) {
    var writing by rememberSaveable { mutableStateOf(false) }
    SectionTitle(stringResource(R.string.cloud_field_port), Modifier.padding(start = 4.dp, top = 12.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (s.keepPort) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text("${s.port}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton({ writing = true }) { Text(stringResource(R.string.web_password_change)) }
            }
            Toggle(stringResource(R.string.web_keep_port), stringResource(R.string.web_keep_port_note), s.keepPort, onChange = web::keep)
        }
    }
    if (writing) PortDialog(s, { writing = false }) {
        writing = false
        web.move(it)
    }
}

@Composable
private fun Reserved.PortDialog(s: WebAccess.State, close: () -> Unit, done: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf("${s.port}") }
    val port = text.toIntOrNull()
    val problem = when {
        port == null || port !in 1024..65535 -> R.string.web_port_range
        !Ports.valid(port) -> R.string.web_port_refused
        else -> null
    }
    AlertDialog(close,
        title = { Text(stringResource(R.string.cloud_field_port), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(text, { t -> text = t.filter { it in '0'..'9' }.take(5) }, Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.small, label = { Text(stringResource(R.string.cloud_field_port)) },
                    isError = problem != null, supportingText = problem?.let { { Text(stringResource(it)) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (s.address != null) Text(stringResource(R.string.web_change_clears), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton({ port?.let(done) }, enabled = problem == null && port != s.port) { Text(stringResource(R.string.common_save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.common_cancel)) } })
}

/** Un dispositivo chiede di entrare senza password: si vede sopra qualunque schermata. */
@Composable
internal fun Reserved.AskingDialog(model: AppViewModel) {
    // nasce aprendo la sua schermata: leggerlo fa ripassare di qui
    model.webOpen
    val web = model.app.webOrNull ?: return
    val s by web.state.collectAsState()
    val asking: Asking = s.asking.firstOrNull() ?: return
    // toccare fuori non è una risposta
    AlertDialog({},
        title = { Text(stringResource(R.string.web_asks, asking.name), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(stringResource(R.string.web_asks_number, asking.number) + "\n\n" + asking.address, style = MaterialTheme.typography.bodyLarge) },
        // da lì si vedono anche i documenti protetti
        confirmButton = { TextButton({ model.viewModelScope.launch { if (model.app.lock.ask()) web.answer(asking, true) } }) { Text(stringResource(R.string.intro_allow)) } },
        dismissButton = { TextButton({ web.answer(asking, false) }) { Text(stringResource(R.string.web_deny)) } })
}

/** Aprire l'app su un altro schermo chiude la Cassaforte che qui si sta usando: lo decide chi ha in mano il telefono. */
@Composable
internal fun Reserved.ScreenWishDialog(model: AppViewModel) {
    // leggerla fa ripassare di qui quando si apre: prima non c'è niente da chiedere
    if (model.app.vault.open == null) return
    val screens = model.app.webOrNull?.screens ?: return
    val guest = screens.wish ?: return
    // toccare fuori non è una risposta
    AlertDialog({},
        title = { Text(stringResource(R.string.screen_wish_title, guest.name), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(stringResource(R.string.screen_wish_text), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton({ screens.reply(true) }) { Text(stringResource(R.string.screen_wish_allow)) } },
        dismissButton = { TextButton({ screens.reply(false) }) { Text(stringResource(R.string.web_deny)) } })
}
