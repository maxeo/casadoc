package net.maxeo.casadoc.export

import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.heifwriter.AvifWriter
import androidx.heifwriter.HeifWriter
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.pdf.PhotoPlace
import net.maxeo.casadoc.retouch.JpegFile
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.PngWriter
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.retouch.StripWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.IntBuffer

/** Un'immagine da esportare: chi la disegna la dà a strisce, alla misura chiesta. */
interface ExportSource {
    val width: Int
    val height: Int
    /** Può avere punti trasparenti. */
    val clear: Boolean
    /** I suoi colori sono in Display P3. */
    val wide: Boolean

    /** L'immagine a [width] × [height], stesa su [ground] (0xRRGGBB) se c'è: le righe vanno a [out], senza chiuderlo; [step] può fermare tutto. */
    fun strips(width: Int, height: Int, ground: Int?, out: StripWriter, step: (Float) -> Unit)

    /** Il riquadro di [w] × [h] dei suoi punti da ([left], [top]), per guardarlo da vicino. */
    fun part(left: Int, top: Int, w: Int, h: Int): ExportSource

    /** Per disegnare più volte di seguito sullo stesso thread: quello che costa prepararsi si paga una volta sola, con la sorgente passata a [use]. */
    fun <T> together(use: (ExportSource) -> T): T = use(this)
}

/** L'immagine è troppo grande per il formato, o il telefono non riesce a scriverla. */
class ExportFailed(val tooLarge: Boolean, cause: Throwable? = null) : IOException("export", cause)

/** Scrive un'immagine finita in tutti i formati. Tutto bloccante. */
object Exporter {
    /** I formati che questo telefono sa scrivere. */
    fun formats(): List<ExportFormat> = ExportFormat.entries.filter {
        when (it) {
            ExportFormat.AVIF -> avif
            ExportFormat.HEIC -> heic
            else -> true
        }
    }

    private fun encodes(vararg types: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c -> c.isEncoder && types.any { t -> c.supportedTypes.any { it.equals(t, true) } } }
    private val avif by lazy { Build.VERSION.SDK_INT >= 34 && encodes(MediaFormat.MIMETYPE_VIDEO_AV1) }
    private val heic by lazy { Build.VERSION.SDK_INT >= 28 && encodes("image/vnd.android.heic", MediaFormat.MIMETYPE_VIDEO_HEVC) }

    /** Se nel file di [format] restano i dati della foto. */
    fun keepsDetails(format: ExportFormat) = format == ExportFormat.JPG || format == ExportFormat.PNG || format == ExportFormat.AVIF || format == ExportFormat.HEIC

    /**
     * Scrive [source] a [width] × [height] in [target], con la qualità di [options] (un peso massimo si traduce prima in qualità). [exif] sono i
     * dati della foto di partenza, [folder] una cartella per i file di passaggio; [step] va da 0 a 1 e può fermare tutto con un'eccezione.
     */
    fun write(source: ExportSource, format: ExportFormat, options: FormatOptions, width: Int, height: Int, exif: ByteArray?, folder: File, target: File, step: (Float) -> Unit = {}) {
        if (maxOf(width, height) > format.longest) throw ExportFailed(true)
        val block = if (keepsDetails(format)) Metadata.block(exif, options, width, height) else null
        val transparent = format.transparency && options.transparent && source.clear
        val indexed = format == ExportFormat.GIF || format == ExportFormat.PNG && options.fewColors
        val ground = if (transparent) null else options.background
        fun feed(sink: StripWriter, progress: (Float) -> Unit = step) = feed(source, options, width, height, ground, sink, progress)
        fun stream(make: (OutputStream) -> StripWriter) = target.outputStream().buffered(1 shl 16).use { feed(make(it)) }
        try {
            if (indexed) {
                // due giri: prima si contano i colori, poi si scrive
                val count = FewColors.Count(width, transparent, options.edge)
                feed(count) { step(it / 2) }
                val palette = count.colors(options.colors)
                target.outputStream().buffered(1 shl 16).use { out ->
                    val writer = if (format == ExportFormat.GIF) StillGifWriter(out, width, height, palette, options.edge, options.dither)
                    else IndexedPngWriter(out, width, height, palette, options.edge, options.dither, options.dpi)
                    feed(writer) { step(0.5f + it / 2) }
                }
                return
            }
            when (format) {
                ExportFormat.JPG -> stream { JpegWriter(it, width, height, block, null, options.quality, options.dpi) }
                ExportFormat.PNG -> stream { PngWriter(it, width, height, transparent, block, null, dpi = options.dpi) }
                ExportFormat.BMP -> stream { BmpWriter(it, width, height) }
                ExportFormat.TGA -> stream { TgaWriter(it, width, height, transparent) }
                ExportFormat.TIFF -> TiffWriter(target, width, height, transparent, options.compress, options.dpi, null).use { feed(it) }
                ExportFormat.PDF -> pdf(options, width, height, folder, target) { out -> feed(JpegWriter(out, width, height, null, null, options.quality)) }
                ExportFormat.WEBP, ExportFormat.AVIF, ExportFormat.HEIC -> {
                    val b = bitmap(width, height) { feed(it) { done -> step(done * 0.8f) } }
                    try {
                        compress(b, format, options, block?.let(::segment), target)
                    } finally {
                        b.recycle()
                    }
                }
                ExportFormat.GIF -> Unit
            }
        } catch (e: OutOfMemoryError) {
            throw ExportFailed(true, e)
        }
    }

