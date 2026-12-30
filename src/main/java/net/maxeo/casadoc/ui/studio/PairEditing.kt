package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairSpan
import net.maxeo.casadoc.video.PairTrack
import net.maxeo.casadoc.video.PairView
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.lookAt
import java.io.File

/**
 * Le due riprese sotto il cursore, [first] e [other], e il tratto [span] che le modifiche cambiano. [track] è la seconda di una ripresa a due camere
 * o un pezzo di un'altra traccia, con [id] il pezzo a cui appartiene: i tempi sono quelli del file di [piece], che comincia a [from] nel montaggio.
 */
internal data class PairPlace(
    val id: String, val first: File, val other: File, val track: PairTrack,
    /** Dove ci sono tutte e due le riprese. */
    val covered: PairSpan,
    val here: PairSpan, val span: PairSpan, val look: PairLook, private val piece: FileSpan, private val from: Long,
    /** Le tracce, 0 la A: quella che si vede subito sotto, e la sua. */
    val lower: Int, val upper: Int,
    /** Quello che c'è sotto è già tutto un fotogramma: altre tracce, o un'inquadratura. */
    val composed: Boolean,
    val firstPose: Pose = Pose(), val otherPose: Pose = Pose(),
) {
    /** La traccia della ripresa [index]: 0 quella di sotto, 1 quella sopra. */
    fun shot(index: Int) = if (index == 0) lower else upper

    val whole get() = span == covered
    /** Non c'è un prima né un cambio dopo: le due durate sono la stessa. */
    val single get() = here == covered

    /** [span] coi tempi del montaggio. */
    fun shown(span: PairSpan) = from + piece.elapsedAt(span.start)..from + piece.elapsedAt(span.end)

    /** È un pezzo di una traccia sopra la A. */
    val free get() = track is Overlay
}

/** La ripresa che sta sopra nel pezzo [id], di A o di B; null se non c'è più. */
private fun VideoProject.track(id: String): PairTrack? = OverlayEdits.find(this, id) ?: clips.find { it.id == id }?.second

private fun VideoProject.with(id: String, track: PairTrack): VideoProject =
    if (track is Overlay) OverlayEdits.change(this, id) { it.with(track.look, track.moves) }
    else Edits.second(this, clips.indexOfFirst { it.id == id }) { it.with(track.look, track.moves) }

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

    private var known: Triple<PairTrack, PairSpan, List<PairView>>? = null

    private fun views(second: PairTrack, covered: PairSpan): List<PairView> =
        known?.takeIf { it.first === second && it.second == covered }?.third
            ?: PairEdits.views(second, covered).also { known = Triple(second, covered, it) }

    /** La traccia su cui si lavora: resta quella finché sotto il cursore c'è un suo pezzo. Null: quella più in alto. */
    private var chosen by mutableStateOf<Int?>(null)

    /** Null se qui c'è una ripresa sola. */
    val place: PairPlace? by derivedStateOf {
        val project = session.project
        val position = session.position
        val index = Edits.clipAt(project, position)
        val clip = project.clips.getOrNull(index) ?: return@derivedStateOf null
        val at = minOf(position, project.length - 1)
        val pair = clip.second
        val over = chosen?.let { OverlayEdits.at(project, at, it) } ?: OverlayEdits.at(project, at).takeIf { pair == null || chosen != Tracks.SECOND }
        if (over != null) {
            val lower = Tracks.below(project, over.track, at)?.track ?: if (pair != null && over.track > Tracks.SECOND && !project.hiddenSecond) Tracks.SECOND else 0
            // quello che avanza oltre la fine di A non si vede
            return@derivedStateOf place(over.id, clip.file, over.file, over, PairSpan(over.start, minOf(over.end, over.fileAt(project.length - over.at))), over, over.at, position)
                .copy(lower = lower, upper = over.track, composed = clip.framing != null || project.fill || !Tracks.restsOnFirst(project, over),
                    firstPose = clip.pose, otherPose = over.pose)
        }
        val second = pair ?: return@derivedStateOf null
        val covered = PairEdits.covered(clip, lengths[second.file] ?: 0) ?: return@derivedStateOf null
        val time = Edits.fileTime(project, index, position)
        if (time < covered.start || time >= covered.end && covered.end < clip.end) return@derivedStateOf null
        place(clip.id, clip.file, second.file, second, covered, clip, project.starts[index], position).copy(firstPose = clip.pose, otherPose = second.pose ?: clip.pose)
    }

    private fun place(id: String, first: File, other: File, track: PairTrack, covered: PairSpan, piece: FileSpan, from: Long, position: Long): PairPlace {
        val at = piece.fileAt(position - from).coerceIn(covered.start, covered.end)
        val here = PairEdits.fromHere(views(track, covered), at)
        val span = fixed?.takeIf { it.clip == id && it.position == position && it.span.start >= covered.start && it.span.end <= covered.end }?.span ?: here
        return PairPlace(id, first, other, track, covered, here, span, track.lookAt(at.coerceAtMost(covered.end - 1)), piece, from, 0, Tracks.SECOND, false)
    }

    val look get() = draft ?: place?.look

    /** Sulla traccia [track], o su quella più in alto. */
    fun enter(track: Int? = null) {
        preview.pause()
        chosen = track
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
        fixed = Fixed(place.id, session.position, if (whole) place.covered else place.here)
    }

    /** Un comando del pannello: mentre il video va lo ferma e basta. */
    fun apply(change: (PairTrack, PairPlace) -> PairTrack) {
        if (preview.playing) return preview.pause()
        settle(commit = true)
        val place = place ?: return
        write(place, change(place.track, place))
    }

    private fun write(place: PairPlace, track: PairTrack): Boolean {
        if (track == place.track) return false
        fixed = Fixed(place.id, session.position, place.span)
        session.step(session.project.with(place.id, track))
        return true
    }

    /** Prova [to] sull'immagine, senza toccare il progetto. */
    fun attempt(to: PairLook) {
        if (preview.playing) return
        val place = from ?: place?.also { from = it } ?: return
        draft = to
        preview.attempt(place.id, to)
    }

    /** Finito il gesto la prova diventa una modifica sola, o si lascia perdere. */
    fun settle(commit: Boolean) {
        val place = from ?: return
        val to = draft
        from = null
        draft = null
        val track = session.project.track(place.id)?.takeIf { it.look == place.track.look && it.moves == place.track.moves }
        // la prova resta sull'immagine finché l'anteprima non prende il progetto nuovo: se no si rivedrebbe per un attimo la vecchia
        if (!commit || to == null || track == null || !write(place.copy(track = track), PairEdits.shift(track, place.span, place.look, to))) preview.dropAttempt()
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
