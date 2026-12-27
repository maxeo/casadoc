package net.maxeo.casadoc.media

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.io.IOException

/** Un capitolo di un audiolibro; [start] in secondi. */
class Chapter(val start: Double, val title: String)

/**
 * Quello che serve della famiglia MP4 (mp4, m4b, mov, 3gp) e che il lettore non dice: i capitoli e i codec delle tracce. Si legge
 * saltando da una scatola all'altra, senza mai tenere il file in memoria.
 */
object Mp4 {
    private const val MAX_BOXES = 20_000
    private const val MAX_CHAPTERS = 2_000

    private class Box(val type: String, val from: Long, val to: Long)

    private class Track(val id: Int, val handler: String, val codec: String?, val chapters: List<Int>, val scale: Long, val table: List<Box>)

    /** Il codec (quattro lettere) della prima traccia video e della prima audio. */
    fun codecs(file: File): Pair<String?, String?> = codecs(file.content())

    fun codecs(file: Content): Pair<String?, String?> = read(file) { f ->
        val tracks = tracks(f)
        tracks.firstOrNull { it.handler == "vide" }?.codec to tracks.firstOrNull { it.handler == "soun" }?.codec
    } ?: (null to null)

    fun chapters(file: File): List<Chapter> = chapters(file.content())

    fun chapters(file: Content): List<Chapter> = read(file) { f ->
        val moov = boxes(f, 0, f.length()).firstOrNull { it.type == "moov" } ?: return@read emptyList()
        val nero = try {
            find(f, moov, "udta", "chpl")?.let { nero(f, it) }.orEmpty()
        } catch (e: IOException) {
            emptyList()
        }
        // i capitoli di Nero sono al più 255: se la traccia di QuickTime ne ha di più, vale quella
        val tracks = tracks(f)
        val wanted = tracks.flatMap { it.chapters }.toSet()
        val quick = tracks.firstOrNull { it.id in wanted && it.handler in setOf("text", "sbtl") }?.let { quickTime(f, it) }.orEmpty()
        if (quick.size > nero.size) quick else nero
    }.orEmpty()

    // un file rovinato non ha capitoli, e basta
    private fun <T> read(file: Content, block: (ContentInput) -> T): T? = try {
        file.input().use(block)
    } catch (e: IOException) {
        null
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    private fun boxes(f: ContentInput, from: Long, to: Long): List<Box> {
        val out = ArrayList<Box>()
        var at = from
        while (at + 8 <= to && out.size < MAX_BOXES) {
            f.seek(at)
            val short = f.readInt().toLong() and 0xffffffffL
            val type = text(f, 4)
            val head = if (short == 1L) 16 else 8
            val size = if (short == 1L) f.readLong() else if (short == 0L) to - at else short
            if (size < head || size > to - at) break
            out += Box(type, at + head, at + size)
            at += size
        }
        return out
    }

    private fun find(f: ContentInput, box: Box, vararg path: String): Box? =
        path.fold(box as Box?) { b, type -> b?.let { boxes(f, it.from, it.to).firstOrNull { x -> x.type == type } } }

    private fun tracks(f: ContentInput): List<Track> {
        val moov = boxes(f, 0, f.length()).firstOrNull { it.type == "moov" } ?: return emptyList()
        return boxes(f, moov.from, moov.to).filter { it.type == "trak" }.take(100).mapNotNull { trak ->
            val header = find(f, trak, "tkhd") ?: return@mapNotNull null
            f.seek(header.from)
            val long = f.readByte().toInt() == 1
            f.seek(header.from + if (long) 20 else 12)
            val id = f.readInt()
            val media = find(f, trak, "mdia") ?: return@mapNotNull null
            val handler = find(f, media, "hdlr")?.let { f.seek(it.from + 8); text(f, 4) } ?: return@mapNotNull null
            val scale = find(f, media, "mdhd")?.let {
                f.seek(it.from)
                val wide = f.readByte().toInt() == 1
                f.seek(it.from + if (wide) 20 else 12)
                f.readInt().toLong() and 0xffffffffL
            } ?: 0
            val table = find(f, media, "minf", "stbl")?.let { boxes(f, it.from, it.to) }.orEmpty()
            val codec = table.firstOrNull { it.type == "stsd" }?.takeIf { it.to - it.from >= 16 }?.let { f.seek(it.from + 12); text(f, 4) }
            val chapters = find(f, trak, "tref", "chap")?.let { b -> f.seek(b.from); List(((b.to - b.from) / 4).toInt().coerceAtMost(20)) { f.readInt() } }.orEmpty()
            Track(id, handler, codec, chapters, scale, table)
        }
    }

    private fun nero(f: ContentInput, b: Box): List<Chapter> {
        f.seek(b.from)
        if (f.readInt() ushr 24 != 0) f.readInt()
        return List(f.readUnsignedByte()) { i ->
            val start = f.readLong() / 1e7
            Chapter(start, title(text(f, f.readUnsignedByte(), Charsets.UTF_8), i))
        }
    }

    // una traccia di testo: ogni campione è il titolo di un capitolo, e comincia quando comincia il capitolo
    private fun quickTime(f: ContentInput, t: Track): List<Chapter> {
        if (t.scale <= 0) return emptyList()
        fun open(type: String) = t.table.firstOrNull { it.type == type }?.also { f.seek(it.from + 4) }
        open("stsz") ?: return emptyList()
        val same = f.readInt()
        val count = f.readInt().coerceIn(0, MAX_CHAPTERS)
        val sizes = IntArray(count) { if (same != 0) same else f.readInt() }
        open("stts") ?: return emptyList()
        val starts = LongArray(count)
        var time = 0L
        var n = 0
        repeat(f.readInt().coerceIn(0, MAX_CHAPTERS)) {
            val samples = f.readInt()
            val length = f.readInt().toLong() and 0xffffffffL
            for (i in 0 until samples) {
                if (n >= count) break
                starts[n++] = time
                time += length
            }
        }
        open("stsc") ?: return emptyList()
        val groups = List(f.readInt().coerceIn(0, MAX_CHAPTERS)) { (f.readInt() to f.readInt()).also { f.readInt() } }
        val wide = t.table.any { it.type == "co64" }
        open(if (wide) "co64" else "stco") ?: return emptyList()
        val chunks = LongArray(f.readInt().coerceIn(0, MAX_CHAPTERS)) { if (wide) f.readLong() else f.readInt().toLong() and 0xffffffffL }
        val out = ArrayList<Chapter>()
        for ((c, chunk) in chunks.withIndex()) {
            val per = groups.lastOrNull { it.first <= c + 1 }?.second ?: 1
            var at = chunk
            for (k in 0 until per) {
                val i = out.size
                if (i >= count) return out
                f.seek(at)
                val bytes = ByteArray(f.readUnsignedShort().coerceAtMost((sizes[i] - 2).coerceIn(0, 4096)))
                f.readFully(bytes)
                out += Chapter(starts[i] / t.scale.toDouble(), title(TextFiles.decode(bytes), i))
                at += sizes[i]
            }
        }
        return out
    }

    private fun title(text: String, i: Int) = text.filterNot { it.isISOControl() }.trim().ifEmpty { tr(R.string.media_chapter, i + 1) }

    private fun text(f: ContentInput, length: Int, charset: java.nio.charset.Charset = Charsets.ISO_8859_1) = String(ByteArray(length).also(f::readFully), charset)
}
