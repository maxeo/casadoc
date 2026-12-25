package net.maxeo.casadoc.convert.media

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** Da un video piccolo a una GIF: prima si guardano tutti i fotogrammi per scegliere una tavolozza sola, poi si scrivono. */
internal object GifMaker {
    /** Una GIF pesa molto più di un video: oltre non la si aprirebbe. */
    const val MAX_SECONDS = 15
    const val SIDE = 480
    private const val PER_SECOND = 12

    /** [length] in microsecondi. */
    fun write(source: File, target: File, folder: File, length: Long, step: (Long, Long) -> Unit) {
        val raw = File(folder, "frames")
        try {
            RandomAccessFile(raw, "rw").use { store ->
                val colors = Palette.Counter()
                var width = 0
                var height = 0
                var count = 0
                var bytes = ByteBuffer.allocate(0)
                FrameReader(source).read(PER_SECOND, length, { step(it, length * 2) }) { pixels, w, h ->
                    if (width == 0) {
                        width = w
                        height = h
                        bytes = ByteBuffer.allocate(pixels.size * 4)
                    }
                    colors.add(pixels)
                    bytes.asIntBuffer().put(pixels)
                    store.write(bytes.array())
                    count++
                }
                val palette = colors.palette(255)
                val pixels = IntArray(width * height)
                store.seek(0)
                target.outputStream().buffered().use { out ->
                    val gif = GifWriter(out, width, height, palette)
                    for (i in 0 until count) {
                        step(length + length * i / count, length * 2)
                        store.readFully(bytes.array())
                        bytes.asIntBuffer().get(pixels)
                        // i centesimi si arrotondano senza accumulare ritardo
                        gif.frame(pixels, (i + 1) * 100 / PER_SECOND - i * 100 / PER_SECOND)
                    }
                    gif.finish()
                }
            }
        } finally {
            raw.delete()
        }
    }
}
