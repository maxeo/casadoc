package net.maxeo.casadoc.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.Build
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.descriptor
import net.maxeo.casadoc.content.exif
import net.maxeo.casadoc.content.image
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.decode.Apng
import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Embedded
import net.maxeo.casadoc.photo.decode.EpsDecoder
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.Job
import net.maxeo.casadoc.photo.decode.MotionPhoto
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photo.decode.Pixels
import net.maxeo.casadoc.photo.decode.RawPreview
import net.maxeo.casadoc.photo.decode.Tiff
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import net.maxeo.casadoc.photoedit.LayerFiles
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.photoedit.zip.Kra
import net.maxeo.casadoc.photoedit.zip.Ora
import net.maxeo.casadoc.photoedit.zip.Pack
import net.maxeo.casadoc.photoedit.zip.Pcraft

/**
 * Una foto pronta da guardare. [width] e [height] sono i punti veri, già raddrizzati; [bitmap] può averne meno, e allora [region]
 * dà le zone a piena risoluzione. [drawable] c'è solo se si muove.
 */
class Photo(val width: Int, val height: Int, val bitmap: Bitmap, val drawable: Drawable? = null, val region: PhotoRegion? = null, val pages: Int = 1, val note: UiText? = null, val motion: MotionPhoto? = null) : Closeable {
    /** Una foto Ultra HDR: le luci in più si vedono solo se lo schermo passa al modo HDR. */
    val bright get() = Build.VERSION.SDK_INT >= 34 && bitmap.hasGainmap()

    override fun close() {
        (drawable as? Closeable)?.close()
        region?.close()
    }
}

/** Apre le immagini di ogni formato: quelle che Android conosce le legge lui, le altre i decodificatori di photo/decode. */
object Photos {
    /** Il lato più lungo dell'immagine intera quando i particolari li dà [PhotoRegion]. */
    private const val SIDE = 3000
    private val DAMAGED = UiText(R.string.photo_damaged)
    private val RAW_NOTE = UiText(R.string.photo_raw_note)
    private val PARTIAL_NOTE = UiText(R.string.photo_partial_note)

    /** Legge la pagina [page] di [file]; chi la riceve la deve chiudere. */
    fun open(file: File, page: Int = 0): Photo = open(file.content(), null, page)

    /** Come sopra, di un contenuto qualunque: [context] serve se non è un file. */
    fun open(file: Content, context: Context?, page: Int = 0): Photo = guarded {
        file.file?.let { layered(it, SIDE) }?.let { (b, w, h) -> return@guarded Photo(w, h, b) }
        Input(file).use { f ->
            if (isRaw(f, file)) raw(f) else own(f, file, context, page, Job.MAX_PIXELS)?.let { (p, pages) ->
                Photo(p.sourceWidth, p.sourceHeight, bitmap(p), pages = pages, note = if (p.partial) PARTIAL_NOTE else null)
            } ?: byAndroid(file, context)
        }
    }

    /** L'immagine intera con al più [side] punti di lato, ferma. */
    fun small(file: File, side: Int): Bitmap = small(file.content(), null, side)

    fun small(file: Content, context: Context?, side: Int): Bitmap = guarded {
        file.file?.let { layered(it, side) }?.let { return@guarded shrink(it.bitmap, side) }
        Input(file).within(Thumbnails.SECONDS).use { f ->
            if (isRaw(f, file)) RawPreview.find(f)?.let { return@guarded turned(still(ImageDecoder.createSource(ByteBuffer.wrap(it.bytes(f))), side), if (it.written) 1 else it.orientation) }
            // il doppio per lato, così la riduzione finale resta morbida
            own(f, file, context, 0, side * side * 4)?.let { (p, _) -> return@guarded shrink(bitmap(p), side) }
        }
        checkKnown(file)
        still(file.image(context), side)
    }

    /** Una foto da convertire: ferma, raddrizzata, in sRGB. [reduced] se non ci stava in memoria tutta, [moving] se era un'animazione. */
    class Whole(val bitmap: Bitmap, val pages: Int, val reduced: Boolean, val moving: Boolean, val note: UiText?)

    /** La pagina [page] di [file] a piena risoluzione, o col lato più lungo di [longest] punti se non è 0; mai più di [points] punti in tutto. */
    fun whole(file: File, page: Int, longest: Int, points: Long): Whole = whole(file.content(), null, page, longest, points)

