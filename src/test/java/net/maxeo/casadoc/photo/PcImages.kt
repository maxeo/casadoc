package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.Embedded
import net.maxeo.casadoc.photo.decode.Pixels
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * I jpeg e i png letti e scritti da Java sul PC. Le prove Android si compilano senza javax.imageio e java.awt, che però quando girano
 * ci sono: li si chiama per nome.
 */
object PcImages {
    private val io = Class.forName("javax.imageio.ImageIO")
    private val image = Class.forName("java.awt.image.BufferedImage")
    private val rendered = Class.forName("java.awt.image.RenderedImage")
    private val raster = Class.forName("java.awt.image.Raster")
    private val int = Int::class.javaPrimitiveType!!
    private val sample = raster.getMethod("getSample", int, int, int)

    fun read(bytes: ByteArray): Pixels? = io.getMethod("read", InputStream::class.java).invoke(null, ByteArrayInputStream(bytes))?.let(::pixels)

    fun read(file: File): Pixels = read(file.readBytes()) ?: throw AssertionError("${file.name} non si legge")

    fun write(p: Pixels, format: String): ByteArray {
        // 1 e 2 sono TYPE_INT_RGB e TYPE_INT_ARGB: i jpeg non vogliono la trasparenza
        val b = image.getConstructor(int, int, int).newInstance(p.width, p.height, if (format == "jpg") 1 else 2)
        image.getMethod("setRGB", int, int, int, int, IntArray::class.java, int, int).invoke(b, 0, 0, p.width, p.height, p.argb, 0, p.width)
        return ByteArrayOutputStream().also { io.getMethod("write", rendered, String::class.java, OutputStream::class.java).invoke(null, b, format, it) }.toByteArray()
    }

    /** Un'immagine di un colore solo. */
    fun plain(w: Int, h: Int, color: Int, format: String) = write(Pixels(w, h, IntArray(w * h) { color }), format)

    private fun number(from: Any, name: String) = from.javaClass.getMethod(name).invoke(from) as Int

    private fun pixels(b: Any): Pixels {
        val w = number(b, "getWidth")
        val h = number(b, "getHeight")
        val r = image.getMethod("getRaster").invoke(b)
        val bands = raster.getMethod("getNumBands").invoke(r) as Int
        val indexed = Class.forName("java.awt.image.IndexColorModel").isInstance(image.getMethod("getColorModel").invoke(b))
        val depth = Class.forName("java.awt.image.SampleModel").getMethod("getSampleSize", int).invoke(raster.getMethod("getSampleModel").invoke(r), 0) as Int
        // i grigi di Java passano per la luce lineare: si prendono i valori scritti
        if (bands <= 2 && !indexed && depth == 8) return Pixels(w, h, IntArray(w * h) {
            val v = sample.invoke(r, it % w, it / w, 0) as Int
            (if (bands == 2) sample.invoke(r, it % w, it / w, 1) as Int else 255) shl 24 or (v * 0x010101)
        })
        return Pixels(w, h, image.getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int).invoke(b, 0, 0, w, h, null, 0, w) as IntArray)
    }
}

/** Sul PC i jpeg e i png incorporati li legge Java. */
val onPc = Embedded { bytes -> PcImages.read(bytes) }
