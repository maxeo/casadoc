package net.maxeo.casadoc.view.word.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Metafile

/** Le immagini dei documenti che non dicono, o non si sa se dicono il vero, di che tipo sono: lo si vede dai primi byte. */
object Pictures {
    const val MAX_BYTES = 40 shl 20

    /** L'immagine per la pagina; gli EMF e i WMF diventano SVG. Null se non è di un tipo che si può mostrare. */
    fun resource(b: ByteArray): PageResource? {
        val type = type(b) ?: return null
        if (type != METAFILE) return PageResource(type, b)
        return PageResource("image/svg+xml", (Metafile.toSvg(b) ?: throw UnreadableException(tr(R.string.office_image_unreadable))).toByteArray())
    }

    /** Una bitmap di Windows senza la sua intestazione di file (DIB), con l'intestazione. */
    fun fromDib(dib: ByteArray): ByteArray? {
        if (dib.size < 40) return null
        fun int(at: Int, n: Int) = (0 until n).sumOf { (dib[at + it].toInt() and 0xFF) shl (8 * it) }
        val header = int(0, 4)
        if (header !in 12..200) return null
        val bits = if (header == 12) int(10, 2) else int(14, 2)
        val used = if (header == 12) 0 else int(32, 4)
        val palette = if (bits <= 8) (if (used in 1..256) used else 1 shl bits) * (if (header == 12) 3 else 4) else 0
        // con BI_BITFIELDS, dopo un'intestazione corta, ci sono le tre maschere dei colori
        val masks = if (header == 40 && int(16, 4) == 3) 12 else 0
        val out = ByteArray(14 + dib.size)
        fun put(at: Int, value: Int) = (0 until 4).forEach { out[at + it] = (value shr (8 * it)).toByte() }
        out[0] = 'B'.code.toByte()
        out[1] = 'M'.code.toByte()
        put(2, out.size)
        put(10, 14 + header + palette + masks)
        dib.copyInto(out, 14)
        return out
    }

    private fun type(b: ByteArray): String? {
        fun has(at: Int, vararg bytes: Int) = b.size >= at + bytes.size && bytes.indices.all { b[at + it] == bytes[it].toByte() }
        return when {
            has(0, 0x89, 0x50, 0x4E, 0x47) -> "image/png"
            has(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            has(0, 0x47, 0x49, 0x46, 0x38) -> "image/gif"
            has(0, 0x42, 0x4D) -> "image/bmp"
            has(0, 0x52, 0x49, 0x46, 0x46) && has(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
            has(0, 1, 0, 0, 0) && has(40, 0x20, 0x45, 0x4D, 0x46) || has(0, 0xD7, 0xCD, 0xC6, 0x9A) || has(0, 1, 0, 9, 0) || has(0, 2, 0, 9, 0) || has(0, 0x1F, 0x8B) -> METAFILE
            String(b, 0, minOf(b.size, 600), Charsets.ISO_8859_1).let { "<svg" in it || "<?xml" in it && "svg" in it } -> "image/svg+xml"
            else -> null
        }
    }

    private const val METAFILE = "metafile"
}
