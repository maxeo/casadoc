package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.book.BookImages
import net.maxeo.casadoc.view.book.BookText
import net.maxeo.casadoc.view.book.u16
import net.maxeo.casadoc.view.book.u32
import net.maxeo.casadoc.view.book.u8

/** Le immagini di un XPS, chiamate per numero; di ognuna serve la misura naturale, su cui si contano i ritagli. */
internal class XpsImages(private val parts: XpsParts) {
    class Size(val width: Double, val height: Double)

    private val sizes = HashMap<String, Size?>()

    fun isUnsupported(name: String) = name.substringAfterLast('.').lowercase() in setOf("tif", "tiff", "wdp", "jxr", "hdp")

    fun address(name: String): String? = parts.names.indexOfFirst { it.equals(name, true) }.takeIf { it >= 0 && !isUnsupported(name) }?.let { "res/image/$it" }

    fun resource(number: String): PageResource? {
        val name = parts.names.getOrNull(number.toIntOrNull() ?: return null) ?: return null
        if (parts.size(name) > MAX_IMAGE) return null
        val bytes = parts.bytes(name) ?: return null
        return PageResource(BookImages.typeOf(bytes)?.takeIf { it != "image/svg+xml" } ?: return null, bytes)
    }

    /** La misura in novantaseiesimi di pollice; null se non si riesce a sapere. */
    fun size(name: String): Size? = sizes.getOrPut(name) { parts.open(name)?.use { BookText.read(it, HEAD) }?.let(::measure) }

    private fun measure(b: ByteArray): Size? = when (BookImages.typeOf(b)) {
        "image/png" -> png(b)
        "image/jpeg" -> jpeg(b)
        else -> null
    }

    private fun png(b: ByteArray): Size? {
        var x = 96.0
        var y = 96.0
        var at = 8
        while (at + 12 <= b.size) {
            val length = b.u32(at).toInt()
            val type = String(b, at + 4, 4, Charsets.ISO_8859_1)
            if (type == "pHYs" && b.u8(at + 16) == 1) {
                x = b.u32(at + 8) * 0.0254
                y = b.u32(at + 12) * 0.0254
            }
            if (type == "IDAT" || length < 0 || length > b.size) break
            at += length + 12
        }
        return size(b.u32(16).toInt(), b.u32(20).toInt(), x, y)
    }

    private fun jpeg(b: ByteArray): Size? {
        var x = 96.0
        var y = 96.0
        var at = 2
        while (at + 9 < b.size && b[at] == 0xFF.toByte()) {
            val marker = b[at + 1].toInt() and 0xFF
            if (marker == 0xE0 && at + 16 < b.size && String(b, at + 4, 4, Charsets.ISO_8859_1) == "JFIF") {
                val unit = when (b[at + 11].toInt()) { 1 -> 1.0; 2 -> 2.54; else -> 0.0 }
                if (unit > 0) {
                    x = b.u16(at + 12) * unit
                    y = b.u16(at + 14) * unit
                }
            }
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) return size(b.u16(at + 7), b.u16(at + 5), x, y)
            at += 2 + b.u16(at + 2)
        }
        return null
    }

    private fun size(width: Int, height: Int, x: Double, y: Double): Size? =
        if (width <= 0 || height <= 0) null else Size(width * 96 / (if (x < 1) 96.0 else x), height * 96 / (if (y < 1) 96.0 else y))

    private companion object {
        const val HEAD = 128 shl 10
        const val MAX_IMAGE = 40L shl 20
    }
}
