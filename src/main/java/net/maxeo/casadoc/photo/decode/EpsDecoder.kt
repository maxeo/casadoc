package net.maxeo.casadoc.photo.decode

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.IOException

/** I disegni PostScript non si eseguono: si mostra l'anteprima che tanti programmi ci mettono dentro (tiff, bitmap di Windows o di testo). */
object EpsDecoder : Decoder {
    val NO_PREVIEW = UiText(R.string.photo_eps_no_preview)

    override fun accepts(input: Input, extension: String) = input.has(0, 0xc5, 0xd0, 0xd3, 0xc6) || input.has(0, "%!PS") && (extension == "eps" || "EPSF" in input.text(0, minOf(40, input.size.toInt())))

    override fun decode(job: Job): Pixels {
        val f = job.input
        f.little = true
        if (f.has(0, 0xc5, 0xd0, 0xd3, 0xc6)) {
            val (metafile, metafileSize, tiff, tiffSize) = List(4) { f.u32(12 + it * 4L) }
            if (tiffSize > 0) try {
                return TiffDecoder.decode(Job(Input(f.bytes(tiff, tiffSize)).also { it.deadline = f.deadline }, job.embedded, job.max))
            } catch (e: IOException) {
                // può esserci anche l'altra
            }
            if (metafileSize > 0) bitmap(f, metafile, metafile + metafileSize, job.max)?.let { return it }
        }
        return written(f, job.max) ?: throw PhotoException(NO_PREVIEW)
    }

    /** Dove comincia un PDF messo dentro il file, o null. */
    fun pdf(f: Input): Long? = find(f, "%PDF-", 0, f.size)

    /** La bitmap più grande fra quelle di un metafile WMF. */
    private fun bitmap(f: Input, from: Long, end: Long, max: Int): Pixels? {
        f.little = true
        var at = from + if (f.u32(from) == 0x9ac6cdd7L) 22 else 0
        at += f.u16(at + 2) * 2L
        var best: Pixels? = null
        while (at + 6 <= minOf(end, f.size)) {
            val size = f.u32(at) * 2
            if (size < 6) break
            // StretchDIBits, DibStretchBlt e DibBitBlt: cambia quanti numeri stanno prima della bitmap
            val skip = when (f.u16(at + 4)) { 0x0f43 -> 28; 0x0b41 -> 26; 0x0940 -> 22; else -> 0 }
            if (skip > 0) try {
                val p = Dib.decode(f, at + skip, max, false)
                if (best == null || p.argb.size > best.argb.size) best = p
            } catch (e: IOException) {
                // si guarda la prossima
            }
            f.little = true
            at += size
        }
        return best
    }

    /** L'anteprima EPSI: bit in esadecimale dentro i commenti. */
    private fun written(f: Input, max: Int): Pixels? {
        var at = find(f, "%%BeginPreview:", 0, minOf(f.size, 200_000)) ?: return null
        at += 15
        val line = StringBuilder()
        while (f.u8(at) != 10 && f.u8(at) != 13 && line.length < 80) line.append(f.u8(at++).toChar())
        val numbers = line.trim().split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
        if (numbers.size < 3 || numbers[2] !in setOf(1, 2, 4, 8)) return null
        val (width, height, bits) = numbers
        val raster = Raster(width, height, max)
        val end = find(f, "%%EndPreview", at, f.size) ?: f.size
        fun digit(): Int {
            while (at < end) Character.digit(f.u8(at++), 16).let { if (it >= 0) return it }
            throw IOException("fine dell'anteprima")
        }
        val top = (1 shl bits) - 1
        return raster.fill {
            for (y in 0 until height) {
                val bytes = IntArray((width * bits + 7) / 8) { digit() * 16 + digit() }
                for (x in 0 until width) row[x] = gray(255 - (bytes[x * bits / 8] shr (8 - bits - x * bits % 8) and top) * 255 / top)
                put(y)
            }
        }
    }

    private fun find(f: Input, text: String, from: Long, end: Long): Long? {
        val first = text[0].code
        for (at in from until minOf(end, f.size - text.length)) if (f.u8(at) == first && f.has(at, text)) return at
        return null
    }
}
