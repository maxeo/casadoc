package net.maxeo.casadoc.ui.lock

import androidx.compose.ui.platform.LocalContext
import net.maxeo.casadoc.audio.sound
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.ActivityNotFoundException
import android.os.Build
import android.os.CancellationSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.lock.AppLock
import net.maxeo.casadoc.lock.DeviceAuth
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.vault.VaultHost
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.l10n.tr
import kotlinx.coroutines.launch

/** Con qualcosa di protetto, niente istantanee dello schermo né anteprima fra le app recenti; vale anche per le finestre aperte sopra. */
@Composable
fun Secret(lock: AppLock, vault: VaultFlow? = null) {
    val activity = LocalActivity.current
    val on = lock.on || vault?.secret == true
    // la Cassaforte non lascia l'anteprima fra le app recenti in nessun livello: finirebbe sul disco
    val recents = vault?.shown != true
    SideEffect {
        if (on) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity?.setRecentsScreenshotEnabled(recents)
    }
    LaunchedEffect(activity, on) {
        if (!on) vault?.safe = false
        // il divieto vale per la finestra, e subito: quello che c'era sullo schermo deve essere già andato via, o non essere ancora arrivato
        repeat(FRAMES) { withFrameNanos { } }
        if (on) vault?.safe = true else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && !recents && !on) CoveredWhenAway()
}

private const val FRAMES = 4

/** Prima di Android 13 l'anteprima fra le app recenti si evita solo col divieto intero: c'è mentre l'app non è quella che si usa, e davanti gli screenshot si fanno. */
@Composable
private fun CoveredWhenAway() {
    val window = LocalActivity.current?.window ?: return
    val owner = LocalLifecycleOwner.current
    DisposableEffect(window, owner) {
        // toglie solo il divieto messo qui: chi osserva riceve subito ON_RESUME, e quello di un file appena chiuso deve durare finché è sullo schermo
        var covered = false
        fun cover(away: Boolean) {
            if (away) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else if (covered) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            covered = away
        }
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) cover(true) else if (e == Lifecycle.Event.ON_RESUME) cover(false)
        }
        // coi gesti le recenti arrivano prima della pausa; un menu o una finestra nostra prendono il fuoco, ma l'app è ancora davanti
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { has ->
            if (has) cover(false) else if (WindowInspector.getGlobalWindowViews().size == 1) cover(true)
        }
        val tree = window.decorView.viewTreeObserver
        owner.lifecycle.addObserver(watch)
        tree.addOnWindowFocusChangeListener(focus)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(focus)
        }
    }
}

/**
 * Tutta l'app passa di qui: se quello che si vedrebbe è bloccato non lo si compone nemmeno, finestre comprese, e al suo posto c'è la
 * richiesta. Lo stato delle schermate resta da parte e si ritrova, come quando Android ricrea la finestra.
 */
@Composable
fun LockGate(model: AppViewModel, reserved: Reserved?, content: @Composable () -> Unit) {
    val lock = model.lock
    Secret(model.app.lock, model.vault)
    val shown = if (lock.engaged) model.shown() else emptyList()
    val revision by model.app.revision.collectAsState()
    // se un documento è protetto lo sa la libreria: finché non risponde non si vede niente
    var verdict by remember(shown) { mutableStateOf(if (shown.isEmpty()) false else null) }
    LaunchedEffect(shown, revision, lock.scope) { if (shown.isNotEmpty()) verdict = withContext(Dispatchers.IO) { shown.any(lock::isLocked) } }
    val shut = when {
        !lock.engaged -> false
        lock.scope == LockScope.APP || lock.asked != null || model.showsMore -> true
        // la Cassaforte sta in Documenti
        lock.scope == LockScope.DOCUMENTS -> shown.isNotEmpty() || model.vault.shown
        else -> verdict
    }
    // prima che le schermate se ne vadano: chi suona non deve fermarsi
    if (reserved != null) model.app.lock.covering = shut == true
    val holder = rememberSaveableStateHolder()
    if (shut == true) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // chi stava andando nella Cassaforte vede la sua porta: la sua richiesta è più forte, e apre anche qui
        if (reserved != null && model.vault.atDoor && lock.asked == null) reserved.VaultHost(model)
        else LockView(model, if (lock.scope != LockScope.APP && model.canLeave) model::leave else null)
    }
    else holder.SaveableStateProvider("app") {
        Box(Modifier.fillMaxSize()) {
            content()
            if (shut == null) Surface(Modifier.fillMaxSize().pointerInput(Unit) { }.clearAndSetSemantics { }, color = MaterialTheme.colorScheme.background) { }
        }
    }
}

