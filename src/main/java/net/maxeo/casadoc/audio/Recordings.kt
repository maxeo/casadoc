package net.maxeo.casadoc.audio

import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.OggFile
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Reserved
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** La registrazione in corso. I tempi sono di SystemClock.elapsedRealtime. */
data class RecordingState(
    /** Il casadoc in cui finirà; null se diventerà un file di Documenti. */
    val document: String?, val title: String, val since: Long, val before: Long, val paused: Boolean,
) {
    /** Millisecondi registrati finora. */
    fun elapsed(): Long = before + if (paused) 0 else SystemClock.elapsedRealtime() - since
}

/** Una registrazione appena diventata un file di Documenti, col nome proposto e quanto dura. */
class NewRecording(val id: String, val name: String, val seconds: Double)

/**
 * Le registrazioni. Il file è un Ogg Opus scritto man mano in files/recordings accanto a un piccolo JSON che dice di quale
 * documento è, o in che cartella di Documenti diventa un file: se l'app muore, al prossimo avvio [recover] taglia l'ultima pagina rimasta a metà e lo mette al suo posto.
 */
class Recordings(private val app: CasadocApp) {
    private val folder = File(app.filesDir, "recordings")
    private val _state = MutableStateFlow<RecordingState?>(null)
    val state: StateFlow<RecordingState?> = _state.asStateFlow()

    private val _unnamed = MutableStateFlow<NewRecording?>(null)
    /** Quella fermata dall'app, a cui si può dare un nome: è già salvata, chi non risponde non la perde. */
    val unnamed: StateFlow<NewRecording?> = _unnamed.asStateFlow()
    @Volatile private var naming = false

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** L'ampiezza dell'ultimo momento, da 0 a 1, per far vedere che il microfono sente. */
    var level: () -> Float = { 0f }
        internal set

    class Files(val audio: File, val info: File)

    // quelle cominciate da quando l'app è accesa: da un widget si può cominciare prima che [recover] abbia finito
    private val own = ConcurrentHashMap.newKeySet<File>()

    /** Comincia: in un casadoc, o se [document] è null in un file nuovo di Documenti, che si chiama [title] e va in [folder]. */
    fun start(@Suppress("UNUSED_PARAMETER") reserved: Reserved, document: String?, title: String, folder: String? = null) {
        if (_state.value != null) return
        app.player.pause()
        // l'altoparlante finirebbe nella registrazione
        app.webOrNull?.screens?.shown?.sound?.pause()
        try {
            ContextCompat.startForegroundService(app, Intent(app, RecordingService::class.java)
                .putExtra(RecordingService.DOCUMENT, document).putExtra(RecordingService.TITLE, title).putExtra(RecordingService.FOLDER, folder))
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDING_START, e)
            say(UiText(R.string.audio_recording_not_started))
        }
    }

    // ogni comando vuole il lasciapassare, non solo il primo: riprendere una registrazione in pausa riaccende il microfono
    fun togglePause(@Suppress("UNUSED_PARAMETER") reserved: Reserved) = send(RecordingService.PAUSE)

    /** Ferma e salva; con [ask] poi si propone di darle un nome (vedi [unnamed]). */
    fun stop(@Suppress("UNUSED_PARAMETER") reserved: Reserved, ask: Boolean = false) {
        naming = ask
        send(RecordingService.STOP)
    }

    fun named(@Suppress("UNUSED_PARAMETER") reserved: Reserved) {
        _unnamed.value = null
    }

    private fun send(action: String) {
        if (_state.value != null) app.startService(Intent(app, RecordingService::class.java).setAction(action))
    }

    // ---------------------------------------------------------------- dal servizio

    internal fun prepare(document: String?, title: String, into: String?): Files {
        folder.mkdirs()
        val id = UUID.randomUUID().toString()
        val files = Files(File(folder, "$id$AUDIO"), File(folder, "$id$INFO"))
        own += files.audio
        val start = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        files.info.writeText(Json.write(JsonObject("document" to document?.let(::JsonText), "title" to JsonText(title), "start" to JsonText(start),
            "file" to JsonBool(document == null), "folder" to into?.let(::JsonText))))
        return files
    }

    internal fun update(state: RecordingState?) {
        _state.value = state
    }

    internal fun say(message: UiText) {
        _messages.trySend(message)
    }

    /** La registrazione è finita: dopo [close], che chiude il file, va nel documento o fra i documenti. */
    internal fun finished(files: Files, close: () -> Unit) {
        _state.value = null
        val ask = naming
        naming = false
        app.scope.launch {
            val seconds = withContext(Dispatchers.IO) { runCatching { close(); keep(files.audio) }.onFailure { AppLog.error(TAG, LogEvent.RECORDING_SAVE, it) } }
            app.changed()
            val id = files.audio.name.removeSuffix(AUDIO)
            val name = if (ask && seconds.getOrNull() != null) withContext(Dispatchers.IO) { app.library.file(id)?.name } else null
            if (name != null) {
                _unnamed.value = NewRecording(id, name, seconds.getOrThrow()!!)
                return@launch
            }
            say(when {
                seconds.isFailure -> UiText(R.string.audio_recording_not_kept)
                seconds.getOrNull() == null -> UiText(R.string.audio_recording_too_short)
                else -> UiText(R.string.audio_recording_saved, clock(seconds.getOrThrow()!!))
            })
        }
    }

    /** All'avvio: le registrazioni rimaste a metà quando l'app è morta. */
    suspend fun recover() {
        val saved = withContext(Dispatchers.IO) {
            folder.listFiles { f -> f.name.endsWith(AUDIO) }.orEmpty().filter { it !in own }.mapNotNull { f ->
                runCatching { keep(f) }.onFailure { AppLog.error(TAG, LogEvent.RECORDING_RECOVER, it) }.getOrNull()
            }
        }
        if (saved.isEmpty()) return
        app.changed()
        say(if (saved.size == 1) UiText(R.string.audio_recording_recovered, clock(saved[0])) else UiText.plural(R.plurals.audio_recordings_recovered, saved.size, saved.size))
    }

    /** Mette il file al suo posto; dà i secondi, o null se non c'è audio (e lo butta). */
    private fun keep(audio: File): Double? {
        val id = audio.name.removeSuffix(AUDIO)
        val file = File(folder, id + INFO)
        val seconds = OggFile.repair(audio)
        if (seconds == null) {
            audio.delete()
            file.delete()
            return null
        }
        val info = runCatching { Json.parse(file.readText()) as JsonObject }.getOrNull()
        val title = info?.get("title").text ?: tr(R.string.common_recording)
        val start = info?.get("start").text ?: OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val library = app.library
        if ((info?.get("file") as? JsonBool)?.value == true) {
            library.createFile(audio, title + AUDIO, info["folder"].text, id)
            file.delete()
            return seconds
        }
        // il documento può non esserci più: la registrazione non si perde comunque
        val document = info?.get("document").text?.takeIf { d -> library.exists(d) && runCatching { library.open(d).canEdit }.getOrDefault(false) }
            ?: library.create(tr(R.string.audio_recording_recovered_title))
        library.addAudio(document, audio, id, title, start, seconds)
        file.delete()
        return seconds
    }

    private companion object {
        const val TAG = "CasadocRecorder"
        const val AUDIO = ".ogg"
        const val INFO = ".json"
    }
}
