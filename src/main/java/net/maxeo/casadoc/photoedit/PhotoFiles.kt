package net.maxeo.casadoc.photoedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.photoedit.psd.PsdTooLarge
import net.maxeo.casadoc.photoedit.psd.PsdWriter
import net.maxeo.casadoc.photoedit.xcf.XcfWriter
import net.maxeo.casadoc.photoedit.zip.KraWriter
import net.maxeo.casadoc.photoedit.zip.OraWriter
import net.maxeo.casadoc.photoedit.zip.PcraftWriter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.ExifBlock
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.PngWriter
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.retouch.StripWriter
import java.io.ByteArrayOutputStream
import android.graphics.Rect
import java.nio.IntBuffer
import net.maxeo.casadoc.retouch.PhotoPoints
import java.io.File
import java.io.OutputStream
import kotlin.math.roundToInt

/** Come si salva: [quality] da 1 a 100 per JPG e WebP, [side] il lato lungo in punti (null com'è), [place] tiene la posizione della foto. */
data class SaveChoice(val format: SaveFormat, val quality: Int = 92, val side: Int? = null, val place: Boolean = true)

/** Le foto che entrano in un'immagine a livelli e i file che ne escono. Tutto bloccante. */
object PhotoFiles {
    fun space(wide: Boolean): ColorSpace = ColorSpace.get(if (wide) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB)

    /** I punti di [photo], dritti e a grandezza vera. */
    fun bring(context: Context, photo: RetouchPhoto, store: PixelStore, wide: Boolean, progress: Progress, points: PhotoPoints? = null): PixelRef = bring(context, photo, store, space(wide), progress, points)

    private fun bring(context: Context, photo: RetouchPhoto, store: PixelStore, space: ColorSpace, progress: Progress, points: PhotoPoints?): PixelRef = store.create(photo.width, photo.height).use { w ->
        photo.pixels(context, space, object : StripWriter {
            override fun rows(pixels: IntArray, count: Int) = w.rows(pixels, count)
            override fun finish() = Unit
        }, progress, points)
        w.finish()
    }

    /** I punti di [photo] nei colori suoi, per toglierle le macchie nel ritocco veloce. */
    fun own(context: Context, photo: RetouchPhoto, store: PixelStore) = bring(context, photo, store, photo.space, Progress(), null)

