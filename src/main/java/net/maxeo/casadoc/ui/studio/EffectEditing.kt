package net.maxeo.casadoc.ui.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.EffectShapes
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.lookAt

/** Lo spazio degli effetti nell'editor: il tratto su cui lavora, l'effetto di cui si vedono i cursori e quello che si sta provando. */
@Stable
internal class EffectEditing(private val session: EditorSession, private val preview: MontagePreview) {
    /** Il tratto del montaggio; null se lo spazio è chiuso. */
    var target by mutableStateOf<LongRange?>(null)
        private set
    val open get() = target != null

    var current by mutableStateOf<EffectKind?>(null)
        private set

    private var draft by mutableStateOf<Effect?>(null)

    /** Il progetto da cui è partita la prova: se intanto cambia, la prova non vale più. */
    private var from: VideoProject? = null

    fun enter(run: Edits.EffectRun?, seek: (Long) -> Unit) {
        val span = run?.let { it.start..it.end } ?: session.target
        if (span.isEmpty() || span.first == span.last) return
        preview.pause()
        session.clear()
        target = span
        current = run?.kind
        // da fuori dal tratto non si vedrebbe che cosa cambia
        val inside = session.position.coerceIn(span.first, maxOf(span.first, span.last - 100_000))
        if (inside != session.position) seek(inside)
    }

    fun leave() {
        settle(commit = false)
        target = null
        current = null
    }

    /** Com'è [kind] in tutto il tratto, con la prova in corso; null se non c'è, o non dappertutto uguale. */
    fun at(kind: EffectKind): Effect? {
        val span = target ?: return null
        return draft?.takeIf { it.kind == kind } ?: Edits.effectOver(session.project, span.first, span.last, kind)
    }

    /** Se c'è già se ne vedono i cursori; se no si aggiunge, com'è [first]. */
    fun choose(kind: EffectKind, first: Effect = EffectShapes.first(kind)) {
        val span = target ?: return
        settle(commit = true)
        if (at(kind) == null) session.step(Edits.choose(session.project, span.first, span.last, first))
        current = kind
    }

    /** Fa vedere [to] sul video, senza toccare il progetto. */
    fun attempt(to: Effect) {
        val span = target ?: return
        val base = from ?: session.project.also { from = it }
        draft = to
        preview.attempt(Edits.effect(base, span.first, span.last, to).clips.associate { it.id to it.effects })
    }

    /** Finito il gesto la prova diventa una modifica sola, o si lascia perdere. */
    fun settle(commit: Boolean) {
        val span = target ?: return
        val to = draft ?: return
        val base = from
        draft = null
        from = null
        val next = Edits.effect(session.project, span.first, span.last, to)
        // la prova resta sul video finché l'anteprima non prende il progetto nuovo
        if (commit && base?.clips == session.project.clips && next != session.project) session.step(next) else preview.dropAttempt()
    }

    fun remove() {
        val span = target ?: return
        val kind = current ?: return
        settle(commit = false)
        session.step(Edits.removeEffect(session.project, span.first, span.last, kind))
        current = null
    }

    /** Annulla prima il gesto non finito, poi l'ultima modifica. */
    fun undo() {
        if (draft != null) return settle(commit = false)
        session.undo()
        stay()
    }

    fun redo() {
        settle(commit = false)
        session.redo()
        stay()
    }

    /** Tornando indietro il video può essere più corto: il tratto resta al suo interno, o non c'è più. */
    private fun stay() {
        val span = target ?: return
        val end = minOf(span.last, session.project.length)
        if (end - span.first < Edits.SHORTEST) leave() else target = span.first..end
    }
}

/** La ripresa nel riquadro sopra l'altra in un pezzo, e il suo fotogramma: è l'unica a cui si può togliere un colore. */
internal object KeyedShot {
    private const val SIDE = 640

    /** L'indice della ripresa che sta sopra all'istante [at] del file del pezzo; null se nessuna. */
    fun index(clip: Clip, at: Long): Int? = clip.second?.lookAt(at)?.let { look -> listOf(0, 1).find(look::inset) }

    /** Il fotogramma della ripresa [index], nella forma [aspect] del montaggio con le bande nere. Bloccante. */
    fun frame(sources: Sources, clip: Clip, at: Long, index: Int, aspect: Float, side: Int = SIDE): Bitmap? {
        val w = if (aspect >= 1) side else (side * aspect).toInt().coerceAtLeast(1)
        val h = if (aspect >= 1) (side / aspect).toInt().coerceAtLeast(1) else side
        val second = clip.second
        if (index == 0 || second == null) return Sources.frame(clip.file, at, w, h)
        val span = SecondSpan.of(clip, sources.length(second.file)) ?: return null
        return Sources.frame(second.file, (at + second.offset).coerceIn(span.from, maxOf(span.from, span.to - 1)), w, h)
    }

    /** Il colore sotto [point], da 0 a 1 sul video; null se lì il riquadro non c'è. Bloccante. */
    fun colorAt(sources: Sources, clip: Clip, at: Long, aspect: Float, point: PairPoint): Int? {
        val index = index(clip, at) ?: return null
        val look = clip.second!!.lookAt(at)
        val geometry = PairGeometry(aspect)
        val rect = geometry.slot(look, index)?.takeIf { point in it } ?: return null
        val file = if (index == 0) clip.file else clip.second.file
        val part = geometry.crop(rect, sources.aspect(file) ?: aspect, look.framing(index), framed = false, fill = false)
        val image = frame(sources, clip, at, index, aspect) ?: return null
        return mean(image, part.left + part.width * (point.x - rect.left) / rect.width, part.top + part.height * (point.y - rect.top) / rect.height)
    }

    /** Il colore dello sfondo, da cui si comincia: quello in alto ai lati, dove di solito non c'è nessuno; null se non è abbastanza vivo. */
    fun background(image: Bitmap, picture: Float): Int? {
        val part = EffectShapes.part(picture, image.width.toFloat() / image.height)
        val colors = listOf(.08f, .92f).map { mean(image, part[0] + (part[2] - part[0]) * it, part[1] + (part[3] - part[1]) * .1f) }
        val hsv = FloatArray(3)
        return colors.firstOrNull {
            Color.colorToHSV(it, hsv)
            hsv[1] > .45f && hsv[2] > .2f && hsv[0] in 70f..260f
        }?.and(0xFFFFFF)
    }

    /** La media di pochi punti attorno: uno solo può essere rumore. */
    private fun mean(image: Bitmap, x: Float, y: Float): Int {
        val cx = (x * image.width).toInt().coerceIn(0, image.width - 1)
        val cy = (y * image.height).toInt().coerceIn(0, image.height - 1)
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (py in maxOf(0, cy - 2)..minOf(image.height - 1, cy + 2)) for (px in maxOf(0, cx - 2)..minOf(image.width - 1, cx + 2)) {
            val c = image.getPixel(px, py)
            r += Color.red(c)
            g += Color.green(c)
            b += Color.blue(c)
            n++
        }
        return (r / n shl 16) or (g / n shl 8) or (b / n)
    }
}
