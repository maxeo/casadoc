package net.maxeo.casadoc.webedit

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Raddrizza per i browser gli MP4 a pezzi di Media3 (1.9.5): lì i dati si contano dall'inizio del file e di un pezzo non si dice quando comincia, e MSE rifiuta
 * tutt'e due le cose. Ogni `tfhd` diventa relativo al suo `moof`, e dopo c'è un `tfdt` col tempo del primo campione, che dà [sample].
 */
internal class Fragments(private val out: (ByteArray) -> Unit) : OutputStream() {
    private val held = ByteArrayOutputStream()
    private val scales = HashMap<Int, Long>()
    private val times = HashMap<Int, ArrayDeque<Long>>()

    /** Un campione della traccia [track], contata da 1, a [time] microsecondi: si chiama prima di darlo al muxer. */
    fun sample(track: Int, time: Long) {
        times.getOrPut(track) { ArrayDeque() } += time
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        held.write(b, off, len)
        val all = held.toByteArray()
        val data = ByteBuffer.wrap(all)
        var at = 0
        while (at + 8 <= all.size) {
            val size = data.getInt(at)
            if (size < 8 || at + size > all.size) break
            when (name(data, at)) {
                "moov" -> scales(data, at, size)
                "moof" -> {
                    out(moof(data, at, size))
                    at += size
                    continue
                }
            }
            out(all.copyOfRange(at, at + size))
            at += size
        }
        held.reset()
        held.write(all, at, all.size - at)
    }

    private fun name(b: ByteBuffer, at: Int) = String(ByteArray(4) { b.get(at + 4 + it) }, Charsets.ISO_8859_1)

    private inline fun boxes(b: ByteBuffer, from: Int, to: Int, each: (String, Int, Int) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            val size = b.getInt(at)
            check(size >= 8)
            each(name(b, at), at, size)
            at += size
        }
    }

    private fun scales(b: ByteBuffer, moov: Int, length: Int) = boxes(b, moov + 8, moov + length) { trak, at, size ->
        if (trak != "trak") return@boxes
        var id = 0
        boxes(b, at + 8, at + size) { n, a, s ->
            // la versione 1 ha i tempi lunghi il doppio
            if (n == "tkhd") id = b.getInt(a + if (b.get(a + 8).toInt() == 1) 28 else 20)
            if (n == "mdia") boxes(b, a + 8, a + s) { m, x, _ -> if (m == "mdhd") scales[id] = b.getInt(x + if (b.get(x + 8).toInt() == 1) 28 else 20).toLong() }
        }
    }

    private fun moof(b: ByteBuffer, moof: Int, length: Int): ByteArray {
        var tracks = 0
        boxes(b, moof + 8, moof + length) { n, _, _ -> if (n == "traf") tracks++ }
        // via 8 byte da ogni tfhd, 20 in più per il suo tfdt
        val more = tracks * 12
        val to = ByteBuffer.allocate(length + more)
        to.putInt(length + more).put("moof".toByteArray())
        boxes(b, moof + 8, moof + length) { n, at, size ->
            if (n != "traf") return@boxes copy(b, at, size, to)
            to.putInt(size + 12).put("traf".toByteArray())
            var id = 0
            boxes(b, at + 8, at + size) { m, a, s ->
                when (m) {
                    "tfhd" -> {
                        check(b.getInt(a + 8) == 1 && s == 24) { "tfhd inatteso" }
                        id = b.getInt(a + 12)
                        to.putInt(16).put("tfhd".toByteArray()).putInt(0x020000).putInt(id)
                        val time = checkNotNull(times[id]?.firstOrNull()) { "nessun campione per $id" }
                        to.putInt(20).put("tfdt".toByteArray()).putInt(1 shl 24).putLong(maxOf(0, time) * checkNotNull(scales[id]) / 1_000_000)
                    }
                    "trun" -> {
                        val start = to.position()
                        copy(b, a, s, to)
                        to.putInt(start + 16, b.getInt(a + 16) + more)
                        repeat(b.getInt(a + 12)) { times[id]?.removeFirstOrNull() }
                    }
                    else -> copy(b, a, s, to)
                }
            }
        }
        return to.array()
    }

    private fun copy(b: ByteBuffer, at: Int, size: Int, to: ByteBuffer) {
        to.put(b.array(), at, size)
    }
}
