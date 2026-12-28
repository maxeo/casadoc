package net.maxeo.casadoc.convert.media

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Le tracce di un MP4 appena scritto dall'app, coi campioni come stanno nel file: serve a cambiargli contenitore. Quello che non si aspetta è [Unsupported]. */
internal class Mp4Samples(file: File) : Closeable {
    class Unsupported(message: String) : IOException(message)

    /** I tempi sono in microsecondi: [decoded] in fila, [shown] quando il campione si vede o si sente. */
    class Track(
        val video: Boolean, val codec: String, val setup: ByteArray, val width: Int, val height: Int, val rate: Int, val channels: Int,
        val sizes: IntArray, val offsets: LongArray, val decoded: LongArray, val shown: LongArray, val keys: BooleanArray, val end: Long,
    )

    private class Box(val type: String, val from: Long, val to: Long)

    private val f = RandomAccessFile(file, "r")
    val tracks: List<Track>

    init {
        try {
            val moov = boxes(0, f.length()).firstOrNull { it.type == "moov" } ?: throw Unsupported("moov")
            val head = need(moov, "mvhd")
            val scale = int(head.from + if (byte(head.from) == 1) 20 else 12)
            tracks = boxes(moov.from, moov.to).filter { it.type == "trak" }.mapNotNull { track(it, scale) }
        } catch (e: Exception) {
            f.close()
            throw if (e is IOException) e else Unsupported(e.toString())
        }
    }

    /** I byte del campione [i] di [t] in [into], che deve bastare. */
    fun read(t: Track, i: Int, into: ByteArray) {
        f.seek(t.offsets[i])
        f.readFully(into, 0, t.sizes[i])
    }

    override fun close() = f.close()

    private fun byte(at: Long) = f.run { seek(at); readUnsignedByte() }
    private fun short(at: Long) = f.run { seek(at); readUnsignedShort() }
    private fun int(at: Long) = f.run { seek(at); readInt().toLong() and 0xffffffffL }

    private fun boxes(from: Long, to: Long): List<Box> {
        val out = ArrayList<Box>()
        var at = from
        while (at + 8 <= to) {
            val short = int(at)
            val type = String(ByteArray(4).also(f::readFully), Charsets.ISO_8859_1)
            val head = if (short == 1L) 16 else 8
            val size = if (short == 1L) f.readLong() else if (short == 0L) to - at else short
            if (size < head || size > to - at) throw Unsupported(type)
            out += Box(type, at + head, at + size)
            at += size
        }
        return out
    }

    private fun find(box: Box, vararg path: String) = path.fold(box as Box?) { b, type -> b?.let { boxes(it.from, it.to).firstOrNull { x -> x.type == type } } }
    private fun need(box: Box, vararg path: String) = find(box, *path) ?: throw Unsupported(path.last())
    private fun content(b: Box) = ByteArray((b.to - b.from).toInt()).also { f.seek(b.from); f.readFully(it) }

    /** Una tabella: quanti elementi da [width] numeri, che devono starci davvero. */
    private fun table(b: Box, width: Int, head: Int = 4): IntArray {
        val count = int(b.from + head)
        if (count * width * 4 > b.to - b.from - head - 4) throw Unsupported(b.type)
        val bytes = ByteArray((count * width * 4).toInt()).also(f::readFully)
        return IntArray((count * width).toInt()).also { java.nio.ByteBuffer.wrap(bytes).asIntBuffer().get(it) }
    }

    private fun track(trak: Box, movie: Long): Track? {
        val media = need(trak, "mdia")
        val kind = String(content(need(media, "hdlr")), 8, 4, Charsets.ISO_8859_1)
        if (kind != "vide" && kind != "soun") return null
        val video = kind == "vide"
        val table = need(media, "minf", "stbl")
        val stsd = need(table, "stsd")
        if (int(stsd.from + 4) != 1L) throw Unsupported("stsd")
        val entry = boxes(stsd.from + 8, stsd.to).first()
        val header = need(trak, "tkhd")
        val matrix = header.from + if (byte(header.from) == 1) 52 else 40
        val setup: ByteArray
        var rate = 0
        var channels = 0
        if (video) {
            // girato o con punti non quadrati: Matroska lo direbbe in modi che non tutti leggono
            if (int(matrix) != 0x10000L || int(matrix + 4) != 0L || int(matrix + 12) != 0L || int(matrix + 16) != 0x10000L) throw Unsupported("tkhd")
            val inside = Box(entry.type, entry.from + 78, entry.to)
            find(inside, "pasp")?.let { if (int(it.from) != int(it.from + 4)) throw Unsupported("pasp") }
            setup = content(need(inside, when (entry.type) {
                "avc1", "avc3" -> "avcC"
                "hvc1", "hev1" -> "hvcC"
                else -> throw Unsupported(entry.type)
            }))
        } else {
            if (entry.type != "mp4a") throw Unsupported(entry.type)
            setup = aac(content(need(Box(entry.type, entry.from + if (short(entry.from + 8) == 1) 44 else 28, entry.to), "esds")))
            channels = short(entry.from + 16)
            rate = short(entry.from + 24)
        }
        val head = need(media, "mdhd")
        val scale = int(head.from + if (byte(head.from) == 1) 20 else 12)
        if (scale == 0L) throw Unsupported("mdhd")

        val stsz = need(table, "stsz")
        val same = int(stsz.from + 4).toInt()
        val sizes = if (same != 0) IntArray(int(stsz.from + 8).toInt()) { same } else table(stsz, 1, 8)
        val count = sizes.size
        val chunks = find(table, "stco")?.let { table(it, 1).map { n -> n.toLong() and 0xffffffffL } } ?: table(need(table, "co64"), 2).toList().chunked(2) { (a, b) -> a.toLong() shl 32 or (b.toLong() and 0xffffffffL) }
        val groups = table(need(table, "stsc"), 3)
        val offsets = LongArray(count)
        var n = 0
        var g = 0
        for ((c, chunk) in chunks.withIndex()) {
            while (g + 3 < groups.size && groups[g + 3] <= c + 1) g += 3
            var at = chunk
            for (k in 0 until groups[g + 1]) if (n < count) {
                offsets[n] = at
                at += sizes[n++]
            }
        }
        if (n < count) throw Unsupported("stsc")

        val shift = shift(trak, movie, scale)
        val decoded = LongArray(count)
        val shown = LongArray(count)
        fun runs(box: Box, each: (Int, Int) -> Unit) {
            val t = table(box, 2)
            var i = 0
            for (r in t.indices step 2) for (k in 0 until t[r]) if (i < count) each(i++, t[r + 1])
        }
        var time = 0L
        var last = 0L
        runs(need(table, "stts")) { i, d ->
            decoded[i] = time
            last = d.toLong() and 0xffffffffL
            time += last
        }
        decoded.copyInto(shown)
        find(table, "ctts")?.let { runs(it) { i, d -> shown[i] += d.toLong() } }
        for (i in 0 until count) {
            decoded[i] = (decoded[i] + shift) * 1_000_000 / scale
            shown[i] = (shown[i] + shift) * 1_000_000 / scale
        }
        val sync = find(table, "stss")?.let { table(it, 1) }
        val keys = BooleanArray(count) { sync == null }
        sync?.forEach { if (it in 1..count) keys[it - 1] = true }
        return Track(video, entry.type, setup, if (video) short(entry.from + 24) else 0, if (video) short(entry.from + 26) else 0, rate, channels,
            sizes, offsets, decoded, shown, keys, (shown.maxOrNull() ?: 0) + last * 1_000_000 / scale)
    }

