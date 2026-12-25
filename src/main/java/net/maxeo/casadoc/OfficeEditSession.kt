package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.office.Choice
import net.maxeo.casadoc.edit.office.ExcelWork
import net.maxeo.casadoc.edit.office.NotEditable
import net.maxeo.casadoc.edit.office.OfficeDraft
import net.maxeo.casadoc.edit.office.OfficeWork
import net.maxeo.casadoc.edit.office.Step
import net.maxeo.casadoc.edit.office.WordWork
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.view.PageSource
import java.io.File
import java.util.UUID

/** Un docx o xlsx aperto in modifica: che cosa si sta correggendo e che cosa è cambiato. Vive col modello, non con la schermata. */
class OfficeEditSession(
    target: EditTarget, val name: String, digest: String, private val work: OfficeWork,
    /** Dove si mettono le copie da mostrare e da controllare. */
    private val folder: File,
    /** Dov'è il file vero, per riprenderlo da dove lo si guardava. */
    val shown: File?,
    private val scope: CoroutineScope, private val say: (UiText) -> Unit, private val keep: () -> Unit,
) {
    /** Dove sta il file; salvando su un collegamento cambia la versione che si ha davanti. */
    var target = target
        private set
    val isWord = work is WordWork
    var digest = digest
        private set

    /** Il paragrafo o la cella che si corregge. */
    var choice by mutableStateOf<Choice?>(null)
        private set

    /** Quello che c'è scritto adesso nel campo, e perché non va bene. */
    var typed by mutableStateOf("")
        private set
    var refused by mutableStateOf<UiText?>(null)
        private set

    /** Cresce quando il campo va riletto, e quando va ridisegnata la pagina. */
    var redrawn by mutableIntStateOf(0)
        private set
    var version by mutableIntStateOf(0)
        private set

    var dirty by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
    var clash by mutableStateOf<FileEditSession.Clash?>(null)

    private var savedTop: Step? = null
    private var waiting: String? = null
    private var pending: Job? = null
    private val order = Mutex()
    private var told = false
    private var ended = false

    // il lavoro sul file, una cosa per volta e fuori dal thread dell'interfaccia; la pagina lo chiede anche dal suo
    private suspend fun <T> working(block: OfficeWork.() -> T): T = withContext(Dispatchers.IO) { synchronized(work) { work.block() } }

    private fun act(block: suspend () -> Unit) = scope.launch {
        order.withLock {
            if (ended) return@launch
            try {
                block()
            } catch (e: NotEditable) {
                say(e.text)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                say(FileJobs.explain(e))
            }
        }
    }

    private suspend fun changed() {
        val (undo, redo, top) = working { Triple(position > 0, position < steps.size, top) }
        canUndo = undo
        canRedo = redo
        dirty = top !== savedTop
        version++
        keep()
    }

    // ---------------------------------------------------------------- scegliere e scrivere

    fun choose(id: String?) = act { select(id) }

    private suspend fun select(id: String?) {
        if (!settle()) {
            refused?.let(say)
            return
        }
        val next = id?.let { working { settle(); choose(it) } }
        choice = next
        typed = next?.text.orEmpty()
        redrawn++
        keep()
    }

    fun beside(down: Boolean) = act { choice?.let { c -> working { beside(c.id, down) } }?.let { select(it) } }

    /** Si scrive nel campo: si applica appena ci si ferma. */
    fun type(text: String) {
        if (text == typed) return
        typed = text
        waiting = text
        refused = null
        dirty = true
        pending?.cancel()
        pending = scope.launch {
            delay(400)
            // da qui non si interrompe a metà
            pending = null
            act { settle() }
        }
    }

    // applica quello che si è scritto; falso se non si può
    private suspend fun settle(): Boolean {
        pending?.cancel()
        pending = null
        val text = waiting ?: return refused == null
        val id = choice?.id ?: return true
        waiting = null
        try {
            working { type(id, text) }
        } catch (e: NotEditable) {
            // si è già scritto altro
            if (waiting == null) refused = e.text
            return false
        }
        changed()
        return waiting == null || settle()
    }

    /** Raccoglie subito quello che si è scritto; falso, dicendo perché, se non si può tenere. */
    suspend fun collect(): Boolean = order.withLock { settle() }.also { if (!it) refused?.let(say) }

    /** Rinuncia a quello che non si può tenere e rimette quello che c'era quando si è scelto questo posto. */
    fun restore() = act {
        refused = null
        waiting = null
        working { untype() }
        select(choice?.id)
        changed()
    }

    fun move(back: Boolean) = act {
        if (refused != null) {
            refused = null
            waiting = null
        } else settle()
        val step = working { move(back) }
        choice = null
        if (step != null && !step.structural) choice = working { choose(step.place) }
        typed = choice?.text.orEmpty()
        redrawn++
        changed()
    }

    fun addAfter() = act {
        val id = choice?.id ?: return@act
        if (!settle()) return@act
        val added = working { (this as WordWork).addAfter(id) }
        changed()
        select(added)
    }

    fun delete() = act {
        val id = choice?.id ?: return@act
        refused = null
        waiting = null
        working { (this as WordWork).delete(id) }
        choice = null
        changed()
    }

    // ---------------------------------------------------------------- pagina, bozza e salvataggio

    /** La pagina del file com'è adesso. Bloccante. */
    fun open(): PageSource = synchronized(work) {
        val file = File(folder, "${UUID.randomUUID()}.${name.substringAfterLast('.')}")
        try {
            work.build(file, checked = false)
            if (work is ExcelWork && work.staleCount > 0 && !told) {
                told = true
                scope.launch { say(UiText(R.string.officeedit_recalculated)) }
            }
            work.page(file)
        } finally {
            // resta leggibile da chi lo ha aperto, e se ne va con lui
            file.delete()
        }
    }

    /** Il file da tenere, già riletto e controllato. */
    suspend fun build(): Pair<File, Step?> = working { File(folder, "${UUID.randomUUID()}.${name.substringAfterLast('.')}").also { build(it, checked = true) } to top }

    /** [top] è l'ultimo cambio che c'è nel file salvato. */
    suspend fun saved(top: Step?, digest: String, target: EditTarget) {
        this.digest = digest
        this.target = target
        savedTop = top
        // quello che si scrive da qui in poi è un altro cambio
        dirty = working { settle(); this.top } !== top || waiting != null
    }

    suspend fun draft(): OfficeDraft = working { OfficeDraft(target, name, digest, steps.toList(), position, if (savedTop == null) 0 else steps.indexOf(savedTop) + 1, choice?.id) }
        .let { d -> if (savedTop != null && d.saved == 0) OfficeDraft(d.target, d.name, d.digest, d.steps, d.position, -1, d.chosen) else d }

    /** Rimette una bozza. */
    suspend fun resume(d: OfficeDraft) {
        savedTop = working {
            restore(d.steps, d.position)
            if (d.saved == 0) null else d.steps.getOrNull(d.saved - 1) ?: LOST
        }
        changed()
        choice = d.chosen?.let { id -> runCatching { working { choose(id) } }.getOrNull() }
        typed = choice?.text.orEmpty()
        redrawn++
    }

    fun end() {
        ended = true
        pending?.cancel()
    }

    /** Lascia il file di partenza. Bloccante. */
    fun close() = synchronized(work) { work.close() }

    private companion object {
        // il file salvato non è fra i cambi che restano
        val LOST = Step("", false, emptyList())
    }
}
