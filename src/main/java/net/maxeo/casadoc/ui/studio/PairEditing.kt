package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairTrack
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.lookAt
import java.io.File
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.PLACE
import net.maxeo.casadoc.studio.VideoCommands.WAS
import net.maxeo.casadoc.studio.VideoCommands.LOOK
import net.maxeo.casadoc.studio.VideoOrder
import net.maxeo.casadoc.video.pair
import net.maxeo.casadoc.studio.VideoCommands

/**
 * Le due riprese sotto il cursore, [first] e [other]. [track] è la seconda di una ripresa a due camere o un pezzo di un'altra traccia, con [id] il pezzo a cui
 * appartiene: i tempi sono quelli del file di [piece], che comincia a [from] nel montaggio.
 */
internal data class PairPlace(
    val id: String, val first: File, val other: File, val track: PairTrack, val look: PairLook, private val piece: FileSpan, private val from: Long, private val position: Long,
    /** Le tracce, 0 la A: quella che si vede subito sotto, e la sua. */
    val lower: Int, val upper: Int,
    /** Quello che c'è sotto è già tutto un fotogramma: altre tracce, o un'inquadratura. */
    val composed: Boolean,
    val firstPose: Pose = Pose(), val otherPose: Pose = Pose(),
    /** Si è scelto «Da qui in poi». */
    private val asked: Boolean = false,
) {
    /** La traccia della ripresa [index]: 0 quella di sotto, 1 quella sopra. */
    fun shot(index: Int) = if (index == 0) lower else upper

    /** Perché qui il pezzo non si può dividere; null se si può. */
    val undivided: Int?
        get() {
            val before = position - from
            return if (before < 1_000) R.string.pair_onward_start else if (before < Edits.SHORTEST || piece.length - before < Edits.SHORTEST) R.string.pair_onward_short else null
        }

    /** L'istante da cui vale una modifica, che divide lì il pezzo; null se vale per tutto il pezzo. */
    val at get() = position.takeIf { asked && undivided == null }

    /** Il tratto che una modifica cambia, coi tempi del montaggio. */
    val lit get() = (at ?: from)..from + piece.length

    /** Tutto il pezzo nel montaggio. */
    val whole get() = from..from + piece.length

    /** L'aspetto all'istante [at] del montaggio; null se il pezzo lì non c'è. */
    fun lookAt(at: Long) = if (at < from || at >= from + piece.length) null else track.lookAt(piece.fileAt(at - from).coerceIn(piece.start, piece.end - 1))

    /** Dentro il pezzo l'aspetto cambia, come nei montaggi di prima. */
    fun changes() = PairEdits.changes(track, piece).isNotEmpty()

    /** È un pezzo di una traccia sopra la A. */
    val free get() = track is Overlay
}

/** Lo spazio delle due camere nell'editor: se è aperto, se una modifica vale da qui in poi e la disposizione che si sta provando col dito. */
@Stable
internal class PairEditing(private val session: EditorSession, private val preview: MontagePreview) {
    var open by mutableStateOf(false)
        private set
    /** Aperta la pagina «Aspetto». */
    var styling by mutableStateOf(false)

    /** Quanto durano i file, per sapere dove la seconda ripresa non c'è. */
    val lengths = mutableStateMapOf<File, Long>()

    /** Il pezzo su cui si è scelto «Da qui in poi»: su un altro si riparte da tutto il pezzo. */
    private var onward by mutableStateOf<String?>(null)

    private var from by mutableStateOf<PairPlace?>(null)

    /** Quello che si vede mentre si tocca; nel progetto entra solo lasciando. */
    var draft by mutableStateOf<PairLook?>(null)
        private set

    /** La traccia su cui si lavora: resta quella finché sotto il cursore c'è un suo pezzo. Null: quella più in alto. */
    private var chosen by mutableStateOf<Int?>(null)

