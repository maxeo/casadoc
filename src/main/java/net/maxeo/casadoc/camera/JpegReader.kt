package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.view.Surface
import java.io.File
import java.io.FileOutputStream
import java.util.Optional
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** I JPEG che arrivano dalla fotocamera, in ordine. Si scrivono direttamente: una foto da 50 megapixel non passa dalla memoria dell'app. */
internal class JpegReader(size: FrameSize, callbacks: Handler, images: Int = 2) : AutoCloseable {
    private val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, images)
    private val arrived = LinkedBlockingQueue<Optional<Image>>()
    val surface: Surface = reader.surface

    init {
        reader.setOnImageAvailableListener({ source ->
            runCatching { source.acquireNextImage() }.onSuccess { if (it != null) arrived.offer(Optional.of(it)) }.onFailure { fail() }
        }, callbacks)
    }

    /** Lo scatto non è riuscito: chi aspetta non deve arrivare in fondo all'attesa. */
    fun fail() { arrived.offer(Optional.empty()) }

    /** Butta quello rimasto da uno scatto di prima. */
    fun clear() {
        while (true) (arrived.poll() ?: return).ifPresent(Image::close)
    }

    fun save(file: File, timeout: Long) {
        val image = checkNotNull(arrived.poll(timeout, TimeUnit.MILLISECONDS)?.orElse(null)) { "scatto non riuscito" }
        try {
            image.use { jpeg -> FileOutputStream(captureAside(file)).use { out ->
                val bytes = jpeg.planes[0].buffer
                while (bytes.hasRemaining()) out.channel.write(bytes)
            } }
            publishCapture(file)
        } finally {
            captureAside(file).delete()
        }
    }

    override fun close() {
        clear()
        reader.close()
    }
}