    fun whole(file: Content, context: Context?, page: Int, longest: Int, points: Long): Whole = guarded {
        file.file?.let { layered(it, minOf(if (longest > 0) longest else Int.MAX_VALUE, kotlin.math.sqrt(points.toDouble()).toInt())) }?.let { l ->
            return@guarded Whole(l.bitmap, 1, maxOf(l.bitmap.width, l.bitmap.height) < minOf(if (longest > 0) longest else Int.MAX_VALUE, maxOf(l.width, l.height)), false, null)
        }
        fun fit(b: Bitmap) = if (longest > 0) shrink(b, longest).also { if (it !== b) b.recycle() } else b
        fun preview(f: Input): Whole {
            val p = RawPreview.find(f) ?: throw PhotoException(UiText(R.string.photo_raw_no_preview))
            val (b, reduced) = whole(ImageDecoder.createSource(ByteBuffer.wrap(p.bytes(f))), longest, points)
            return Whole(turned(b, if (p.written) 1 else p.orientation), 1, reduced, false, RAW_NOTE)
        }
        Input(file).use { f ->
            if (isRaw(f, file)) return@guarded preview(f)
            own(f, file, context, page, Job.MAX_PIXELS)?.let { (p, pages) ->
                val b = bitmap(p)
                val wanted = if (longest > 0) minOf(longest, maxOf(p.sourceWidth, p.sourceHeight)) else maxOf(p.sourceWidth, p.sourceHeight)
                return@guarded Whole(fit(b), pages, maxOf(p.width, p.height) < wanted, false, if (p.partial) PARTIAL_NOTE else null)
            }
        }
        checkKnown(file)
        val moving = Input(file).use { f -> Apng.open(f, embedded) } != null
        var partial = false
        var animated = false
        val dng = extension(file) == "dng"
        val (b, reduced) = try {
            whole(file.image(context), longest, points) { info, cut ->
                animated = animated || info
                partial = partial || cut
            }
        } catch (e: IOException) {
            if (!dng) throw e
            return@guarded Input(file).use { preview(it) }
        }
        // come aprendola: se Android dà un'anteprima e nel file ce n'è una più grande, si prende quella
        if (dng && !reduced && (longest == 0 || maxOf(b.width, b.height) < longest)) Input(file).use { f ->
            val p = RawPreview.find(f)
            if (p != null && p.width.toLong() * p.height >= b.width.toLong() * b.height) {
                b.recycle()
                return@guarded preview(f)
            }
        }
        Whole(b, 1, reduced, moving || animated, if (partial) PARTIAL_NOTE else null)
    }

