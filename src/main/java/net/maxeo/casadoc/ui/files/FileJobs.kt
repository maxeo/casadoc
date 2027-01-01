package net.maxeo.casadoc.ui.files

import androidx.annotation.PluralsRes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.backup.BackupException
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Conflict
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Outcome
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.inSentence
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.view.UnreadableException
import java.io.IOException
import java.util.concurrent.CancellationException

/** L'operazione in corso; [total] è 0 finché non si sa quanto manca. Con [secret] parla di documenti protetti: a blocco chiuso non si dice di chi. */
data class FileJob(val label: UiText, val name: String = "", val done: Long = 0, val total: Long = 0, val secret: Boolean = false) {
    val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

/** Un nome già presente, che aspetta una risposta. */
class Question(val conflict: Conflict, val many: Boolean) {
    internal val answer = CompletableDeferred<Answer?>()

    fun reply(a: Answer?) {
        answer.complete(a)
    }
}

/** Le operazioni lunghe sui file, una alla volta: vivono con l'app, non con la schermata, e [FileService] le tiene in primo piano. */
class FileJobs(private val app: CasadocApp) {
    val state = MutableStateFlow<FileJob?>(null)
    val question = MutableStateFlow<Question?>(null)

    /** Cresce a ogni modifica ai file: gli elenchi si rileggono. */
    val revision = MutableStateFlow(0)

    private val _messages = Channel<Notice>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Gli stessi per chi guarda da un browser. Di quello che è protetto non sa mai di chi si parla. */
    val away = MutableSharedFlow<Notice>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var progress: Progress? = null

    fun say(message: UiText) = say(Notice(message))

    fun say(notice: Notice) = say(notice, notice)

    // [bare] è quello che si dice a blocco chiuso
    private fun say(notice: Notice, bare: Notice) {
        _messages.trySend(if (app.lock.engaged) bare else notice)
        away.tryEmit(if (app.lock.on) bare else notice)
    }

    fun changed() {
        revision.value++
    }

    fun cancel() {
        progress?.cancel()
        question.value?.reply(null)
    }

    /** Fa [block] su un altro thread; quello che dà è l'avviso finale. Dice di no se ce n'è già una in corso. */
    fun start(label: UiText, secret: Boolean = false, block: (Progress) -> Notice?) {
        if (state.value != null) return say(UiText(R.string.files_busy))
        var shown = 0L
        val own = Progress { done, total, name ->
            val now = System.nanoTime()
            if (now - shown > 100_000_000) {
                shown = now
                state.value = FileJob(label, name, done, total, secret)
            }
        }
        progress = own
        state.value = FileJob(label, secret = secret)
        app.scope.launch {
            // un'operazione che finisce subito non merita una notifica
            val service = launch {
                delay(700)
                FileService.start(app)
            }
            try {
                withContext(Dispatchers.IO) { block(own) }?.let { say(it, if (secret) Notice(UiText(R.string.common_done)) else it) }
            } catch (e: CancellationException) {
                say(UiText(R.string.common_cancelled))
            } catch (e: Exception) {
                when (e) {
                    is BackupException -> AppLog.error("CasadocBackup", LogEvent.BACKUP, e)
                    is RemoteException -> AppLog.error("CasadocCloud", LogEvent.REMOTE, e)
                    is IOException -> AppLog.error("CasadocFiles", LogEvent.FILE_IO, e)
                }
                val why = Notice(explain(e))
                say(why, if (secret) Notice(UiText(R.string.files_failed)) else why)
            } finally {
                service.cancel()
                question.value = null
                progress = null
                state.value = null
                changed()
            }
        }
    }

    /**
     * Fa [block], che mostra da sé com'è andata, e intanto lo tiene vivo come le operazioni di qui: servizio, notifica e «Annulla».
     * Se ce n'è già una in corso l'app la tiene viva lei. Dal thread principale; [show] arriva da quello del lavoro.
     */
    suspend fun <T> alongside(label: UiText, show: (done: Long, total: Long) -> Unit, block: suspend (Progress) -> T): T = coroutineScope {
        val free = state.value == null
        var shown = 0L
        val own = Progress { done, total, _ ->
            show(done, total)
            val now = System.nanoTime()
            if (free && now - shown > 100_000_000) {
                shown = now
                state.value = FileJob(label, "", done, total, secret = true)
            }
        }
        if (!free) return@coroutineScope block(own)
        progress = own
        state.value = FileJob(label, secret = true)
        val service = launch {
            delay(700)
            FileService.start(app)
        }
        try {
            block(own)
        } finally {
            service.cancel()
            progress = null
            state.value = null
        }
    }

    /** Chiede che cosa fare, dal thread dell'operazione, che intanto aspetta. */
    fun ask(conflict: Conflict, many: Boolean): Answer? {
        val q = Question(conflict, many)
        question.value = q
        return runBlocking { q.answer.await() }.also { question.value = null }
    }

    companion object {
        fun explain(e: Exception): UiText = when (e) {

            is ShownProblem -> e.text
            is UnreadableException -> UiText.plain(e.message!!)
            is RemoteException -> RemoteTexts.of(e)
            is IOException -> UiText(R.string.files_failed_io)
            else -> UiText(R.string.files_failed)
        }

        /** «3 elementi copiati, 1 saltato», o perché qualcosa non è andato. */
        fun summary(o: Outcome, @PluralsRes done: Int): UiText {
            val parts = listOfNotNull(
                if (o.done > 0) trCount(done, o.done, o.done) else null,
                if (o.skipped > 0) trCount(R.plurals.files_items_skipped, o.skipped, o.skipped) else null,
                if (o.cancelled) tr(R.string.common_cancelled).inSentence() else null,
                
                o.failures.firstOrNull()?.let { f ->
                    val name = f.name.take(50)
                    val reason = f.reason.toString().replaceFirstChar(Char::lowercase)
                    val others = o.failures.size - 1
                    if (others > 0) trCount(R.plurals.files_item_failed_and_others, others, others, name, reason) else tr(R.string.files_item_failed, name, reason)
                },
            )
            return if (parts.isEmpty()) UiText(R.string.common_done) else UiText.plain(Formats.commas(parts).replaceFirstChar(Char::uppercase))
        }
    }
}
