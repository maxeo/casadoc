package net.maxeo.casadoc

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.AudioPlayer
import net.maxeo.casadoc.audio.FileAudioPlayer
import net.maxeo.casadoc.audio.Recordings
import net.maxeo.casadoc.audio.SpeechExport
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.l10n.AndroidTexts
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.media.Positions
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File
import java.util.concurrent.Executors

/** Le cose che durano più di una schermata: la libreria, il lettore audio, le registrazioni, le operazioni sui file. */
class CasadocApp : Application() {
    /** Per i lavori da finire anche se la schermata si chiude (salvataggi, fine di una registrazione). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var library: Library
        private set
    lateinit var player: AudioPlayer
        private set
    lateinit var recordings: Recordings
        private set

    lateinit var settings: AppSettings
        private set

    /** A che punto si era rimasti nei video e negli audio lunghi. */
    val positions by lazy { Positions(File(filesDir, "positions.txt")) }

    /** Il lettore dei file audio ([player] è per le registrazioni dei documenti). */
    val fileAudio by lazy { FileAudioPlayer(this, scope, positions) }

    /** Il testo riconosciuto nelle immagini. */
    val ocr by lazy { OcrStore(File(cacheDir, "ocr")) }

    /** La voce che legge i testi. */
    val speech by lazy { SpeechReader(this) }

    /** Le operazioni lunghe sui file del telefono. */
    val files by lazy { FileJobs(this) }

    /** Chi salva quella lettura in un file audio. */
    val speechExport by lazy { SpeechExport(this, scope) }

    /** Cresce a ogni modifica della libreria: chi mostra qualcosa rilegge. */
    val revision = MutableStateFlow(0)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Texts.current = AndroidTexts(this)
        // se Android chiude l'app mentre lo scanner di Google è davanti, la prima a rinascere è la sua schermata, che senza cade
        OcrEngine.initialize(this)
        // subito: nate mentre la schermata si compone, un'altra parte dell'app non le potrebbe ancora leggere
        settings = AppSettings(this)
        library = Library(File(filesDir, "library"), dispose = ::dispose)
        player = AudioPlayer(this, scope)
        recordings = Recordings(this)
        scope.launch {
            withContext(Dispatchers.IO) {
                shareFolder().deleteRecursively()
                // i pezzi di un audio che si stava salvando quando l'app è caduta
                SpeechExport.folder(this@CasadocApp).deleteRecursively()
                library.tidyTrash(settings.keepTrash)
            }
            recordings.recover()
        }
    }

    // un file per volta, e chi elimina non aspetta
    private val disposal = Executors.newSingleThreadExecutor()

    /** Butta quello che è stato eliminato, dopo il testo riconosciuto dalle sue immagini: può contenere dati sanitari. */
    private fun dispose(gone: File) = disposal.execute {
        ocr.forget(gone)
        gone.deleteRecursively()
    }

    fun changed() {
        revision.value++
    }

    /** I file preparati per la condivisione: si buttano al prossimo avvio (chi li riceve può leggerli con calma). */
    fun shareFolder() = File(cacheDir, "share")
}
