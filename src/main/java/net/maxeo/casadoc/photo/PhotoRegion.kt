package net.maxeo.casadoc.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.Rect
import android.os.Build
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.descriptor
import net.maxeo.casadoc.photo.decode.Input
import java.io.Closeable
import java.io.IOException
import kotlin.concurrent.thread

/** Le zone di una foto grande a piena risoluzione, senza mai averla tutta in memoria. Le coordinate sono quelle della foto raddrizzata. */
class PhotoRegion private constructor(private val decoder: BitmapRegionDecoder, private val orientation: Int, val width: Int, val height: Int) : Closeable {
    /** Il rettangolo [area], un punto ogni [sample] (una potenza di due), nei colori di [space] o in quelli del file; null se non si legge. */
    @Synchronized fun read(area: Rect, sample: Int, space: ColorSpace? = null): Bitmap? {
        if (decoder.isRecycled) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredColorSpace = space
        }
        return try {
            decoder.decodeRegion(written(area), options)?.let { Photos.turned(it, orientation) }
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Dov'è [r] nel file, che può essere girato o specchiato. */
    private fun written(r: Rect) = when (orientation) {
        2 -> Rect(width - r.right, r.top, width - r.left, r.bottom)
        3 -> Rect(width - r.right, height - r.bottom, width - r.left, height - r.top)
        4 -> Rect(r.left, height - r.bottom, r.right, height - r.top)
        5 -> Rect(r.top, r.left, r.bottom, r.right)
        6 -> Rect(r.top, width - r.right, r.bottom, width - r.left)
        7 -> Rect(height - r.bottom, width - r.right, height - r.top, width - r.left)
        8 -> Rect(height - r.bottom, r.left, height - r.top, r.right)
        else -> r
    }

    // può essere in corso una lettura: chi chiude (l'interfaccia) non deve aspettarla
    override fun close() {
        thread { synchronized(this) { decoder.recycle() } }
    }

    companion object {
        /** I formati di cui Android sa leggere un pezzo: jpeg, png, webp, heic. */
        fun reads(file: Content) = Input(file).use { it.has(0, 0xff, 0xd8) || it.has(0, 0x89, 0x50, 0x4e, 0x47) || it.has(8, "WEBP") || it.has(4, "ftyphe") || it.has(4, "ftypmif1") }

        fun open(file: Content, context: Context?, orientation: Int, width: Int, height: Int) = made(orientation, width, height) {
            val path = file.file?.path
            // chi legge si tiene una copia sua del descrittore
            @Suppress("DEPRECATION")
            if (path == null) try {
                file.descriptor(context).use { if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(it) else BitmapRegionDecoder.newInstance(it.fileDescriptor, false) }
            } catch (e: IOException) {
                // Android 10 non legge il descrittore di un file che non c'è: col flusso tiene in memoria il file compresso, e niente sul disco
                file.stream().use { if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(it) else BitmapRegionDecoder.newInstance(it, false) }
            }
            else if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(path) else BitmapRegionDecoder.newInstance(path, false)
        }

        fun open(bytes: ByteArray, orientation: Int, width: Int, height: Int) = made(orientation, width, height) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(bytes, 0, bytes.size) else BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
        }

        private fun made(orientation: Int, width: Int, height: Int, create: () -> BitmapRegionDecoder?): PhotoRegion? {
            val decoder = try {
                create()
            } catch (e: IOException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            } ?: return null
            val swap = orientation in 5..8
            // se le misure non tornano le zone finirebbero nel posto sbagliato: meglio la sola immagine intera
            if (decoder.width != (if (swap) height else width) || decoder.height != (if (swap) width else height)) {
                decoder.recycle()
                return null
            }
            return PhotoRegion(decoder, orientation, width, height)
        }
    }
}
