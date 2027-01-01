package net.maxeo.casadoc.audio

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.viewer

/** Un lettore di chi guarda da un browser: niente notifica né comandi di sistema, che sono del telefono, e prima di suonare chiede a [mayPlay]. */
class Away(val scope: CoroutineScope, val mayPlay: () -> Boolean)

/**
 * Quello che si ascolta da una finestra. Il telefono ha i lettori dell'app, che vanno avanti anche a schermo spento; chi guarda da un browser
 * ([viewer]) ne ha di suoi: quello che il telefono ascolta non lo vede, non lo ferma e non lo cambia. Dal thread principale.
 */
class WindowSound(private val app: CasadocApp, private val viewer: Viewer?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val away = viewer?.let { v -> Away(scope) { (!taken).also { if (!it) v.told(UiText(R.string.screen_sound_taken)) } } }

    /** Il telefono suona o registra: l'altoparlante e il microfono sono suoi. */
    private val taken get() = app.recordings.state.value != null || VoiceRecorder.running || app.player.state.value.playing || app.fileAudio.state.value.playing || app.speech.state.value.playing

    private val ownPlayer = lazy { AudioPlayer(app, scope, away) }
    private val ownFiles = lazy { FileAudioPlayer(app, scope, app.positions, away) }
    private val ownSpeech = lazy { SpeechReader(app, away) }
    private val ownBooks = lazy { if (viewer == null) Books(app, this) else Books(app, this, app.books.shelf) }

    val player: AudioPlayer get() = if (viewer == null) app.player else ownPlayer.value
    val fileAudio: FileAudioPlayer get() = if (viewer == null) app.fileAudio else ownFiles.value
    val speech: SpeechReader get() = if (viewer == null) app.speech else ownSpeech.value
    val books: Books get() = ownBooks.value

    /** Se un'anteprima può farsi sentire: a chi guarda da un browser dice da sé perché no. */
    fun mayPlay() = away?.mayPlay?.invoke() != false

    fun pause() {
        if (viewer == null || ownPlayer.isInitialized()) player.pause()
        if (viewer == null || ownFiles.isInitialized()) fileAudio.pause()
        if (viewer == null || ownSpeech.isInitialized()) speech.pause()
    }

    /** Chi guardava se n'è andato. */
    fun close() {
        check(viewer != null)
        if (ownBooks.isInitialized()) books.close()
        if (ownPlayer.isInitialized()) player.stop()
        if (ownFiles.isInitialized()) fileAudio.close()
        if (ownSpeech.isInitialized()) speech.stop()
        scope.cancel()
    }
}

/** L'ascolto della finestra di questa schermata. */
internal fun Context.sound(): WindowSound = viewer()?.sound ?: (applicationContext as CasadocApp).sound
