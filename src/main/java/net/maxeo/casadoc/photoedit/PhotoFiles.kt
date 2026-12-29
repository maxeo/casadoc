package net.maxeo.casadoc.photoedit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.export.ExportChoice
import net.maxeo.casadoc.export.ExportFailed
import net.maxeo.casadoc.export.ExportFormat
import net.maxeo.casadoc.export.Exporter
import net.maxeo.casadoc.export.FormatOptions
import net.maxeo.casadoc.export.bestQuality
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
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.retouch.StripWriter
import android.graphics.Rect
import java.nio.IntBuffer
import net.maxeo.casadoc.retouch.PhotoPoints
import java.io.File
import kotlin.math.roundToInt

/** Come si salva: [quality] da 1 a 100 per JPG e WebP, [side] il lato lungo in punti (null com'è), [place] tiene la posizione della foto. */
data class SaveChoice(
    val format: SaveFormat, val quality: Int = 92, val side: Int? = null, val place: Boolean = true,
    /** Un'immagine finita con tutte le sue scelte: vince sul resto. */
    val picture: ExportChoice.Flat? = null,
    /** Il nome scelto per il file nuovo; null quello proposto. */
    val name: String? = null,
    /** I punti per pollice da scrivere in un file a livelli. */
    val dpi: Int? = null,
) {
    val layers get() = picture == null && format.layers
    val extension get() = picture?.format?.extension ?: format.extension
    val mime get() = picture?.format?.mime ?: format.mime
}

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
        val p = project.copy(selection = null).let { p -> choice.dpi?.let { p.copy(density = it.toFloat()) } ?: p }
        val step = { done: Float -> progress.step((done * 1000).toLong(), 1000, "") }
        try {
            if (!choice.layers) return finished(p, store, choice.picture ?: plain(p, choice), target, work, exif, step)
            Painter(store).use { painter ->
                val profile = if (p.wide) RetouchPhoto.profile(space(true)) else null
                val maker = "CasaDoc ${net.maxeo.casadoc.BuildConfig.VERSION_NAME}"
                when (choice.format) {
                    SaveFormat.PSD, SaveFormat.PSB -> PsdWriter(store, painter, work, choice.format == SaveFormat.PSB).write(p, target, profile, step)
                    SaveFormat.ORA -> OraWriter(store, painter, work, profile).write(p, target, step)
                    SaveFormat.PCRAFT -> PcraftWriter(store, painter, work, maker).write(p, target, step)
                    SaveFormat.XCF -> XcfWriter(store, painter, work, profile).write(p, target, step)
                    SaveFormat.KRA -> KraWriter(store, painter, work, profile, maker).write(p, target, step)
                    SaveFormat.JPG, SaveFormat.PNG, SaveFormat.WEBP -> Unit
                }
            }
        } catch (e: PsdTooLarge) {
            throw FileProblem(UiText(R.string.photoedit_psd_too_large))
        } catch (e: ExportFailed) {
            throw FileProblem(if (e.tooLarge) RetouchPhoto.TOO_LARGE else UiText(R.string.export_failed))
        } catch (e: OutOfMemoryError) {
            throw FileProblem(RetouchPhoto.TOO_LARGE)
        }
    }

    /** JPG, PNG o WebP detti solo con qualità e lato lungo. */
    private fun plain(p: PhotoProject, choice: SaveChoice): ExportChoice.Flat {
        val (w, h) = size(p, choice.side)
        val format = when (choice.format) {
            SaveFormat.PNG -> ExportFormat.PNG
            SaveFormat.WEBP -> ExportFormat.WEBP
            else -> ExportFormat.JPG
        }
        return ExportChoice.Flat(format, FormatOptions(quality = choice.quality, lossless = choice.quality == 100, place = choice.place), w, h, null)
    }

    private fun finished(p: PhotoProject, store: PixelStore, picture: ExportChoice.Flat, target: File, work: File, exif: ByteArray?, step: (Float) -> Unit) {
        val source = ProjectSource(p, store)
        var o = picture.options
        fun write() = Exporter.write(source, picture.format, o, picture.width, picture.height, exif, work, target, step)
        val most = o.maxBytes?.takeIf { picture.format.quality && !o.lossless } ?: return write()
        // col peso massimo si cerca la qualità più alta che ci sta, scrivendo il file vero
        var written = 0
        val quality = bestQuality(most) { q ->
            o = picture.options.copy(quality = q)
            written = q
            write()
            target.length()
        } ?: throw FileProblem(UiText(R.string.export_unreachable))
        if (written != quality) {
            o = picture.options.copy(quality = quality)
            write()
        }
    }

    /** I livelli, con quelli dei gruppi che si vedono per intero: anche lì dentro può esserci la foto che copre tutto. */
    private fun grounds(all: List<Layer>): List<Layer> = all.flatMap { l -> if (l.content is Group && l.visible && l.cover == 1f && l.mask == null && l.blend == Blend.NORMAL && !l.clipped) grounds(l.content.layers) else listOf(l) }

    /** Una foto sola con lo sfondo tolto: come immagine finita non perde altro che la maschera. */
    fun cutOut(p: PhotoProject): Boolean = holed(p) && p.layers.filter { it.content !is Adjust }.let { it.size == 1 && it[0].mask != null && (it[0].content as? Picture)?.made == null && it[0].content is Picture }

    /** Può restare qualche punto trasparente: solo una foto intera e opaca in fondo dice di no. */
    fun clear(p: PhotoProject): Boolean = grounds(p.layers).none { l ->
        val c = l.content as? Picture ?: return@none false
        l.visible && l.cover == 1f && l.mask == null && l.blend == Blend.NORMAL && !c.pixels.clear && c.place.b == 0.0 && c.place.d == 0.0 &&
            c.place.around(c.pixels.box).let { it.left <= 0.001 && it.top <= 0.001 && it.right >= p.width - 0.001 && it.bottom >= p.height - 0.001 }
    }

    /** Come [clear], ma una foto intera e opaca in fondo vale anche girata o raddrizzata: per proporre il formato, dove i bordi sfumati non contano. */
    fun holed(p: PhotoProject): Boolean = clear(p) && grounds(p.layers).none { l ->
        val c = l.content as? Picture ?: return@none false
        l.visible && l.cover == 1f && l.mask == null && l.blend == Blend.NORMAL && !c.pixels.clear && c.place.inverse().let { back ->
            // un punto di margine: il ritaglio di una foto raddrizzata arriva proprio al bordo
            p.box.corners().all { (x, y) -> back.x(x, y) in -1.0..c.pixels.width + 1.0 && back.y(x, y) in -1.0..c.pixels.height + 1.0 }
        }
    }

    /** Ci sono livelli che in un'immagine finita andrebbero persi: altre immagini, testi, disegni, gruppi, maschere. Le regolazioni di tutta la foto si rifanno in un attimo. */
    fun layered(p: PhotoProject): Boolean = p.layers.count { it.content !is Adjust } > 1 || p.layers.any { it.mask != null || it.content is Group || (it.content as? Picture)?.made != null }
}
