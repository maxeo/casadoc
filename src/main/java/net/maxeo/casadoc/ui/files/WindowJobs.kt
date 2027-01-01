package net.maxeo.casadoc.ui.files

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Conflict
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.Viewer

/**
 * Le operazioni sui file, viste da una finestra. Dal telefono si vede e si ferma tutto. Chi guarda da un browser ([viewer]) ferma e risponde solo
 * alle sue: di quelle degli altri sa che ce n'è una, non che cosa fa, e gli avvisi non gli arrivano.
 */
class WindowJobs(private val jobs: FileJobs, private val viewer: Viewer?, scope: CoroutineScope) {
    val state: StateFlow<FileJob?> = if (viewer == null) jobs.state else jobs.state.map(::seen).stateIn(scope, SharingStarted.Eagerly, seen(jobs.state.value))
    val question: StateFlow<Question?> = if (viewer == null) jobs.question
        else jobs.question.map { q -> q?.takeIf { it.by === viewer } }.stateIn(scope, SharingStarted.Eagerly, null)
    val revision: StateFlow<Int> get() = jobs.revision
    val messages: Flow<Notice> = if (viewer == null) jobs.messages else jobs.away.filter { it.first === viewer }.map { it.second }

    private fun seen(job: FileJob?) = if (job == null || job.by === viewer) job else FileJob(UiText(R.string.lock_working), "", job.done, job.total, elsewhere = true)

    /** Ce n'è una in corso, di chiunque sia. */
    val busy get() = jobs.state.value != null

    fun say(message: UiText) = jobs.say(Notice(message), viewer)
    fun say(notice: Notice) = jobs.say(notice, viewer)
    fun changed() = jobs.changed()

    fun cancel() {
        if (viewer == null || jobs.state.value?.by === viewer) jobs.cancel()
    }

    fun start(label: UiText, secret: Boolean = false, block: (Progress) -> Notice?) = jobs.start(label, secret, viewer, block)

    suspend fun <T> alongside(label: UiText, show: (done: Long, total: Long) -> Unit, block: suspend (Progress) -> T): T = jobs.alongside(label, show, viewer, block)

    fun ask(conflict: Conflict, many: Boolean): Answer? = jobs.ask(conflict, many)
}
