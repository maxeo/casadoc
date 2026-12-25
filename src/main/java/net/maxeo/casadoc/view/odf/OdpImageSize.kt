package net.maxeo.casadoc.view.odf

/** La misura naturale di un'immagine PNG o JPEG, in pixel a 96 dpi, letta dai suoi primi byte: i ritagli di OpenDocument contano da quella. */
internal object OdpImageSize {
    fun of(b: ByteArray): Pair<Double, Double>? = try {
        when {
            b.size > 24 && u8(b, 0) == 0x89 -> png(b)
            b.size > 4 && u8(b, 0) == 0xff && u8(b, 1) == 0xd8 -> jpeg(b)
            else -> null
        }?.takeIf { it.first >= 1 && it.second >= 1 }
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    private fun u8(b: ByteArray, at: Int) = b[at].toInt() and 0xff

    private fun u16(b: ByteArray, at: Int) = u8(b, at) shl 8 or u8(b, at + 1)

    private fun u32(b: ByteArray, at: Int) = (u16(b, at).toLong() shl 16) or u16(b, at + 2).toLong()

    private fun png(b: ByteArray): Pair<Double, Double> {
        var dpiX = 96.0
        var dpiY = 96.0
        var at = 8
        while (at + 17 < b.size) {
            val kind = String(b, at + 4, 4, Charsets.ISO_8859_1)
            if (kind == "IDAT") break
            // punti al metro
            if (kind == "pHYs" && u8(b, at + 16) == 1) {
                dpiX = u32(b, at + 8) * 0.0254
                dpiY = u32(b, at + 12) * 0.0254
            }
            at += (u32(b, at) + 12).coerceIn(12, 1L shl 24).toInt()
        }
        return size(u32(b, 16), u32(b, 20), dpiX, dpiY)
    }

    private fun jpeg(b: ByteArray): Pair<Double, Double>? {
        var dpiX = 96.0
        var dpiY = 96.0
        var at = 2
        while (at + 9 < b.size) {
            val marker = u8(b, at + 1)
            if (u8(b, at) != 0xff) return null
            if (marker == 0xe0 && b.size > at + 16 && String(b, at + 4, 4, Charsets.ISO_8859_1) == "JFIF") {
                val unit = if (u8(b, at + 11) == 2) 2.54 else 1.0
                if (u8(b, at + 11) != 0) {
                    dpiX = u16(b, at + 12) * unit
                    dpiY = u16(b, at + 14) * unit
                }
            }
            if (marker in 0xc0..0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) return size(u16(b, at + 7).toLong(), u16(b, at + 5).toLong(), dpiX, dpiY)
            at += 2 + maxOf(2, u16(b, at + 2))
        }
        return null
    }

    private fun size(width: Long, height: Long, dpiX: Double, dpiY: Double) = width * 96 / (if (dpiX > 1) dpiX else 96.0) to height * 96 / (if (dpiY > 1) dpiY else 96.0)
}
