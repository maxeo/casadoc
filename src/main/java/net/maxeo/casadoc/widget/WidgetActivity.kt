package net.maxeo.casadoc.widget

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.edit.baseName
import java.io.File

/**
 * Dove porta un tocco su un widget: una finestra trasparente che dura un attimo. Serve perché Android dà il microfono, e lascia ripartire
 * l'audio, solo a un'app che si vede; e perché le altre app non la possono aprire, mentre [MainActivity] sì: quello che c'è da fare glielo
 * lascia in [Widgets.request], non nell'intent.
 */
class WidgetActivity : ComponentActivity() {
    private val app get() = application as CasadocApp
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it[Manifest.permission.RECORD_AUDIO] == true) record() else refused()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        // trasparenti anche le barre, se no per un attimo diventano nere
        SystemBarStyle.dark(Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        super.onCreate(savedInstanceState)
        // rifatta mentre Android chiede il microfono: la risposta arriva lo stesso
        if (savedInstanceState == null) lifecycleScope.launch { act() }
    }

    private suspend fun act() {
        val key = intent.getStringExtra(WidgetIntents.KEY)
        when (intent.action) {
            WidgetIntents.RECORD -> if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record()
                else microphone.launch(listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }).toTypedArray())
            WidgetIntents.RESUME -> resumeListening()
            WidgetIntents.OPEN -> enter(chosen(key)?.let(WidgetRequest::Open))
            WidgetIntents.OPEN_LISTENED -> enter(withContext(Dispatchers.IO) { app.widgets.run { listening.last?.let(::targetOf) } }?.let(WidgetRequest::Open))
            WidgetIntents.CREATE -> enter(NewFile.entries.firstOrNull { it.name == key }?.let(WidgetRequest::Create))
            WidgetIntents.SEARCH -> enter(WidgetRequest.Search)
            WidgetIntents.CLEAN -> enter(WidgetRequest.Clean)
            WidgetIntents.ACCESS -> enter(WidgetRequest.Access)
            else -> enter(null)
        }
    }

    // la riga la mette la schermata iniziale: si apre solo se è davvero di quel widget
    private suspend fun chosen(key: String?): WidgetTarget? {
        val choice = app.widgets.choice(intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        return WidgetTarget.of(key)?.takeIf { withContext(Dispatchers.IO) { app.widgets.reader.allows(choice, key) } }
    }

    /** Apre l'app, che fa [request]; senza, la mostra com'è. */
    private fun enter(request: WidgetRequest?) {
        app.widgets.request = request
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    // ---------------------------------------------------------------- registrare

    private fun record() {
        if (app.recordings.state.value != null) return finish()
        app.recordings.start(Reserved(this), null, baseName(NewFile.RECORDING))
        // si resta davanti finché il microfono non è preso: a finestra chiusa Android lo negherebbe
        wait { app.recordings.state.first { it != null } }
    }

    private fun wait(block: suspend () -> Unit) {
        lifecycleScope.launch {
            if (withTimeoutOrNull(4_000) { block() } == null && intent.action == WidgetIntents.RECORD) say(tr(R.string.audio_recording_not_started))
            finish()
        }
    }

    private fun refused() {
        say(tr(R.string.document_microphone_text))
        // negato per sempre: Android non lo chiede più, resta la pagina dell'app
        if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            // il testo dice già dove andare
        }
        finish()
    }

    // ---------------------------------------------------------------- riprendere l'ascolto

    /** Il lettore non ha più niente in mano: gli si ridà quello che c'era, dal punto in cui si era. */
    private suspend fun resumeListening() {
        val x = app.widgets.listening.last ?: return enter(null)
        val target = withContext(Dispatchers.IO) { app.widgets.targetOf(x) } ?: return enter(null)
        // protetto: prima ci si fa riconoscere
        if (app.lock.on && withContext(Dispatchers.IO) { app.widgets.protects(target) }) return enter(WidgetRequest.Open(target))
        val file = File(x.path!!)
        when (x.source) {
            // la voce legge il testo che c'è sullo schermo: si apre quello, e il punto se lo ricorda lei
            ListeningSource.SPEECH -> enter(WidgetRequest.Open(target))
            ListeningSource.RECORDING -> {
                app.player.load(x.key, file, x.title, x.subtitle, x.duration)
                app.player.seek(x.seconds)
                app.player.play()
                wait { app.player.state.first { it.playing || it.failed } }
            }
            ListeningSource.FILE -> {
                app.fileAudio.open(file, x.title, listOf(file))
                if (!app.fileAudio.state.value.playing) app.fileAudio.toggle()
                wait {
                    app.fileAudio.state.first { it.playing && it.duration > 0 || it.problem != null }
                    app.fileAudio.seek(x.seconds)
                }
            }
        }
    }

    private fun say(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()
}