/** Lo stesso per le altre finestre dell'app, che di Documenti non mostrano niente. */
@Composable
fun WindowGate(app: CasadocApp, content: @Composable () -> Unit) {
    Secret(app.lock)
    val holder = rememberSaveableStateHolder()
    if (app.lock.engaged && app.lock.scope == LockScope.APP) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { LockView(app, null) }
    else holder.SaveableStateProvider("app", content)
}

fun unlockAction(model: AppViewModel) = MenuAction(Icons.Lock, tr(R.string.lock_open)) { model.app.scope.launch { model.lock.ask() } }

@Composable
fun LockView(model: AppViewModel, onLeave: (() -> Unit)?) = if (model.viewer == null) LockView(model.app, onLeave) else Distant(onLeave)

/** Da un browser quello che è protetto non si sblocca: si dice dove farlo. */
@Composable
private fun Distant(onLeave: (() -> Unit)?) {
    if (onLeave != null) BackHandler(onBack = onLeave)
    LockNotice(stringResource(R.string.lock_title), stringResource(R.string.screen_locked)) {
        if (onLeave != null) Button(onLeave, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.lock_leave), style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun LockNotice(title: String, text: String, actions: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(28.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Lock, null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(18.dp))
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(text, Modifier.widthIn(max = 420.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        Column(Modifier.widthIn(max = 340.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally, actions)
    }

/** La richiesta: parte da sola, una volta, e poi col pulsante. Una registrazione o un ascolto già in corso si fermano anche da qui. */
@Composable
private fun LockView(app: CasadocApp, onLeave: (() -> Unit)?) {
    val lock = app.lock
    val activity = LocalActivity.current ?: return
    var possible by remember { mutableStateOf(DeviceAuth.available(activity)) }
    var asked by remember { mutableStateOf(false) }
    val request = remember { arrayOfNulls<CancellationSignal>(1) }
    fun ask() {
        asked = true
        request[0] = DeviceAuth.ask(activity, DeviceAuth.title()) { ok ->
            if (ok) lock.unlock() else possible = DeviceAuth.available(activity)
        }
    }
    DisposableEffect(Unit) { onDispose { request[0]?.cancel() } }
    LifecycleResumeEffect(Unit) {
        possible = DeviceAuth.available(activity)
        if (possible && !asked) ask()
        onPauseOrDispose { }
    }
    // tornando da un'altra app si richiede da sola; in Android 10 la richiesta del PIN copre la finestra, e sembrerebbe un ritorno
    LifecycleStartEffect(Unit) { onStopOrDispose { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) asked = false } }
    if (onLeave != null) BackHandler(onBack = onLeave)

    LockNotice(stringResource(if (possible) R.string.lock_title else R.string.lock_gone_title), stringResource(if (possible) R.string.lock_text else R.string.lock_gone_text)) {
        if (possible) Button(::ask, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.lock_open), style = MaterialTheme.typography.titleMedium) }
        else Button({
            try {
                activity.startActivity(DeviceAuth.setup())
            } catch (e: ActivityNotFoundException) {
                // un telefono senza quella pagina: ci si arriva a mano
            }
        }, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.common_open_settings), style = MaterialTheme.typography.titleMedium) }
        if (onLeave != null) TextButton(onLeave) { Text(stringResource(R.string.lock_leave)) }
        Running(app)
    }
}

@Composable
private fun Running(app: CasadocApp) {
    val recording by app.recordings.state.collectAsState()
    val sound = LocalContext.current.sound()
    val document by sound.player.state.collectAsState()
    val speech by sound.speech.state.collectAsState()
    val file by sound.fileAudio.state.collectAsState()
    val reserved = LocalReserved.current
    if (recording != null && reserved != null) Panel(Modifier.fillMaxWidth()) { SheetRow(Icons.Stop, stringResource(R.string.lock_stop_recording), stringResource(R.string.lock_stop_recording_detail)) { app.recordings.stop(reserved) } }
    if (document.playing || speech.playing || file.playing) Panel(Modifier.fillMaxWidth()) {
        SheetRow(Icons.Pause, stringResource(R.string.lock_pause)) {
            sound.pause()
        }
    }
}
