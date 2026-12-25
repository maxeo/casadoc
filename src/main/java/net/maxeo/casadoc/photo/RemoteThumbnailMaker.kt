package net.maxeo.casadoc.photo

import android.content.Context
import net.maxeo.casadoc.cloud.ThumbnailMaker
import java.io.File

/** Le anteprime dei file remoti fatte come quelle del telefono, e compresse per restare su disco. */
class RemoteThumbnailMaker(private val context: Context) : ThumbnailMaker {
    override fun fromImage(bytes: ByteArray, side: Int, swapped: Boolean): ByteArray? = quietly { Thumbnails.image(bytes, side, swapped) }

    override fun fromFile(file: File, side: Int): ByteArray? = quietly { Thumbnails.make(context, file, side) }

    private fun quietly(block: () -> android.graphics.Bitmap?): ByteArray? = try {
        block()?.let(Thumbnails::encode)
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }
}
