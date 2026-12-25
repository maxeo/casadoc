package net.maxeo.casadoc.audio

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.DocumentsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** A che punto è un salvataggio: [fraction] da 0 a 1, [detail] la pagina o il capitolo. */
data class ExportState(val title: String, val fraction: Float = 0f, val detail: String = "")

/** Perché un salvataggio non è riuscito. */
private class ExportException(override val text: UiText, cause: Throwable? = null) : Exception(cause), ShownProblem {
    override val message get() = text.toString()
}

/**
 * Salva la lettura di un testo in un file audio: la voce scrive un paragrafo per volta nella cache, ognuno si aggiunge all'm4a e si
 * butta, e alla fine l'm4a va dove si è scelto. Uno per tutta l'app: continua anche a schermo spento ([SpeechExportService]).
 */
class SpeechExport(private val context: Context, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<ExportState?>(null)

    /** Null se non si sta salvando niente. */
    val state: StateFlow<ExportState?> = _state.asStateFlow()

    /** Com'è finita, finché qualcuno non lo mostra. */
    var outcome by mutableStateOf<UiText?>(null)
    private var job: Job? = null

    /** Il perché di un annullamento che non ha chiesto l'utente. */
    private var reason: UiText? = null
    @Volatile private var writing = false

    fun start(document: SpokenDocument, title: String, plan: ExportPlan, voice: Voice, speed: Float, target: Uri) {
        if (job?.isActive == true) return
        outcome = null
        reason = null
        writing = false
        _state.value = ExportState(title)
        val wake = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Casadoc:audio").apply { setReferenceCounted(false) }
        wake.acquire(MAX_HOURS * 3_600_000L)
        SpeechExportService.start(context)
        job = scope.launch {
            var message: UiText? = null
            var saved = false
            try {
                withContext(Dispatchers.IO) { save(document, title, plan, voice, speed, target) }
                saved = true
                message = UiText(R.string.audio_saved)
            } catch (e: ExportException) {
                message = e.text
            } finally {
                // tutto qui dentro: tornando da un altro thread un lavoro annullato si fermerebbe, e la finestra resterebbe lì
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        // i pezzi possono dire cose private: non restano mai
                        folder(context).deleteRecursively()
                        // il file vuoto creato dal selettore; uno che c'era già resta, se non lo si è ancora toccato
                        if (!saved && (writing || isEmpty(target))) runCatching { DocumentsContract.deleteDocument(context.contentResolver, target) }
                        document.close()
                    }
                    wake.release()
                    outcome = message ?: reason
                    _state.value = null
                }
            }
        }
    }

    fun cancel(reason: UiText? = null) {
        this.reason = reason
        job?.cancel()
    }

    private suspend fun save(document: SpokenDocument, title: String, plan: ExportPlan, voice: Voice, speed: Float, target: Uri) {
        val folder = folder(context)
        folder.deleteRecursively()
        if (!folder.mkdirs()) throw ExportException(FULL)
        val whole = File(folder, "audio.m4a")
        val chapters = ArrayList<Pair<Double, String>>()
        try {
            val synth = Synthesizer(context, voice, speed)
            synth.use {
                SpeechFile(whole).use { out ->
                    for (section in plan.sections) {
                        coroutineContext.ensureActive()
                        val pieces = plan.pieces(section, sectionOf(document, section))
                        val total = pieces.sumOf { it.length }.coerceAtLeast(1)
                        var done = 0
                        val name = if (document.sections > 1) tr(document.unit.of, section + 1, document.sections) else ""
                        if (pieces.isNotEmpty()) {
                            out.silence(BETWEEN_SECTIONS)
                            chapters += out.seconds to document.name(section)
                        }
                        for (piece in pieces) {
                            val part = section - plan.sections.first + done.toFloat() / total
                            _state.value = ExportState(title, part / plan.sections.count(), name)
                            if (folder.usableSpace < RESERVE) throw ExportException(FULL)
                            val file = File(folder, "piece.wav")
                            synth.write(piece, file)
                            val job = coroutineContext
                            out.add(file) { job.ensureActive() }
                            file.delete()
                            out.silence(BETWEEN)
                            done += piece.length
                        }
                    }
                    if (out.seconds == 0.0) throw ExportException(UiText(R.string.audio_no_words))
                    out.finish()
                }
            }
            ChapterWriter.write(whole, chapters)
        } catch (e: IOException) {
            throw failed(e, if (folder.usableSpace < RESERVE) FULL else BROKEN)
        } catch (e: IllegalStateException) {
            // così finisce il codificatore, anche quando non può più scrivere. Anche un annullamento è di questa famiglia
            coroutineContext.ensureActive()
            throw failed(e, if (folder.usableSpace < RESERVE) FULL else BROKEN)
        } catch (e: IllegalArgumentException) {
            throw failed(e, BROKEN)
        }
        coroutineContext.ensureActive()
        _state.value = ExportState(title, 1f)
        try {
            val job = coroutineContext
            writing = true
            (context.contentResolver.openOutputStream(target, "wt") ?: throw IOException()).use { output ->
                whole.inputStream().use { input ->
                    val block = ByteArray(1 shl 16)
                    while (true) {
                        job.ensureActive()
                        val n = input.read(block)
                        if (n < 0) break
                        output.write(block, 0, n)
                    }
                }
            }
        } catch (e: IOException) {
            throw failed(e, UiText(R.string.audio_cannot_write_space))
        } catch (e: SecurityException) {
            throw failed(e, UiText(R.string.common_cannot_write_there))
        }
    }

    private fun isEmpty(target: Uri) = runCatching { context.contentResolver.openFileDescriptor(target, "r")?.use { it.statSize == 0L } }.getOrNull() == true

    // nel registro solo che errore è: il messaggio potrebbe dire altro
    private fun failed(e: Exception, message: UiText): ExportException {
        AppLog.warning(TAG, LogEvent.AUDIO_SAVE, e)
        return ExportException(message, e)
    }

    // una sezione rovinata non ferma le altre, come quando si ascolta
    private fun sectionOf(document: SpokenDocument, section: Int): List<Paragraph> = try {
        document.read(section)
    } catch (e: OutOfMemoryError) {
        throw ExportException(UiText(R.string.audio_text_too_large), e)
    } catch (e: Exception) {
        if (document.sections == 1) throw ExportException(UiText(R.string.audio_text_unreadable_now), e)
        emptyList()
    }

    companion object {
        private const val TAG = "CasadocExport"
        private const val MAX_HOURS = 6
        private const val RESERVE = 50L shl 20

        /** Le pause, in secondi. */
        private const val BETWEEN = 0.35
        private const val BETWEEN_SECTIONS = 0.8
        private val FULL = UiText(R.string.audio_no_space)
        private val BROKEN = UiText(R.string.audio_cannot_write)
        val VOICE_STOPPED = UiText(R.string.audio_voice_stopped)

        /** Dove stanno i pezzi mentre si salva; si svuota anche quando l'app si riapre. */
        fun folder(context: Context) = File(context.cacheDir, "speech-audio")
    }

    /** La voce che scrive nei file, separata da quella che si ascolta. */
    private class Synthesizer(private val context: Context, private val voice: Voice, private val speed: Float) : Closeable {
        private var speech: TextToSpeech? = null
        private var count = 0
        @Volatile private var waiting: Pair<String, CompletableDeferred<Boolean>>? = null

        suspend fun write(text: String, file: File) {
            // il servizio della voce ogni tanto cade: una volta si riprova da capo
            repeat(2) {
                if (attempt(text, file)) return
                close()
            }
            throw ExportException(VOICE_STOPPED)
        }

        private suspend fun attempt(text: String, file: File): Boolean {
            val s = speech ?: open() ?: return false
            val id = "${count++}"
            val done = CompletableDeferred<Boolean>()
            waiting = id to done
            if (s.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) return false
            return withTimeoutOrNull(PATIENCE) { done.await() } == true
        }

        private suspend fun open(): TextToSpeech? {
            val ready = CompletableDeferred<Int>()
            val s = TextToSpeech(context.applicationContext) { ready.complete(it) }
            speech = s
            if (withTimeoutOrNull(PATIENCE) { ready.await() } != TextToSpeech.SUCCESS) return null
            // senza questa il telefono potrebbe usarne una in rete
            if (s.setVoice(voice) != TextToSpeech.SUCCESS) return null
            s.setSpeechRate(speed)
            s.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) = ended(id, true)
                @Deprecated("Vuole l'altra, ma va scritta") override fun onError(id: String) = ended(id, false)
                override fun onError(id: String, code: Int) = ended(id, false)
                override fun onStop(id: String, interrupted: Boolean) = ended(id, false)
            })
            return s
        }

        private fun ended(id: String, well: Boolean) {
            waiting?.let { (wanted, done) -> if (wanted == id) done.complete(well) }
        }

        override fun close() {
            speech?.stop()
            speech?.shutdown()
            speech = null
        }

        private companion object {
            const val PATIENCE = 120_000L
        }
    }
}
