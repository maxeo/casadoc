package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairSpan
import net.maxeo.casadoc.video.PairView
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.lookAt
import java.io.File

/** Il pezzo con due camere sotto il cursore, e il tratto [span] che le modifiche cambiano: i suoi tempi sono quelli del file. */
internal data class PairPlace(
    val index: Int, val clip: Clip, val second: SecondView,
    /** Dove ci sono tutte e due le riprese. */
    val covered: PairSpan,
    val here: PairSpan, val span: PairSpan, val look: PairLook, private val start: Long,
) {
    val whole get() = span == covered
    /** Non c'è un prima né un cambio dopo: le due durate sono la stessa. */
    val single get() = here == covered

    /** [span] coi tempi del montaggio. */
    fun shown(span: PairSpan) = start + span.start - clip.start..start + span.end - clip.start
}

/** Lo spazio delle due camere nell'editor: se è aperto, quanto dura una modifica e la disposizione che si sta provando col dito. */
@Stable
internal class PairEditing(private val session: EditorSession, private val preview: MontagePreview) {
    var open by mutableStateOf(false)
        private set
    /** Aperta la pagina «Aspetto». */
    var styling by mutableStateOf(false)

    /** Quanto durano i file, per sapere dove la seconda ripresa non c'è. */
    val lengths = mutableStateMapOf<File, Long>()

    /** Il tratto resta quello finché il cursore non si sposta, anche se la modifica unisce due viste. */
    private data class Fixed(val clip: String, val position: Long, val span: PairSpan)

    private var fixed by mutableStateOf<Fixed?>(null)
    private var from by mutableStateOf<PairPlace?>(null)

    /** Quello che si vede mentre si tocca; nel progetto entra solo lasciando. */
    var draft by mutableStateOf<PairLook?>(null)
        private set

    private var known: Triple<SecondView, PairSpan, List<PairView>>? = null

    private fun views(second: SecondView, covered: PairSpan): List<PairView> =
        known?.takeIf { it.first === second && it.second == covered }?.third
            ?: PairEdits.views(second, covered).also { known = Triple(second, covered, it) }

    /** Null se qui c'è una ripresa sola. */
    val place: PairPlace? by derivedStateOf {
        val project = session.project
        val position = session.position
        val index = Edits.clipAt(project, position)
        val clip = project.clips.getOrNull(index)
        val second = clip?.second ?: return@derivedStateOf null
        val covered = PairEdits.covered(clip, lengths[second.file] ?: 0) ?: return@derivedStateOf null
        val at = Edits.fileTime(project, index, position)
        if (at < covered.start || at >= covered.end && covered.end < clip.end) return@derivedStateOf null
        val here = PairEdits.fromHere(views(second, covered), at)
        val span = fixed?.takeIf { it.clip == clip.id && it.position == position && it.span.start >= covered.start && it.span.end <= covered.end }?.span ?: here
        PairPlace(index, clip, second, covered, here, span, second.lookAt(at.coerceAtMost(covered.end - 1)), project.starts[index])
    }

    val look get() = draft ?: place?.look

    fun enter() {
        preview.pause()
        session.clear()
        styling = false
        open = true
    }

    fun leave() {
        settle(commit = false)
        fixed = null
        styling = false
        open = false
    }

    /** Una modifica vale per tutto il pezzo, o torna a valere da qui al prossimo cambio. */
    fun spread(whole: Boolean) {
        val place = place ?: return
        fixed = Fixed(place.clip.id, session.position, if (whole) place.covered else place.here)
    }

    /** Un comando del pannello: mentre il video va lo ferma e basta. */
    fun apply(change: (SecondView, PairPlace) -> SecondView) {
        if (preview.playing) return preview.pause()
        settle(commit = true)
        val place = place ?: return
        write(place, change(place.second, place))
    }

    private fun write(place: PairPlace, second: SecondView): Boolean {
        if (second == place.second) return false
        fixed = Fixed(place.clip.id, session.position, place.span)
        session.step(Edits.second(session.project, place.index) { second })
        return true
    }

    /** Prova [to] sull'immagine, senza toccare il progetto. */
    fun attempt(to: PairLook) {
        if (preview.playing) return
        val place = from ?: place?.also { from = it } ?: return
        draft = to
        preview.attempt(place.clip.id, to)
    }

    /** Finito il gesto la prova diventa una modifica sola, o si lascia perdere. */
    fun settle(commit: Boolean) {
        val place = from ?: return
        val to = draft
        from = null
        draft = null
        val clip = session.project.clips.getOrNull(place.index)
        val same = clip?.id == place.clip.id && clip.second?.look == place.second.look && clip.second?.moves == place.second.moves
        // la prova resta sull'immagine finché l'anteprima non prende il progetto nuovo: se no si rivedrebbe per un attimo la vecchia
        if (!commit || to == null || !same || !write(place.copy(second = clip!!.second!!), PairEdits.shift(clip.second!!, place.span, place.look, to))) preview.dropAttempt()
    }

    /** Annulla prima il gesto non finito, poi l'ultima modifica. */
    fun undo() {
        if (draft != null) return settle(commit = false)
        fixed = null
        session.undo()
    }

    fun redo() {
        settle(commit = false)
        fixed = null
        session.redo()
    }
}

internal val PairLayout.both get() = this == PairLayout.INSET || this == PairLayout.HALVES