    private fun whole(source: ImageDecoder.Source, longest: Int, points: Long, seen: (animated: Boolean, partial: Boolean) -> Unit = { _, _ -> }): Pair<Bitmap, Boolean> {
        var reduced = false
        val b = ImageDecoder.decodeBitmap(source) { d, info, _ ->
            val (w, h) = info.size.width to info.size.height
            checkSize(w, h)
            val wanted = if (longest > 0) minOf(1.0, longest.toDouble() / maxOf(w, h)) else 1.0
            val scale = minOf(wanted, kotlin.math.sqrt(points.toDouble() / (w.toDouble() * h)))
            reduced = scale < wanted
            if (scale < 1) d.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            seen(info.isAnimated, false)
            d.setOnPartialImageListener {
                seen(false, true)
                true
            }
        }
        return b to reduced
    }

    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: PhotoException) {
        throw e
    } catch (e: OutOfMemoryError) {
        throw PhotoException(UiText(R.string.photo_too_large_memory))
    } catch (e: Exception) {
        throw PhotoException(DAMAGED)
    }

    // ---------------------------------------------------------------- disegni a livelli

    private data class Layered(val bitmap: Bitmap, val width: Int, val height: Int)

    /**
     * L'immagine intera di un file a livelli che non sia un PSD, col lato più lungo di almeno [side] punti se li ha. OpenRaster e KRA la contengono;
     * un .pcraft solo ridotta, e un XCF per niente: lì si mettono insieme i livelli. Null per tutti gli altri file.
     */
    private fun layered(file: File, side: Int): Layered? {
        val kind = SaveFormat.ofLayers(file)
        if (kind == SaveFormat.XCF) return composed(file, side)
        if (kind != SaveFormat.ORA && kind != SaveFormat.PCRAFT && kind != SaveFormat.KRA) return null
        return Pack(file).use { pack ->
            fun picture(name: String): Layered {
                var width = 0
                var height = 0
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(pack.bytes(name, 400 shl 20)))) { d, info, _ ->
                    width = info.size.width
                    height = info.size.height
                    checkSize(width, height)
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                    d.setTargetSampleSize(maxOf(sampleTo(width, height, side), sample(width, height, Job.MAX_PIXELS)))
                }
                return Layered(b, width, height)
            }
            if (kind == SaveFormat.ORA) return@use if (pack.has(Ora.WHOLE)) picture(Ora.WHOLE) else composed(file, side)
            if (kind == SaveFormat.KRA) return@use if (pack.has(Kra.WHOLE)) picture(Kra.WHOLE) else composed(file, side)
            val (w, h) = Pcraft.size(Pcraft.document(pack))
            val ready = if (pack.has(Pcraft.WHOLE)) picture(Pcraft.WHOLE).copy(width = w, height = h) else null
            if (ready != null && maxOf(ready.bitmap.width, ready.bitmap.height) >= minOf(side, maxOf(w, h))) ready else try {
                composed(file, side)
            } catch (e: Exception) {
                ready ?: throw e
            } catch (e: OutOfMemoryError) {
                ready ?: throw e
            }
        }
    }

    private fun composed(file: File, side: Int): Layered {
        val folder = WorkFiles.fresh("layers")
        try {
            return PixelStore(folder).use { store ->
                val p = LayerFiles.open(file, store).project
                Painter(store).use { Layered(it.small(p, minOf(side, kotlin.math.sqrt(Job.MAX_PIXELS.toDouble()).toInt())), p.width, p.height) }
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- formati nostri

    private fun own(f: Input, file: Content, context: Context?, page: Int, max: Int): Pair<Pixels, Int>? {
        // un dng è anche un tiff, ma come tiff se ne vedrebbe solo la miniatura
        if (extension(file) == "dng") return null
        val decoder = Decoders.find(f, extension(file)) ?: return null
        val pages = decoder.pages(f)
        return try {
            Decoders.decode(decoder, f, embedded, max, page) to pages
        } catch (e: PhotoException) {
            if (decoder !== EpsDecoder) throw e
            pdf(f, file, context, max) to 1
        }
    }

    /** Jpeg e png dentro altri formati. */
    val embedded = Embedded { bytes ->
        try {
            var width = 0
            var height = 0
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
                width = info.size.width
                height = info.size.height
                checkSize(width, height)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.isUnpremultipliedRequired = true
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                d.setTargetSampleSize(sample(width, height, Job.MAX_PIXELS))
                d.setOnPartialImageListener { true }
            }
            Pixels(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, width, height).also { b.recycle() }
        } catch (e: IOException) {
            null
        }
    }

    private fun bitmap(p: Pixels): Bitmap = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also { b ->
        b.setPixels(p.argb, 0, p.width, 0, 0, p.width, p.height)
        b.setHasAlpha(p.argb.any { it ushr 24 != 255 })
    }

    /** Un disegno EPS che dentro ha un PDF: la prima pagina. */
    private fun pdf(f: Input, file: Content, context: Context?, max: Int): Pixels {
        val at = EpsDecoder.pdf(f) ?: throw PhotoException(EpsDecoder.NO_PREVIEW)
        val copy = if (file.leavesTraces) WorkFiles.file("drawing", "pdf") else null
        try {
            copy?.outputStream()?.use { f.stream(at).copyTo(it) }
            return PdfRenderer((copy?.content() ?: BytesContent("", f.bytes(at, f.size - at))).descriptor(context)).use { pdf ->
                pdf.openPage(0).use { page ->
                    val scale = kotlin.math.sqrt(minOf(max, 9_000_000).toDouble() / (page.width.toDouble() * page.height))
                    val b = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    b.eraseColor(android.graphics.Color.WHITE)
                    page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    Pixels(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }).also { b.recycle() }
                }
            }
        } finally {
            copy?.delete()
        }
    }

    // ---------------------------------------------------------------- raw

    private fun extension(file: Content) = FileTypes.extensionOf(file.name)

    private fun isRaw(f: Input, file: Content): Boolean {
        val extension = extension(file)
        // i dng li sviluppa Android; si passa dall'anteprima solo se non ci riesce
        if (extension in RawPreview.EXTENSIONS) return extension != "dng"
        if (extension == "tif" || extension == "tiff") return Tiff.open(f)?.let { it.folder(it.first) }?.let { 50706 in it.fields } == true
        return false
    }

    private fun raw(f: Input): Photo {
        val p = RawPreview.find(f) ?: throw PhotoException(UiText(R.string.photo_raw_no_preview))
        val bytes = p.bytes(f)
        val swap = p.orientation in 5..8
        val b = turned(still(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), SIDE), if (p.written) 1 else p.orientation)
        val (w, h) = if (swap) p.height to p.width else p.width to p.height
        return Photo(w, h, b, region = if (b.width < w) PhotoRegion.open(bytes, p.orientation, w, h) else null, note = RAW_NOTE)
    }

    // ---------------------------------------------------------------- quello che legge Android

    private fun checkKnown(file: Content) {
        if (Build.VERSION.SDK_INT < 31 && Input(file).use { it.has(4, "ftypavi") }) throw PhotoException(UiText(R.string.photo_avif_version))
    }

    private fun checkSize(w: Int, h: Int) {
        if (w.toLong() * h > 600_000_000) throw PhotoException(UiText(R.string.photo_too_large, w, h))
    }

    private fun sample(w: Int, h: Int, max: Int): Int {
        var s = 1
        while ((w / s).toLong() * (h / s) > max) s++
        return s
    }

    private fun byAndroid(file: Content, context: Context?): Photo {
        checkKnown(file)
        Input(file).use { f -> Apng.open(f, embedded) }?.let { return ApngDrawable(file, it.width, it.height).let { d -> Photo(it.width, it.height, d.bitmap, d) } }
        var width = 0
        var height = 0
        var partial = false
        val regional = PhotoRegion.reads(file)
        val drawable = try {
            ImageDecoder.decodeDrawable(file.image(context)) { d, info, _ ->
                width = info.size.width
                height = info.size.height
                checkSize(width, height)
                d.setTargetSampleSize(if (!info.isAnimated && regional) sampleTo(width, height, SIDE) else sample(width, height, Job.MAX_PIXELS / 2))
                d.setOnPartialImageListener {
                    partial = true
                    true
                }
            }
        } catch (e: IOException) {
            if (extension(file) != "dng") throw e
            return Input(file).use { raw(it) }
        }
        if (drawable !is BitmapDrawable) {
            // il disegno animato non passa da una bitmap: qui sta solo il suo posto
            return Photo(width, height, Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888), drawable)
        }
        val b = drawable.bitmap
        if (extension(file) == "dng") {
            // spesso Android non sviluppa lo scatto ma ne restituisce l'anteprima, e non sempre la più grande
            Input(file).use { f ->
                val p = RawPreview.find(f)
                if (p != null && p.width.toLong() * p.height >= width.toLong() * height) return raw(f)
            }
        }
        val region = if (regional && b.width < width) PhotoRegion.open(file, context, orientation(file, context), width, height) else null
        return Photo(width, height, b, region = region, note = if (partial) PARTIAL_NOTE else null, motion = MotionPhoto.find(file))
    }

    private fun orientation(file: Content, context: Context?) = try {
        file.exif(context).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
    } catch (e: IOException) {
        1
    }

    private fun sampleTo(w: Int, h: Int, side: Int): Int {
        var s = 1
        while (maxOf(w, h) / s > side) s++
        return s
    }

    private fun still(source: ImageDecoder.Source, side: Int): Bitmap = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        checkSize(info.size.width, info.size.height)
        d.setTargetSampleSize(sampleTo(info.size.width, info.size.height, side))
        d.setOnPartialImageListener { true }
    }

    fun shrink(b: Bitmap, side: Int): Bitmap {
        val scale = side.toFloat() / maxOf(b.width, b.height)
        return if (scale >= 1) b else Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
    }

    fun turned(b: Bitmap, orientation: Int): Bitmap = if (orientation !in 2..8) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, matrix(orientation), true)

    /** Il movimento che raddrizza un'immagine secondo l'orientamento EXIF. */
    private fun matrix(orientation: Int) = Matrix().apply {
        if (orientation in setOf(2, 4, 5, 7)) postScale(-1f, 1f)
        when (orientation) {
            3, 4 -> postRotate(180f)
            6, 7 -> postRotate(90f)
            5, 8 -> postRotate(270f)
        }
    }
}
