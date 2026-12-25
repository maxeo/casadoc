package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.word.model.Pictures
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterInputStream

/** Un pezzo di file dei disegni di Office (OfficeArt): il suo tipo e i byte che contiene, da [from] a [to]. */
internal class ArtRecord(val type: Int, val instance: Int, val container: Boolean, val from: Int, val to: Int) {
    companion object {
        /** I pezzi scritti di seguito in [data] da [from] a [to]; uno scritto male chiude la lettura. */
        fun list(data: ByteArray, from: Int, to: Int): List<ArtRecord> {
            val out = ArrayList<ArtRecord>()
            val end = minOf(to, data.size)
            var at = from
            while (at >= 0 && at + 8 <= end && out.size < MAX_RECORDS) {
                val head = data.u16(at)
                val length = data.i32(at + 4)
                if (length < 0 || length > end - at - 8) break
                out += ArtRecord(data.u16(at + 2), head shr 4, head and 0xF == 0xF, at + 8, at + 8 + length)
                at += 8 + length
            }
            return out
        }

        private const val MAX_RECORDS = 100_000
    }
}

/** Le immagini di un documento Word: di ognuna si ricorda dov'è, e si legge quando la pagina la chiede. */
internal class DocPictures(private val compound: CompoundFile) {
    private class Source(val stream: String, val offset: Long, val length: Int)

    private val all = ArrayList<Source>()

    /** L'indirizzo dell'immagine che sta in [stream] entro [length] byte da [offset]. */
    fun address(stream: String, offset: Long, length: Int): String? {
        if (offset < 0 || length <= 0 || all.size >= MAX_PICTURES) return null
        all += Source(stream, offset, length)
        return "res/picture-${all.size}"
    }

    fun resource(name: String): PageResource? {
        val source = name.removePrefix("picture-").toIntOrNull()?.let { all.getOrNull(it - 1) } ?: return null
        if (source.length > Pictures.MAX_BYTES) return null
        val data = read(source.stream, source.offset, source.length) ?: return null
        return picture(data, 0, data.size, 0)?.let(Pictures::resource)
    }

    /** I byte di un flusso da [offset], al più [length]; null se il flusso finisce prima. */
    fun read(stream: String, offset: Long, length: Int): ByteArray? {
        if (!compound.exists(stream)) return null
        compound.stream(stream).use { input ->
            var left = offset
            while (left > 0) left -= input.skip(left).also { if (it <= 0) return null }
            val out = ByteArray(minOf(length.toLong(), compound.size(stream) - offset).toInt().coerceAtLeast(0))
            var at = 0
            while (at < out.size) at += input.read(out, at, out.size - at).also { if (it < 0) return out.copyOf(at) }
            return out
        }
    }

    // la prima immagine che si trova, anche dentro i contenitori
    private fun picture(data: ByteArray, from: Int, to: Int, depth: Int): ByteArray? {
        if (depth > MAX_DEPTH) return null
        for (r in ArtRecord.list(data, from, to)) {
            val found = when {
                r.type == ENTRY && r.to - r.from > 36 -> picture(data, r.from + 36 + data.u8(r.from + 33), r.to, depth + 1)
                r.type in BLIPS -> blip(data, r)
                r.container -> picture(data, r.from, r.to, depth + 1)
                else -> null
            }
            if (found != null) return found
        }
        return null
    }

    private fun blip(data: ByteArray, r: ArtRecord): ByteArray? {
        // ci può essere una seconda impronta dell'immagine: lo dice l'ultimo bit
        val from = r.from + if (r.instance and 1 != 0) 32 else 16
        if (r.type !in METAFILES) return if (from + 1 >= r.to) null else data.copyOfRange(from + 1, r.to).let { if (r.type == DIB) Pictures.fromDib(it) else it }
        if (from + 34 >= r.to) return null
        val raw = data.copyOfRange(from + 34, r.to)
        if (data.u8(from + 32) != 0) return raw
        val out = ByteArrayOutputStream(raw.size * 3)
        InflaterInputStream(ByteArrayInputStream(raw)).use { input ->
            val buffer = ByteArray(1 shl 14)
            while (out.size() < Pictures.MAX_BYTES) out.write(buffer, 0, input.read(buffer).also { if (it < 0) return out.toByteArray() })
        }
        return null
    }

    companion object {
        /** Una voce dell'elenco delle immagini (BSE). */
        const val ENTRY = 0xF007
        private const val DIB = 0xF01F
        private val METAFILES = setOf(0xF01A, 0xF01B)
        private val BLIPS = METAFILES + setOf(0xF01D, 0xF02A, 0xF01E, DIB)
        private const val MAX_DEPTH = 6
        private const val MAX_PICTURES = 5000
    }
}