    /** Di quanto si spostano i tempi per la lista dei tratti, nella scala della traccia: un vuoto all'inizio, e poi un tratto solo. */
    private fun shift(trak: Box, movie: Long, scale: Long): Long {
        val list = find(trak, "edts", "elst") ?: return 0
        val long = byte(list.from) == 1
        val t = table(list, if (long) 5 else 3)
        fun wide(i: Int) = t[i].toLong() shl 32 or (t[i + 1].toLong() and 0xffffffffL)
        val edits = List(t.size / if (long) 5 else 3) { i -> if (long) wide(i * 5) to wide(i * 5 + 2) else (t[i * 3].toLong() and 0xffffffffL) to t[i * 3 + 1].toLong() }
        val empty = edits.takeWhile { it.second < 0 }
        val real = edits.drop(empty.size)
        if (real.size > 1 || movie == 0L) throw Unsupported("elst")
        return empty.sumOf { it.first } * scale / movie - (real.firstOrNull()?.second ?: 0)
    }

    /** Le poche cifre con cui comincia un AAC, dentro le scatole di `esds`. */
    private fun aac(b: ByteArray): ByteArray {
        var at = 4
        fun open(tag: Int): Int {
            if (b[at++].toInt() != tag) throw Unsupported("esds")
            var size = 0
            do size = size shl 7 or (b[at].toInt() and 0x7f) while (b[at++] < 0)
            return size
        }
        open(3)
        val flags = b[at + 2].toInt()
        at += 3
        if (flags and 0x80 != 0) at += 2
        if (flags and 0x40 != 0) at += 1 + b[at]
        if (flags and 0x20 != 0) at += 2
        open(4)
        if (b[at].toInt() != 0x40 && b[at].toInt() != 0x67) throw Unsupported("mp4a")
        at += 13
        val size = open(5)
        return b.copyOfRange(at, at + size)
    }
}

/** Mette i campioni di un MP4 in un Matroska, senza ricomprimerli. */
internal object Mp4ToMkv {
    fun copy(from: File, to: File, step: (Long, Long) -> Unit) = Mp4Samples(from).use { mp4 ->
        val tracks = mp4.tracks.filter { it.sizes.isNotEmpty() }.sortedByDescending { it.video }
        if (tracks.count { it.video } != 1) throw Mp4Samples.Unsupported("tracce")
        // un MP4 può nascondere i primi fotogrammi, che servono solo a decodificare il primo che si vede; un Matroska no
        if (tracks.first().shown.any { it < 0 }) throw Mp4Samples.Unsupported("elst")
        MatroskaWriter(to, false, tracks.map {
            MatroskaWriter.Track(if (!it.video) "A_AAC" else if (it.codec.startsWith("avc")) "V_MPEG4/ISO/AVC" else "V_MPEGH/ISO/HEVC", it.setup, it.width, it.height, it.rate, it.channels)
        }).use { out ->
            val at = IntArray(tracks.size)
            val all = tracks.sumOf { it.sizes.size }.toLong()
            var done = 0L
            var buffer = ByteArray(1 shl 16)
            while (true) {
                val t = tracks.indices.filter { at[it] < tracks[it].sizes.size }.minByOrNull { tracks[it].decoded[at[it]] } ?: break
                val track = tracks[t]
                val i = at[t]++
                if (done++ % 32 == 0L) step(done, all)
                // la rincorsa dell'audio, prima dell'inizio, non si sente
                if (track.shown[i] < 0) continue
                if (track.sizes[i] > buffer.size) buffer = ByteArray(track.sizes[i] * 2)
                mp4.read(track, i, buffer)
                out.write(t, buffer, track.sizes[i], track.shown[i], track.keys[i])
            }
            out.finish(tracks.maxOf { it.end })
        }
    }
}