    /** Null se qui c'è una ripresa sola, o se fuori dal suo spazio non è scelta nessuna. */
    val place: PairPlace? by derivedStateOf {
        val project = session.project
        val position = session.position
        val index = Edits.clipAt(project, position)
        val clip = project.clips.getOrNull(index) ?: return@derivedStateOf null
        val at = minOf(position, project.length - 1)
        val pair = clip.second
        // fuori dal suo spazio conta il pezzo scelto, se è sotto il cursore
        val over = if (!open) OverlayEdits.find(project, session.selectedOver)?.takeIf { at >= it.at && at < it.until }
            else chosen?.let { OverlayEdits.at(project, at, it) } ?: OverlayEdits.at(project, at).takeIf { pair == null || chosen != Tracks.SECOND }
        if (over == null && !open && session.selected != index) return@derivedStateOf null
        if (over != null) {
            val lower = Tracks.below(project, over.track, at)?.track ?: if (pair != null && over.track > Tracks.SECOND && !project.hiddenSecond) Tracks.SECOND else 0
            // quello che avanza oltre la fine di A non si vede
            return@derivedStateOf place(over.id, clip.file, over.file, over, over, over.at, at)
                .copy(lower = lower, upper = over.track, composed = clip.framing != null || project.fill || !Tracks.restsOnFirst(project, over),
                    firstPose = clip.pose, otherPose = over.pose)
        }
        val second = pair ?: return@derivedStateOf null
        val covered = PairEdits.covered(clip, lengths[second.file] ?: 0) ?: return@derivedStateOf null
        val time = Edits.fileTime(project, index, position)
        if (time < covered.start || time >= covered.end && covered.end < clip.end) return@derivedStateOf null
        place(clip.id, clip.file, second.file, second, clip, project.starts[index], at).copy(firstPose = clip.pose, otherPose = second.pose ?: clip.pose)
    }

    private fun place(id: String, first: File, other: File, track: PairTrack, piece: FileSpan, from: Long, position: Long) =
        PairPlace(id, first, other, track, track.lookAt(piece.fileAt(position - from).coerceIn(piece.start, piece.end - 1)), piece, from, position, 0, Tracks.SECOND, false, asked = onward == id)

    val look get() = draft ?: place?.look

    /** Sulla traccia [track], o su quella più in alto. */
    fun enter(track: Int? = null) {
        preview.pause()
        chosen = track
        session.clear()
        styling = false
        onward = null
        open = true
    }

    fun leave() {
        settle(commit = false)
        onward = null
        styling = false
        // il pezzo su cui si lavorava resta scelto
        val place = place
        open = false
        if (place != null) pick(place.id)
    }

    /** Una modifica vale da qui in poi, e divide il pezzo, o per tutto il pezzo. */
    fun spread(onward: Boolean) { this.onward = if (onward) place?.id else null }

    /** Sceglie il pezzo [id], di A o di un'altra traccia, nella striscia e sull'immagine. */
    fun pick(id: String) {
        settle(commit = false)
        onward = null
        session.clear()
        if (OverlayEdits.find(session.project, id) != null) session.selectedOver = id else session.selected = session.project.clips.indexOfFirst { it.id == id }
    }

    /** Un comando del pannello: mentre il video va lo ferma e basta. */
    fun apply(order: (PairPlace) -> VideoOrder) {
        if (preview.playing) return preview.pause()
        settle(commit = true)
        val place = place ?: return
        write(order(place))
    }

    private fun write(order: VideoOrder): Boolean {
        val before = session.project
        if (!session.run(order) || session.project == before) return false
        // diviso il pezzo, sotto il cursore c'è la parte nuova: il resto vale per tutta lei
        onward = null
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
        val track = session.project.pair(place.id)?.takeIf { it.look == place.track.look && it.moves == place.track.moves }
        // la prova resta sull'immagine finché l'anteprima non prende il progetto nuovo: se no si rivedrebbe per un attimo la vecchia
        if (!commit || to == null || track == null || !write(VideoCommands.look(PIECE of place.id, PLACE of place.at, WAS of place.look, LOOK of to))) preview.dropAttempt()
    }

    /** Annulla prima il gesto non finito, poi l'ultima modifica. */
    fun undo() {
        if (draft != null) return settle(commit = false)
        session.undo()
    }

    fun redo() {
        settle(commit = false)
        session.redo()
    }
}

internal val PairLayout.both get() = this == PairLayout.INSET || this == PairLayout.HALVES