    /** Una zona di [ref], ridotta [level] volte a metà, come immagine nei colori [space]. */
    fun bitmap(store: PixelStore, ref: PixelRef, area: Rect, space: ColorSpace, level: Int = 0): Bitmap {
        val b = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888, ref.clear, space)
        val pixels = store.read(ref, level, area.left, area.top, area.width(), area.height())
        if (ref.clear) RetouchPhoto.multiply(pixels)
        b.copyPixelsFromBuffer(IntBuffer.wrap(pixels))
        return b
    }

    /** La foto [ref] col ritocco veloce [r] già fatto, ma ancora da cambiare: il ritaglio è la misura dell'immagine, i colori una regolazione, il filtro un'altra. */
    fun project(ref: PixelRef, r: Retouch, wide: Boolean, photo: String, colors: String, filter: String = ""): PhotoProject {
        val g = Geometry(ref.width, ref.height, r)
        val l = r.look
        return PhotoProject(g.outWidth, g.outHeight, listOfNotNull(
            Layer(Edits.newId(), photo, Picture(ref, g.output)),
            Layer(Edits.newId(), colors, Adjust(Light(l.light, l.contrast, 0f, 0f, l.saturation, l.warmth))).takeIf { !l.plain },
            l.mood?.takeIf { l.filtered }?.let { Layer(Edits.newId(), filter, Adjust(Filter(it)), opacity = l.strength) },
        ), wide)
    }

    /** Le misure di [p] col lato lungo di [side] punti. */
    fun size(p: PhotoProject, side: Int?): Pair<Int, Int> {
        val s = if (side == null) 1.0 else side.toDouble() / maxOf(p.width, p.height)
        return (p.width * s).roundToInt().coerceAtLeast(1) to (p.height * s).roundToInt().coerceAtLeast(1)
    }

    /** Scrive [project] in [target]; [exif] sono i dati della foto di partenza. */
    fun write(project: PhotoProject, store: PixelStore, choice: SaveChoice, target: File, work: File, exif: ByteArray?, progress: Progress) {
        val p = project.copy(selection = null)
        try {
            Painter(store).use { painter ->
                val profile = if (p.wide) RetouchPhoto.profile(space(true)) else null
                val maker = "CasaDoc ${net.maxeo.casadoc.BuildConfig.VERSION_NAME}"
                val step = { done: Float -> progress.step((done * 1000).toLong(), 1000, "") }
                when (choice.format) {
                    SaveFormat.PSD, SaveFormat.PSB -> return PsdWriter(store, painter, work, choice.format == SaveFormat.PSB).write(p, target, profile, step)
                    SaveFormat.ORA -> return OraWriter(store, painter, work, profile).write(p, target, step)
                    SaveFormat.PCRAFT -> return PcraftWriter(store, painter, work, maker).write(p, target, step)
                    SaveFormat.XCF -> return XcfWriter(store, painter, work, profile).write(p, target, step)
                    SaveFormat.KRA -> return KraWriter(store, painter, work, profile, maker).write(p, target, step)
                    SaveFormat.JPG, SaveFormat.PNG, SaveFormat.WEBP -> Unit
                }
                val (w, h) = size(p, choice.side)
                val out = if (w == p.width && h == p.height) p else Edits.resize(p, w, h)
                val block = exif?.let(ExifBlock::of)?.apply {
                    orient(1)
                    resize(w, h)
                    dropThumbnail()
                    if (!choice.place) dropPlace()
                }
                target.outputStream().buffered(1 shl 16).use { finished(out, painter, choice, it, block, profile, progress) }
            }
        } catch (e: PsdTooLarge) {
            throw FileProblem(UiText(R.string.photoedit_psd_too_large))
        } catch (e: OutOfMemoryError) {
            throw FileProblem(RetouchPhoto.TOO_LARGE)
        }
    }

    private fun finished(p: PhotoProject, painter: Painter, choice: SaveChoice, out: OutputStream, exif: ExifBlock?, profile: ByteArray?, progress: Progress) {
        if (choice.format == SaveFormat.WEBP) {
            // Android lo sa scrivere solo da un'immagine tutta in memoria
            if (maxOf(p.width, p.height) > WEBP) throw FileProblem(UiText(R.string.photoedit_webp_too_large))
            val b = painter.small(p, maxOf(p.width, p.height))
            try {
                @Suppress("DEPRECATION")
                b.compress(if (Build.VERSION.SDK_INT < 30) Bitmap.CompressFormat.WEBP else if (choice.quality == 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY, choice.quality, out)
            } finally {
                b.recycle()
            }
            return
        }
        val clear = choice.format == SaveFormat.PNG && clear(p)
        val writer = if (choice.format == SaveFormat.JPG) JpegWriter(out, p.width, p.height, exif, profile, choice.quality) else PngWriter(out, p.width, p.height, clear, exif, profile)
        painter.strips(p, if (clear) null else WHITE) { pixels, count, top ->
            progress.step(top.toLong(), p.height.toLong(), "")
            writer.rows(pixels, count)
        }
        writer.finish()
    }

    /** Può restare qualche punto trasparente: solo una foto intera e opaca in fondo dice di no. */
    fun clear(p: PhotoProject): Boolean = p.layers.none { l ->
        val c = l.content as? Picture ?: return@none false
        l.visible && l.cover == 1f && l.mask == null && l.blend == Blend.NORMAL && !c.pixels.clear && c.place.b == 0.0 && c.place.d == 0.0 &&
            c.place.around(c.pixels.box).let { it.left <= 0.001 && it.top <= 0.001 && it.right >= p.width - 0.001 && it.bottom >= p.height - 0.001 }
    }

    /** Quanto peserà all'incirca il file finito: si comprimono dei pezzi presi qua e là. */
    fun estimate(p: PhotoProject, store: PixelStore, choice: SaveChoice): Long = Painter(store).use { painter ->
        val (w, h) = size(p, choice.side)
        val whole = if (w == p.width && h == p.height) p else Edits.resize(p, w, h)
        val side = minOf(256, w, h)
        var bytes = 0L
        val header = weigh(whole.copy(layers = emptyList(), width = 8, height = 8), painter, choice)
        val spots = if (w <= side * 2 && h <= side * 2) listOf(0.5 to 0.5) else listOf(0.1 to 0.1, 0.9 to 0.1, 0.5 to 0.5, 0.3 to 0.7, 0.9 to 0.9, 0.1 to 0.6, 0.7 to 0.35)
        for ((x, y) in spots) bytes += (weigh(Edits.canvas(whole, side, side, Affine.move(-((w - side) * x).roundToInt().toDouble(), -((h - side) * y).roundToInt().toDouble())), painter, choice) - header).coerceAtLeast(1)
        header + bytes * (w.toLong() * h) / (side.toLong() * side * spots.size)
    }

    private fun weigh(p: PhotoProject, painter: Painter, choice: SaveChoice) = ByteArrayOutputStream().also { finished(p, painter, choice, it, null, null, Progress()) }.size().toLong()

    private const val WHITE = 0xffffff
    private const val WEBP = 16_383
}
