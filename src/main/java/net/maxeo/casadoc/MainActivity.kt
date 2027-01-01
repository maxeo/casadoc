package net.maxeo.casadoc

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.edit.SharedNote
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.AppRoot
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.developer.DeveloperFrame
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.lock.LockGate
import net.maxeo.casadoc.vault.VaultShares

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()
    private val files: FilesViewModel by viewModels()
    private val apps: AppsViewModel by viewModels()

    /** Chi vuole i tasti del volume mentre è sullo schermo. Vanno presi qui: dopo l'attività se li tiene la finestra. */
    internal var volumeKeys: (() -> Unit)? = null

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val press = volumeKeys
        if (press == null || event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) press()
        return true
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val reserved = Reserved(this)
        setContent { CasadocTheme { CompositionLocalProvider(LocalReserved provides reserved) { reserved.DeveloperFrame { LockGate(model, reserved) { AppRoot(model, files, apps, reserved) } } } } }
        // a schermata pronta: prima, Android non la rifarebbe e resterebbe nella lingua del telefono
        window.decorView.post { AppLanguage.handOver(this) }
        // non dopo una rotazione, né riaprendo l'app dalle recenti: il file di allora è già nella libreria
        if (savedInstanceState == null) if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) receive(intent) else model.offerIntro()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    /** Si è aperto qualcosa da qui: andarsene così non è uscire dall'app. */
    private var launching = false
    private var userLeft = false

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        launching = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        userLeft = !launching
    }

    override fun onResume() {
        super.onResume()
        launching = false
        userLeft = false
    }

    override fun onPause() {
        // prima che la cassaforte si chiuda, che può essere appena si esce
        model.vaultItems.flush()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // uscito con Home o dalle recenti: tornando, «indietro» resta dentro CasaDoc. Solo se l'app sparisce davvero: un permesso chiesto da qui non la ferma
        if (userLeft) model.forgetCaller()
        model.session?.flush()
        model.editing.flush()
        model.office.flush()
        // uscendo si rivede la schermata iniziale: permessi, tema e file possono essere cambiati
        model.app.widgets.run { listening.moved(); refresh() }
    }

    override fun onPictureInPictureModeChanged(inside: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(inside, config)
        model.app.lock.pictured(inside)
        model.app.vault.pictured(inside)
    }

    private fun receive(intent: Intent) {
        // l'icona, una notifica, un widget, un altro file: quello di prima non riporta più da dove era venuto
        model.forgetCaller()
        if (model.widgets.take(files)) return
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> return model.offerIntro()
        }
        // un file della cassaforte tornato indietro: aprendolo da qui se ne farebbe una copia in chiaro
        if (uris.any { VaultShares.isOurs(this, it) }) return model.say(UiText(R.string.vault_items_already_inside))
        // quello che arriva sta sopra a dove si stava scrivendo: la tastiera resterebbe aperta a coprirlo. Il testo scritto resta dov'è
        currentFocus?.let {
            it.clearFocus()
            WindowCompat.getInsetsController(window, it).hide(WindowInsetsCompat.Type.ime())
        }
        // chi apre un file vuole vedere quello: la presentazione resta per la prossima volta
        model.closeIntro()
        // e non un'immagine rimasta aperta: quella si ritrova
        model.photoEditor.aside()
        model.soundEditor.listOpen = false
        model.soundEditor.close()
        // né dietro la Cassaforte, che copre tutto
        model.vault.leave()
        // né dietro un libro aperto o lo scaffale
        model.app.books.leave()
        // né dietro la pagina delle copie o l'editor video, che salva da sé
        model.backups.close()
        model.codes.close()
        model.videoEditor.listOpen = false
        if (model.studio.open != null && model.studio.camera == null) model.videoEditor.close()
        val some = uris.filterNot { ShareOptions.isOwn(this, it) }.distinct().take(MAX_FILES)
        val note = if (some.isEmpty() && intent.action == Intent.ACTION_SEND) SharedNote.of(intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()) else null
        when {
            note != null -> model.addNote(note)
            some.isEmpty() -> model.say(UiText(R.string.library_no_file_received))
            intent.component?.className == ShareOptions.OPENER || intent.action == Intent.ACTION_VIEW && !model.app.settings.keepOpened -> model.view(some, outside = true)
            else -> model.import(some)
        }
    }

    companion object {
        private const val MAX_FILES = 100

        /** Riporta davanti l'app com'è (dalle notifiche). */
        fun pending(context: Context): PendingIntent = PendingIntent.getActivity(context, 0,
            Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    }
}
