package net.maxeo.casadoc.collage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photo.PhotoRegion
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.ProjectSource
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.io.File
import java.nio.IntBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Una foto del collage: [width] × [height] sono i punti veri, già raddrizzati, [preview] la stessa più piccola. */
class CollagePhoto(val file: File, val name: String, val width: Int, val height: Int, val preview: Bitmap) {
    /** Ha colori più vivi di quelli sRGB. */
    val wide get() = preview.colorSpace?.isSrgb == false
}

/** Le foto lette per un collage, sempre alla misura che serve. Tutto bloccante. */
object CollagePictures {
    /** Apre [file] per guardarla nel collage; [side] è il lato lungo dell'anteprima. */
    fun open(file: File, name: String, side: Int): CollagePhoto = Photos.open(file).use { photo ->
        // di un'immagine che si muove si prende il primo disegno
        var b = if (photo.drawable != null) Photos.small(file, side) else photo.bitmap
        if (b.config != Bitmap.Config.ARGB_8888) b = checkNotNull(b.copy(Bitmap.Config.ARGB_8888, false))
        val (width, height) = if (photo.drawable != null) b.width to b.height else photo.width to photo.height
        val scale = minOf(1f, side.toFloat() / maxOf(b.width, b.height))
        val small = if (scale >= 1) b else RetouchPhoto.drawn(b, (b.width * scale).roundToInt().coerceAtLeast(1), (b.height * scale).roundToInt().coerceAtLeast(1), RetouchPhoto.kept(b.colorSpace ?: PhotoFiles.space(false)))
        CollagePhoto(file, name, width, height, small)
    }

    /** La parte [area] della foto [photo], grande [width] × [height], nei colori [space]. */
    private fun read(photo: CollagePhoto, area: Box, width: Int, height: Int, space: ColorSpace): Bitmap {
        val scale = width / area.width
        val around = Rect(floor(area.left).toInt() - 1, floor(area.top).toInt() - 1, ceil(area.right).toInt() + 1, ceil(area.bottom).toInt() + 1)
        around.intersect(0, 0, photo.width, photo.height)
        val sample = Collage.sample(area.width, width)
        val content = photo.file.content()
        var found: Bitmap? = null
        if (PhotoRegion.reads(content)) {
            val turn = runCatching { ExifInterface(photo.file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            PhotoRegion.open(content, null, turn, photo.width, photo.height)?.use { region ->
                // se la memoria non basta, meglio un po' meno fine che niente
                found = region.read(around, sample, space) ?: region.read(around, sample * 2, space)
            }
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, true, space)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val piece = found
        if (piece != null) {
            Canvas(out).drawBitmap(piece, null, RectF(((around.left - area.left) * scale).toFloat(), ((around.top - area.top) * scale).toFloat(),
                ((around.right - area.left) * scale).toFloat(), ((around.bottom - area.top) * scale).toFloat()), paint)
            piece.recycle()
        } else {
            // gli altri formati: la foto intera, ridotta quanto serve a questo riquadro
            val whole = smaller(photo, scale, space)
            val (sx, sy) = whole.width.toDouble() / photo.width to whole.height.toDouble() / photo.height
            Canvas(out).drawBitmap(whole, Rect((area.left * sx).roundToInt(), (area.top * sy).roundToInt(), (area.right * sx).roundToInt(), (area.bottom * sy).roundToInt()), Rect(0, 0, width, height), paint)
            whole.recycle()
        }
        return out
    }

    private fun smaller(photo: CollagePhoto, scale: Double, space: ColorSpace): Bitmap {
        val side = ceil(maxOf(photo.width, photo.height) * minOf(1.0, scale)).toInt().coerceIn(1, 8192)
        val android = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(photo.file)) { d, info, _ ->
                val s = minOf(1.0, side.toDouble() / maxOf(info.size.width, info.size.height))
                d.setTargetSize((info.size.width * s).roundToInt().coerceAtLeast(1), (info.size.height * s).roundToInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetColorSpace(space)
            }
        }.getOrNull()
        return android ?: Photos.small(photo.file, side)
    }

    /**
     * Il collage di [photos] come [look], un livello per foto con la sua maschera sopra il fondo. [names] sono i nomi dei livelli, prima il fondo.
     * Una foto per volta: in memoria non ce n'è mai più di una.
     */
    fun build(photos: List<CollagePhoto>, look: CollageLook, store: PixelStore, names: List<String>, progress: Progress): PhotoProject {
        val (width, height) = look.shape.size(Collage.SIDE)
        val wide = photos.any { it.wide }
        val space = PhotoFiles.space(wide)
        val cells = look.cells(width, height)
        val ground = store.create(width, height).use { w ->
            val c = look.color
            val pixel = (c shr 16 and 255) or (c and 0xff00) or ((c and 255) shl 16) or (255 shl 24)
            val strip = IntArray(width * 256) { if (wide) converted(c, space) else pixel }
            var left = height
            while (left > 0) {
                val rows = minOf(256, left)
                w.rows(strip, rows)
                left -= rows
            }
            w.finish()
        }
        val layers = arrayListOf(Layer(Edits.newId(), names[0], Picture(ground)))
        photos.forEachIndexed { i, photo ->
            progress.step(i.toLong(), photos.size.toLong(), photo.name)
            val cell = cells[i]
            val piece = Collage.piece(photo.width, photo.height, cell, look.framings[i])
            val pixels = try {
                val b = read(photo, piece.source, piece.width, piece.height, space)
                val data = IntArray(b.width * b.height).also { b.copyPixelsToBuffer(IntBuffer.wrap(it)) }
                if (b.hasAlpha()) RetouchPhoto.divide(data)
                b.recycle()
                store.create(piece.width, piece.height, data)
            } catch (e: OutOfMemoryError) {
                throw FileProblem(RetouchPhoto.TOO_LARGE)
            }
            val mask = store.create(cell.width, cell.height, Collage.mask(cell.width, cell.height, Collage.radius(look.corners, width, height, cell)), 1)
            layers += Layer(
                Edits.newId(), names[i + 1], Picture(pixels, Affine.move((cell.left - piece.offsetX).toDouble(), (cell.top - piece.offsetY).toDouble())),
                mask = Mask(mask, Affine.move(cell.left.toDouble(), cell.top.toDouble())),
            )
        }
        progress.step(photos.size.toLong(), photos.size.toLong(), "")
        return PhotoProject(width, height, layers, wide)
    }

    /** Scrive il collage in [target], un JPEG senza dati EXIF. I colori Display P3 restano tali, col loro profilo, come nel ritocco. */
    fun write(project: PhotoProject, store: PixelStore, target: File, progress: Progress) = target.outputStream().buffered(1 shl 16).use { out ->
        val writer = JpegWriter(out, project.width, project.height, null, if (project.wide) RetouchPhoto.profile(PhotoFiles.space(true)) else null, QUALITY)
        ProjectSource(project, store).strips(project.width, project.height, 0xffffff, writer) { done -> progress.step((done * 1000).toLong(), 1000, "") }
        writer.finish()
    }

    private const val QUALITY = 95

    /** Il colore sRGB [c] com'è scritto in [space], nell'ordine dei punti. */
    private fun converted(c: Int, space: ColorSpace): Int {
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888, true, space)
        Canvas(b).drawColor(c or (255 shl 24))
        val out = IntArray(1).also { b.copyPixelsToBuffer(IntBuffer.wrap(it)) }[0]
        b.recycle()
        return out
    }
}