    /** Le righe della sorgente fino a chi le scrive, coi passaggi scelti. */
    private fun feed(source: ExportSource, o: FormatOptions, width: Int, height: Int, ground: Int?, sink: StripWriter, step: (Float) -> Unit) {
        var to = blurred(sink, width, height, o.blur)
        val whole = width == source.width && height == source.height
        // morbido è il motore stesso; gli altri modi partono dall'immagine a grandezza vera
        val (w, h) = if (whole || o.resample == Resample.SOFT) width to height else source.width to source.height
        if (w != width || h != height) to = resized(to, w, h, width, height, o.resample)
        if (source.wide) to = ToSrgb(to, w)
        source.strips(w, h, ground, to, step)
        to.finish()
    }

    /** L'immagine intera in memoria: certi formati Android li scrive solo così. */
    private fun bitmap(width: Int, height: Int, draw: (StripWriter) -> Unit): Bitmap {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        var top = 0
        draw(object : StripWriter {
            override fun rows(pixels: IntArray, count: Int) {
                val part = pixels.copyOf(width * count)
                RetouchPhoto.multiply(part)
                val strip = Bitmap.createBitmap(width, count, Bitmap.Config.ARGB_8888)
                strip.copyPixelsFromBuffer(IntBuffer.wrap(part))
                val rect = android.graphics.Rect(0, 0, width, count)
                android.graphics.Canvas(b).drawBitmap(strip, rect, android.graphics.Rect(0, top, width, top + count), null)
                strip.recycle()
                top += count
            }

            override fun finish() = Unit
        })
        return b
    }

    /** I dati come li vogliono AVIF e HEIC: con la parola «Exif» davanti. */
    private fun segment(block: net.maxeo.casadoc.retouch.ExifBlock): ByteArray? = ByteArrayOutputStream().takeIf { JpegFile.writeExif(it, block) }?.toByteArray()?.let { it.copyOfRange(4, it.size) }

    private fun compress(b: Bitmap, format: ExportFormat, o: FormatOptions, exif: ByteArray?, target: File) {
        if (format == ExportFormat.WEBP) {
            @Suppress("DEPRECATION")
            val kind = if (Build.VERSION.SDK_INT < 30) Bitmap.CompressFormat.WEBP else if (o.lossless) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
            // fino ad Android 10 la qualità 100 è il senza perdita
            val q = if (o.lossless) 100 else if (Build.VERSION.SDK_INT < 30) o.quality.coerceAtMost(99) else o.quality
            if (!target.outputStream().buffered(1 shl 16).use { b.compress(kind, q, it) }) throw ExportFailed(false)
            return
        }
        try {
            if (format == ExportFormat.AVIF && Build.VERSION.SDK_INT >= 34) avif(b, o.quality, exif, target)
            else if (Build.VERSION.SDK_INT >= 28) heic(b, o.quality, exif, target)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            // passano dalla scheda grafica e dai codificatori del telefono, che hanno un lato massimo loro
            throw ExportFailed(maxOf(b.width, b.height) > 4096, e)
        }
    }

    private fun wait(b: Bitmap) = 60_000L + b.width.toLong() * b.height / 500

    @RequiresApi(34)
    private fun avif(b: Bitmap, quality: Int, exif: ByteArray?, target: File) {
        AvifWriter.Builder(target.path, b.width, b.height, AvifWriter.INPUT_MODE_BITMAP).setQuality(quality).build().use { w ->
            w.start()
            w.addBitmap(b)
            if (exif != null) w.addExifData(0, exif, 0, exif.size)
            w.stop(wait(b))
        }
    }

    @RequiresApi(28)
    private fun heic(b: Bitmap, quality: Int, exif: ByteArray?, target: File) {
        HeifWriter.Builder(target.path, b.width, b.height, HeifWriter.INPUT_MODE_BITMAP).setQuality(quality).build().use { w ->
            w.start()
            w.addBitmap(b)
            if (exif != null) w.addExifData(0, exif, 0, exif.size)
            w.stop(wait(b))
        }
    }

    /** Una pagina sola: grande come l'immagine stampata ai suoi punti per pollice, o un A4 col margine. */
    private fun pdf(o: FormatOptions, width: Int, height: Int, folder: File, target: File, jpeg: (OutputStream) -> Unit) {
        val bytes = ByteArrayOutputStream().also(jpeg).toByteArray()
        val at = if (o.sheet) {
            val sheet = PhotoPlace.of(width, height)
            val scale = minOf((sheet.pageWidth - 2 * MARGIN) / width, (sheet.pageHeight - 2 * MARGIN) / height)
            PhotoPlace(sheet.pageWidth, sheet.pageHeight, (sheet.pageWidth - width * scale) / 2, (sheet.pageHeight - height * scale) / 2, width * scale, height * scale)
        } else {
            val point = 72f / (o.dpi ?: 72)
            PhotoPlace(width * point, height * point, 0f, 0f, width * point, height * point)
        }
        PhotoPdf.write(listOf(PhotoPage(target)), target, folder, { PhotoPdf.Sheet(PhotoPdf.Jpeg(bytes, width, height), at = at) })
    }

    /** Due centimetri, in settantaduesimi di pollice. */
    private const val MARGIN = 56.7f
}
