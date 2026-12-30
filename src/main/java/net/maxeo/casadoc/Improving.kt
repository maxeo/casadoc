package net.maxeo.casadoc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.AutoLight
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.matrix
import net.maxeo.casadoc.studio.AutoFrames
import net.maxeo.casadoc.video.AutoGrade
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.Edits as VideoEdits

/** «Migliora», nell'editor di foto, nel ritocco e nel montaggio. Si guarda una copia piccola, lontano dal thread dello schermo. */
class Improving(private val model: AppViewModel) {
    private var job: Job? = null

    /** Nell'editor avanzato: un livello di luce in cima, o agganciato a [only]. */
    fun photo(s: PhotoSession, only: Layer? = null) = once {
        val before = s.project
        before.all.firstOrNull { it.visible && it.opacity > 0 && (it.adjustment as? Light)?.let(AutoLight::toned) == true }?.let {
            s.selected = it.id
            return@once say(R.string.improve_already)
        }
        val light = model.waiting(UiText(R.string.improve_looking)) { AutoLight.of(pixels(Painter(s.store).use { it.small(before, AutoLight.SIDE) })) }
        // intanto si è chiusa o cambiata: quello che si è visto non vale più
        if (model.photoEditor.session !== s || s.project != before) return@once
        if (light == null) say(R.string.improve_good) else add(s, light, only)
    }

    /** Dal ritocco veloce, che non ha ombre e luci: si continua nell'editor avanzato, ma solo se c'è qualcosa da fare. */
    fun retouch(e: PhotoEditing) = once {
        val now = e.now
        if (now.look.light != 0f || now.look.contrast != 0f) return@once say(R.string.improve_already)
        val light = model.waiting(UiText(R.string.improve_looking)) { AutoLight.of(pixels(cut(e, now))) }
        if (model.retouching.photo !== e || e.now != now) return@once
        if (light == null) say(R.string.improve_good) else model.photoEditor.open(e) { add(it, light, null) }
    }

    /** Il pezzo [id] del montaggio; [show] apre i suoi cursori, sul tratto che occupa. */
    fun video(s: EditorSession, id: String, show: (VideoEdits.EffectRun) -> Unit) = once {
        val before = s.project
        val piece = piece(before, id) ?: return@once
        if (AutoGrade.toned(piece.effects)) {
            show(piece.run)
            return@once say(R.string.improve_already)
        }
        val light = model.waiting(UiText(R.string.improve_looking)) { AutoLight.of(AutoFrames.tones(piece.file, piece.still, piece.start, piece.end, piece.effects)) }
        if (model.videoEditor.session !== s || piece(s.project, id) != piece) return@once
        if (light == null) return@once say(R.string.improve_good)
        val effects = AutoGrade.improved(piece.effects, piece.start, piece.end, light)
        s.step(s.project.copy(
            clips = s.project.clips.map { if (it.id == id) it.copy(effects = effects) else it },
            overlays = s.project.overlays.map { if (it.id == id) it.copy(effects = effects) else it },
        ))
        piece(s.project, id)?.let { show(it.run) }
    }

    private data class Piece(val file: java.io.File, val still: Boolean, val start: Long, val end: Long, val effects: List<Effect>, val run: VideoEdits.EffectRun)

    private fun piece(p: VideoProject, id: String): Piece? {
        val i = p.clips.indexOfFirst { it.id == id }
        if (i >= 0) return p.clips[i].let { c -> Piece(c.file, c.still, c.start, c.end, c.effects, VideoEdits.EffectRun(EffectKind.GRADE, p.starts[i], p.starts[i] + c.length)) }
        val o = OverlayEdits.find(p, id) ?: return null
        return Piece(o.file, o.still, o.start, o.end, o.effects, VideoEdits.EffectRun(EffectKind.GRADE, o.at, minOf(o.until, p.length), over = id))
    }

    private fun add(s: PhotoSession, light: Light, only: Layer?) {
        val p = s.project
        val l = Layer(Edits.newId(), tr(R.string.improve), Adjust(light), clipped = only != null, mask = p.selection)
        s.step(Edits.add(p, l, (only ?: p.layers.last()).id))
        s.selected = l.id
        s.tool = PhotoTool.ADJUST
    }

    /** La foto com'è nel ritocco, col suo ritaglio, in piccolo. */
    private fun cut(e: PhotoEditing, r: Retouch): Bitmap {
        val colored = e.colors(r).make(r.look)
        val g = Geometry(e.photo.width, e.photo.height, r)
        val s = minOf(1f, AutoLight.SIDE.toFloat() / maxOf(g.outWidth, g.outHeight))
        val out = Bitmap.createBitmap((g.outWidth * s).toInt().coerceAtLeast(1), (g.outHeight * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val matrix = Matrix().apply {
            postScale(e.photo.width.toFloat() / colored.width, e.photo.height.toFloat() / colored.height)
            postConcat(g.output.matrix())
            postScale(s, s)
        }
        Canvas(out).drawBitmap(colored, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun say(message: Int) = model.say(UiText(message))

    /** Un tocco alla volta; se non riesce lo si dice. */
    private fun once(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = model.task {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                say(R.string.improve_failed)
            } catch (e: OutOfMemoryError) {
                say(R.string.improve_failed)
            }
        }
    }
}
