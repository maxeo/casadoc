package net.maxeo.casadoc.photoedit.zip

import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.LayersWriter
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.gl.Drawing
import java.io.File

/** Quello che hanno in comune i formati a livelli che sono uno ZIP. */
internal abstract class ZipFormat(store: PixelStore, drawing: Drawing, folder: File) : LayersWriter(store, drawing, folder) {
    protected abstract fun file(out: PackWriter, layers: List<Layer>, progress: (Float) -> Unit)

    override fun write(target: File, layers: List<Layer>, temporary: File, progress: (Float) -> Unit) = target.outputStream().use { stream ->
        PackWriter(stream.buffered(1 shl 16)).use { out ->
            file(out, layers) { progress(it * 0.9f) }
            out.own(p, store, places, temporary)
        }
    }
}
