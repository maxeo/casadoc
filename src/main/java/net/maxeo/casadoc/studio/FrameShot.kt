package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.FramePatch
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PatchDiff
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.ZoneTimes
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/**
 * Un fotogramma di una ripresa che va nell'editor di foto e ne torna. Esce già con le zone nascoste coperte, e ne torna solo quello che è cambiato: di quello che
 * coprono non resta niente in nessun file.
 */
internal object FrameShot {
    /** Il fotogramma che comincia ad [at] nel file, dritto come nel montaggio: com'era prima del ritocco, e come si vede nell'editor. */
    class Open(val at: Long, val before: Bitmap, val shown: Bitmap)

    /** Quello che si vede del pezzo [piece] all'istante [time] del suo file; con [old] si riapre quel ritocco, sopra quelli fatti prima. Null se non si legge. Bloccante. */
    fun open(context: Context, sources: Sources, piece: PatchEdits.Piece, time: Long, old: FramePatch?): Open? {
        val raw = FreezeShot.read(context, sources, piece.file, time) ?: return null
        val at = sources.frameAt(piece.file, time)
        val seen = at.coerceAtLeast(piece.span.start)
        val (from, until) = piece.span.start to piece.span.end
        val picture = Sources.posed(raw, piece.pose)
        val below = PatchPictures.draw(picture, PatchEdits.shown(if (old == null) piece.patches else piece.patches.takeWhile { it.id != old.id }, piece.zones, seen, from, until), piece.pose, null)
        val near = if (piece.zones.isEmpty()) null else Sources.near(piece.file, at)
        fun covered(b: Bitmap) = if (near == null) b else ZonePictures.cover(b, ZoneTimes.around(piece.zones, seen, near.first, near.last, from, until), b.width.toFloat() / b.height)
        val before = covered(below)
        if (old == null) return Open(at, before, before)
        // anche se adesso vale per altri fotogrammi
        val now = PatchEdits.shown(listOf(old.copy(start = seen, end = seen + PatchEdits.SHORTEST)), piece.zones, seen, from, until)
        return Open(at, before, if (now.isEmpty()) before else covered(PatchPictures.draw(below, now, piece.pose, null)))
    }

    /**
     * La foto [file] di un pezzo da [from] a [until], girato come [pose], con le [zones] coperte in ogni posto dove passano; dritta com'è nel file e non oltre il 4K, come il
     * video. Ritagliandola quello che c'è sotto si sposterebbe, e la zona no: coperto già dentro l'immagine, non si scopre più. Null se non si legge. Bloccante.
     */
    fun photo(sources: Sources, file: File, pose: Pose, zones: List<HiddenZone>, from: Long, until: Long): Bitmap? {
        val (fw, fh) = sources.info(file)?.shown ?: return null
        val scale = (PhotoEdits.side(fw, fh) ?: maxOf(fw, fh)).toFloat() / maxOf(fw, fh)
        val (w, h) = (fw * scale).roundToInt().coerceAtLeast(1) to (fh * scale).roundToInt().coerceAtLeast(1)
        val b = Sources.posed(Sources.frame(file, 0, w, h) ?: return null, pose)
        // ferma la foto, può muoversi la zona: conta tutta la strada, anche quella che adesso è fuori dal tratto
        val places = zones.flatMap { z -> (z.keys.map { it.at } + from + until).let { t -> (0..PLACES).map { t.min() + (t.max() - t.min()) * it / PLACES } + z.keys.map { it.at } }.map(z::at) }.distinct()
        return PatchPictures.unposed(ZonePictures.cover(b, places, b.width.toFloat() / b.height), pose)
    }

    /** Fra un posto e l'altro di una zona che si muove. */
    private const val PLACES = 24

    /** [b], il fotogramma [frame] com'è nel file, coi ritocchi che ci si vedono. */
    fun retouched(b: Bitmap, piece: PatchEdits.Piece, frame: Long): Bitmap {
        val now = PatchEdits.shown(piece.patches, piece.zones, frame.coerceAtLeast(piece.span.start), piece.span.start, piece.span.end)
        return if (now.isEmpty()) b else PatchPictures.unposed(PatchPictures.draw(Sources.posed(b, piece.pose), now, piece.pose, null), piece.pose)
    }

    /** [picture] è trasparente dove non è cambiato niente, e girata com'è nel file. */
    class Changed(val picture: Bitmap, val whole: Boolean)

    /** Quello che è cambiato da [before] a [after]; null se niente. Bloccante. */
    fun changed(before: File, after: File, pose: Pose, step: (Float) -> Unit = {}): Changed? {
        val a = read(before)
        val b = read(after)
        val (w, h) = a.width to a.height
        if (b.width != w || b.height != h) throw FileProblem(UiText(R.string.video_frame_size))
        val diff = PatchDiff(w, h)
        diff.compare({ y, row -> a.getPixels(row, 0, w, 0, y, w, 1) }, { y, row -> b.getPixels(row, 0, w, 0, y, w, 1) })
        step(.5f)
        if (diff.share == 0f) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rows = Array(3) { IntArray(w) }
        for (y in 0 until h) {
            a.getPixels(rows[0], 0, w, 0, y, w, 1)
            b.getPixels(rows[1], 0, w, 0, y, w, 1)
            diff.row(y, rows[0], rows[1], rows[2])
            out.setPixels(rows[2], 0, w, 0, y, w, 1)
        }
        a.recycle()
        b.recycle()
        step(1f)
        return Changed(PatchPictures.unposed(out, pose), diff.share > PatchDiff.WHOLE)
    }

    private fun read(f: File) = BitmapFactory.decodeFile(f.path) ?: throw IOException("frame")

    /** Senza perdite. La cartella può non esserci ancora: è quella di una bozza che comincia da qui. */
    fun write(b: Bitmap, to: File) {
        to.parentFile?.mkdirs()
        to.outputStream().use { if (!b.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("frame") }
    }
}
