package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.ooxml.Metafile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

/** Le immagini, in fila nel flusso «Pictures»: l'indice, che ne dice tipo e posto, sta nel documento. */
internal class PptPictures(private val container: CompoundFile, store: PptRecord?) {
    private class Entry(val kind: Int, val place: Long)

    private val entries = store?.children.orEmpty().map { r -> if (r.type == PptRecord.BLIP_ENTRY && r.size >= 32) Entry(r.u8(0), r.i32(28).toLong() and 0xFFFFFFFFL) else Entry(0, 0) }

    /** L'indirizzo dell'immagine [number], contando da uno; null se manca o non si può mostrare. */
    fun address(number: Int): String? = entries.getOrNull(number - 1)?.takeIf { it.kind in SHOWN && container.exists(STREAM) }?.let { "res/$PREFIX$number" }

    fun resource(name: String): PageResource? {
        val entry = name.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.toIntOrNull()?.let { entries.getOrNull(it - 1) } ?: return null
        val header = ByteArray(PptRecord.HEADER)
        val data = container.stream(STREAM).use { input ->
            if (!PptFile.skip(input, entry.place) || PptFile.fill(input, header) < header.size) return null
            val size = header.i32(4)
            if (size !in 17..MAX_BYTES || size > container.size(STREAM)) return null
            ByteArray(size).let { it.copyOf(PptFile.fill(input, it)) }
        }
        return try {
            picture(header.u16(2), header.u16(0) shr 4, data)
        } catch (e: IndexOutOfBoundsException) {
            null
        }
    }

    private fun picture(type: Int, instance: Int, data: ByteArray): PageResource? {
        // l'impronta del contenuto è scritta una volta, o due se l'istanza è dispari
        val ids = if (instance and 1 == 1) 32 else 16
        return when (type) {
            EMF, WMF -> {
                val packed = data[ids + 32].toInt() == 0
                val body = data.copyOfRange(ids + 34, data.size)
                val drawing = if (packed) inflate(body) else body
                val whole = if (type == WMF && drawing.size > 4 && drawing.i32(0) != PLACEABLE) placeable(data, ids) + drawing else drawing
                PageResource("image/svg+xml", (Metafile.toSvg(whole) ?: throw UnreadableException(tr(R.string.office_image_unreadable))).toByteArray())
            }
            JPEG, JPEG_CMYK -> PageResource("image/jpeg", data.copyOfRange(ids + 1, data.size))
            PNG -> PageResource("image/png", data.copyOfRange(ids + 1, data.size))
            DIB -> PageResource("image/bmp", bitmap(data.copyOfRange(ids + 1, data.size)))
            else -> null
        }
    }

    private fun inflate(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        try {
            InflaterInputStream(data.inputStream()).use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) throw UnreadableException(tr(R.string.office_image_too_large))
                }
            }
        } catch (e: java.io.IOException) {
            // un disegno tagliato si vede fin dove arriva
        }
        return out.toByteArray()
    }

    /** L'intestazione coi margini del disegno: nel ppt è tolta, e i margini stanno accanto. */
    private fun placeable(data: ByteArray, ids: Int): ByteArray {
        val b = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).putInt(PLACEABLE).putShort(0)
        for (i in 0..3) b.putShort(data.i32(ids + 4 + i * 4).toShort())
        // unità per pollice, dalla misura vera scritta in EMU
        val width = data.i32(ids + 12) - data.i32(ids + 4)
        val emu = data.i32(ids + 20)
        val inch = if (emu > 0) (width * 914_400L / emu).coerceIn(1, 30_000) else 1440
        return b.putShort(inch.toShort()).array()
    }

    /** Una bitmap senza la testata del file: vi si aggiunge, col posto dove cominciano i punti. */
    private fun bitmap(dib: ByteArray): ByteArray {
        val header = dib.i32(0)
        val old = header == 12
        val bits = dib.u16(if (old) 10 else 14)
        val used = if (old) 0 else dib.i32(32)
        val colors = if (used in 1..256) used else if (bits <= 8) 1 shl bits else 0
        val masks = if (!old && header == 40 && dib.i32(16) == 3) 12 else 0
        val offset = 14 + header + masks + colors * if (old) 3 else 4
        return ByteBuffer.allocate(14 + dib.size).order(ByteOrder.LITTLE_ENDIAN).put('B'.code.toByte()).put('M'.code.toByte()).putInt(14 + dib.size).putInt(0).putInt(offset).put(dib).array()
    }

    private companion object {
        const val STREAM = "Pictures"
        const val PREFIX = "immagine-"
        const val MAX_BYTES = 40 shl 20
        const val PLACEABLE = 0x9AC6CDD7.toInt()
        const val EMF = 0xF01A
        const val WMF = 0xF01B
        const val JPEG = 0xF01D
        const val PNG = 0xF01E
        const val DIB = 0xF01F
        const val JPEG_CMYK = 0xF02A

        /** I tipi dell'indice: EMF, WMF, JPEG, PNG, DIB. */
        val SHOWN = setOf(2, 3, 5, 6, 7, 0x12)
    }
}
