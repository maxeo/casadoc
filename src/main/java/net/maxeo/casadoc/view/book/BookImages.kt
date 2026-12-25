package net.maxeo.casadoc.view.book

/** Il tipo di un'immagine dai suoi primi byte: mobi non lo scrive, fb2 a volte sbaglia. */
object BookImages {
    fun typeOf(b: ByteArray): String? = when {
        b.has("\u00ff\u00d8") -> "image/jpeg"
        b.has("\u0089PNG") -> "image/png"
        b.has("GIF8") -> "image/gif"
        b.has("BM") -> "image/bmp"
        b.has("RIFF") && b.has("WEBP", 8) -> "image/webp"
        else -> if (String(b, 0, minOf(b.size, 1000), Charsets.ISO_8859_1).contains("<svg", true)) "image/svg+xml" else null
    }

    private fun ByteArray.has(s: String, at: Int = 0) = size >= at + s.length && s.indices.all { this[at + it] == s[it].code.toByte() }
}
