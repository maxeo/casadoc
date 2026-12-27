package net.maxeo.casadoc.photoedit.xcf

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Lost
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.Opened
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.psd.PsdNotes
import net.maxeo.casadoc.photoedit.zip.OwnData
import net.maxeo.casadoc.retouch.Affine
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.stream.IntStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs

/** Apre un file di GIMP, di qualunque versione. Dentro non c'è un'immagine composta: vale quella che viene dai livelli. */
internal class XcfOpener(private val file: File, private val store: PixelStore, private val progress: (Float) -> Unit = {}) {
    private lateinit var f: Input
    private val lost = LinkedHashSet<Lost>()
    private var version = 0
    private var points = 0L

    /** Quanti byte prende un puntatore. */
    private var long = false
    private var base = 0
    private var compression = 0
    private var colors = IntArray(0)

    /** Byte per valore, se è un numero con la virgola, e se è luce vera invece di un valore da schermo. */
    private var wide = 1
    private var real = false
    private var linear = false

    /** Un livello come sta nel file: i punti si leggono solo dopo aver letto tutti gli altri dati. */
    private class Record(val width: Int, val height: Int, val name: String, val properties: Map<Int, Pair<Long, Long>>, val points: Long, val mask: Long)

    fun open(): Opened = Input(file).use { input ->
        f = input
        if (!f.has(0, "gimp xcf ")) throw IOException("non è un XCF")
        val name = f.text(9, 4)
        version = if (name == "file") 0 else name.removePrefix("v").toIntOrNull() ?: throw IOException("versione")
        long = version >= 11
        var at = 14L
        val (w, h) = f.u32(at) to f.u32(at + 4)
        if (w !in 1..300_000 || h !in 1..300_000 || w * h > 600_000_000) throw IOException("misure")
        base = f.u32(at + 8).toInt()
        at += 12
        if (version >= 4) {
            precision(f.u32(at).toInt())
            at += 4
        }
        val (properties, after) = properties(at)
        properties[Xcf.COMPRESSION]?.let { (from, _) -> compression = f.u8(from) }
        properties[Xcf.COLORMAP]?.let { (from, _) -> colors = IntArray(f.u32(from).coerceAtMost(256).toInt()) { i -> f.u8(from + 4 + i * 3) or (f.u8(from + 5 + i * 3) shl 8) or (f.u8(from + 6 + i * 3) shl 16) } }
        val density = properties[Xcf.RESOLUTION]?.let { (from, _) -> f.f32(from) }?.takeIf { it in 1f..30_000f } ?: 72f
        val profile = parasites(properties)[Xcf.PROFILE]?.let { String(it, Charsets.ISO_8859_1).replace("\u0000", "") }
        val p3 = profile != null && "Display P3" in profile
        // un profilo che non è uno di quelli soliti: i colori si leggono come sRGB
        if (profile != null && !p3 && !profile.contains("sRGB", true)) lost += Lost.COLORS
        val pointers = pointers(after, 4000)
        // dopo i livelli ci sono i canali in più, che qui non servono
        if (pointer(after + (pointers.size + 1) * step) != 0L) lost += Lost.CHANNELS
        val records = pointers.map(::record)
        progress(0.05f)
        ours(records, w.toInt(), h.toInt())?.let { return Opened(it, emptySet(), null) }
        points = 0
        val layers = tree(records)
        progress(1f)
        if (layers.isEmpty()) throw IOException("nessuna immagine")
        Opened(PhotoProject(w.toInt(), h.toInt(), layers, p3, density), lost, null)
    }

    private fun precision(v: Int) {
        val (size, kind) = when {
            version == 4 -> listOf(1 to 150, 2 to 150, 4 to 100, 2 to 500, 4 to 600).getOrNull(v) ?: throw IOException("valori")
            v < 200 -> 1 to v
            v < 300 -> 2 to v
            v < 400 -> 4 to v
            v < 600 -> 2 to v
            v < 700 -> 4 to v
            else -> 8 to v
        }
        wide = size
        real = kind >= 500
        linear = kind % 100 == 0
        if (size > 1) lost += Lost.DEPTH
    }

    private val step get() = if (long) 8 else 4
    private fun pointer(at: Long): Long = if (long) f.s64(at) else f.u32(at)

    /** I puntatori da [at] fino allo zero. */
    private fun pointers(at: Long, most: Int): List<Long> {
        val out = ArrayList<Long>()
        while (true) {
            val v = pointer(at + out.size.toLong() * step)
            if (v == 0L) return out
            if (v !in 0 until f.size || out.size == most) throw IOException("puntatore")
            out += v
        }
    }

    /** Dove sta ogni proprietà e quanto è lunga, e dove finisce l'elenco. */
    private fun properties(from: Long): Pair<Map<Int, Pair<Long, Long>>, Long> {
        val out = HashMap<Int, Pair<Long, Long>>()
        var at = from
        while (true) {
            val kind = f.u32(at).toInt()
            var size = f.u32(at + 4)
            at += 8
            if (kind == Xcf.END) return out to at
            // le prime versioni sbagliavano a scrivere quanto è lunga la tavolozza
            if (kind == Xcf.COLORMAP) size = 4 + f.u32(at) * 3
            if (size > f.size - at) throw IOException("proprietà")
            out.putIfAbsent(kind, at to size)
            at += size
        }
    }

    private fun string(at: Long): Pair<String, Long> {
        val n = f.u32(at)
        if (n > 1 shl 20) throw IOException("testo")
        return (if (n == 0L) "" else f.bytes(at + 4, n - 1).toString(Charsets.UTF_8)) to at + 4 + n
    }

    /** I dati aggiunti a un'immagine o a un livello, per nome. */
    private fun parasites(p: Map<Int, Pair<Long, Long>>): Map<String, ByteArray> {
        val (from, size) = p[Xcf.PARASITES] ?: return emptyMap()
        val out = HashMap<String, ByteArray>()
        var at = from
        while (at < from + size) {
            val (name, next) = string(at)
            val n = f.u32(next + 4)
            if (n > f.size - next) throw IOException("dati")
            out[name] = f.bytes(next + 8, minOf(n, 1L shl 22))
            at = next + 8 + n
        }
        return out
    }

    private fun record(at: Long): Record {
        val (w, h) = f.u32(at) to f.u32(at + 4)
        if (w !in 1..600_000 || h !in 1..600_000) throw IOException("misure")
        val (name, from) = string(at + 12)
        val (p, after) = properties(from)
        // dopo la maschera, nelle versioni nuove, ci sono i filtri del livello
        if (version >= 20 && pointer(after + 2 * step) != 0L) lost += Lost.EFFECTS
        return Record(w.toInt(), h.toInt(), name, p, pointer(after), pointer(after + step))
    }

    private fun int(r: Record, kind: Int) = r.properties[kind]?.let { f.s32(it.first) }

    // ---------------------------------------------------------------- i livelli

    private class Node(val record: Record?, val index: Int) {
        val inside = java.util.TreeMap<Int, Node>()
    }

    /** I livelli dal più basso, ognuno nel suo gruppo. */
    private fun tree(records: List<Record>): List<Layer> {
        val top = Node(null, -1)
        records.forEachIndexed { i, r ->
            val path = r.properties[Xcf.PATH]?.let { (from, size) -> List((size / 4).coerceAtMost(60).toInt()) { f.s32(from + it * 4) } }
            val parent = path?.dropLast(1)?.fold(top as Node?) { n, k -> n?.inside?.get(k) } ?: top
            // chi non dice il suo posto viene dopo quelli di prima
            val place = path?.last()?.takeIf { parent !== top && it !in parent.inside } ?: ((parent.inside.lastEntry()?.key ?: -1) + 1)
            parent.inside[place] = Node(r, i)
        }
        return layers(top, records.size)
    }

    private fun layers(n: Node, total: Int): List<Layer> = n.inside.values.reversed().mapNotNull { child ->
        val l = layer(child, total)
        progress(0.05f + 0.95f * (1 - child.index.toFloat() / total))
        l
    }

    private fun layer(n: Node, total: Int): Layer? {
        val r = n.record!!
        val (x, y) = r.properties[Xcf.OFFSETS]?.let { (from, _) -> f.s32(from) to f.s32(from + 4) } ?: (0 to 0)
        if (abs(x) > 1_000_000 || abs(y) > 1_000_000) throw IOException("posto")
        val place = Affine.move(x.toDouble(), y.toDouble())
        val mode = int(r, Xcf.MODE) ?: 0
        val (blend, exact) = Xcf.blend(mode)
        val opacity = (r.properties[Xcf.FLOAT_OPACITY]?.let { f.f32(it.first) }?.takeIf { it.isFinite() } ?: ((int(r, Xcf.OPACITY) ?: 255) / 255f)).coerceIn(0f, 1f)
        val visible = int(r, Xcf.VISIBLE) != 0
        // i modi nuovi fondono la luce vera se non dicono altro: qui si fondono sempre i valori come si vedono
        fun light(kind: Int) = mode >= 23 && mode != Xcf.THROUGH && r.properties[kind] != null && abs(int(r, kind)!!) == 1
        if (visible && (!exact || blend != Blend.NORMAL && light(Xcf.BLEND_SPACE) || opacity < 0.999f && light(Xcf.COMPOSITE_SPACE))) lost += Lost.BLENDING
        val content = if (Xcf.GROUP in r.properties) layers(n, total).ifEmpty { return null }.let { Group(it, mode == Xcf.THROUGH) } else {
            if (parasites(r.properties).keys.any { it == Xcf.TEXT }) lost += Lost.TEXT
            val pixels = try {
                pixels(r, null)
            } catch (e: IOException) {
                lost += Lost.DAMAGED
                return null
            }
            Picture(pixels, place)
        }
        val mask = r.mask.takeIf { it != 0L }?.let { at ->
            try {
                val m = channel(at)
                Mask(pixels(m, 1), place, 0, int(r, Xcf.APPLY_MASK) != 0)
            } catch (e: IOException) {
                lost += Lost.DAMAGED
                null
            }
        }
        return Layer(Edits.newId(), r.name.take(200), content, opacity, blend, visible, int(r, Xcf.LOCK_CONTENT) == 1, mask = mask)
    }

    private fun channel(at: Long): Record {
        if (at !in 0 until f.size) throw IOException("puntatore")
        val (w, h) = f.u32(at) to f.u32(at + 4)
        if (w !in 1..600_000 || h !in 1..600_000) throw IOException("misure")
        val (name, from) = string(at + 8)
        val (p, after) = properties(from)
        return Record(w.toInt(), h.toInt(), name, p, pointer(after), 0)
    }

    // ---------------------------------------------------------------- i punti

    /** I punti di [r]; con [mask] un valore solo per punto. */
    private fun pixels(r: Record, mask: Int?): PixelRef {
        val at = r.points
        if (at !in 1 until f.size) throw IOException("punti")
        val (w, h) = r.width to r.height
        if (f.u32(at) != w.toLong() || f.u32(at + 4) != h.toLong()) throw IOException("punti")
        val bytes = f.u32(at + 8).toInt()
        val channels = bytes / wide
        if (channels !in 1..4 || channels * wide != bytes || mask != null && channels != 1) throw IOException("valori")
        points += w.toLong() * h
        if (points > 1_500_000_000L) throw IOException("troppi punti")
        val level = pointer(at + 12)
        if (level !in 1 until f.size || f.u32(level) != w.toLong() || f.u32(level + 4) != h.toLong()) throw IOException("punti")
        val s = Xcf.SIDE
        val across = (w + s - 1) / s
        val color = Color(channels, mask != null)
        return store.create(w, h, if (mask != null) 1 else 4).use { out ->
            val band = IntArray(w * s)
            for (y in 0 until h step s) {
                val rows = minOf(s, h - y)
                // un riquadro compresso non può venire più lungo di così
                val packed = List(across) { x ->
                    val from = pointer(level + 8 + (y / s * across.toLong() + x) * step)
                    if (from == 0L) null else if (from !in 0 until f.size) throw IOException("puntatore") else f.bytes(from, minOf(f.size - from, minOf(s, w - x * s) * rows * bytes * 3L / 2 + 256))
                }
                val broken = java.util.concurrent.atomic.AtomicBoolean()
                IntStream.range(0, across).parallel().forEach { x ->
                    val tile = minOf(s, w - x * s)
                    val b = packed[x]
                    val raw = try {
                        if (b == null) ByteArray(tile * rows * bytes) else plain(b, tile * rows, bytes)
                    } catch (e: IOException) {
                        broken.set(true)
                        ByteArray(tile * rows * bytes)
                    }
                    var i = 0
                    for (r0 in 0 until rows) for (to in r0 * w + x * s until r0 * w + x * s + tile) {
                        band[to] = color.of(raw, i)
                        i += bytes
                    }
                }
                if (broken.get()) lost += Lost.DAMAGED
                out.rows(band, rows)
            }
            out.finish()
        }
    }

    private fun plain(b: ByteArray, count: Int, bytes: Int): ByteArray {
        val size = count * bytes
        return when (compression) {
            0 -> if (b.size < size) throw IOException("riquadro") else b
            1 -> runs(b, count, bytes)
            2 -> {
                val out = ByteArray(size)
                val i = Inflater()
                try {
                    i.setInput(b)
                    var n = 0
                    while (n < size) n += i.inflate(out, n, size - n).also { if (it <= 0) throw IOException("riquadro") }
                } catch (e: DataFormatException) {
                    throw IOException(e)
                } finally {
                    i.end()
                }
                out
            }
            else -> throw IOException("compressione")
        }
    }

    /** Un byte di ogni punto per volta: prima tutti i primi, poi tutti i secondi. */
    private fun runs(b: ByteArray, count: Int, bytes: Int): ByteArray {
        val out = ByteArray(count * bytes)
        var at = 0
        fun next() = if (at < b.size) b[at++].toInt() and 255 else throw IOException("riquadro")
        for (c in 0 until bytes) {
            var n = 0
            while (n < count) {
                val v = next()
                val same = v < 128
                var length = if (same) v + 1 else 256 - v
                if (v == 127 || v == 128) length = next() * 256 + next()
                if (length > count - n || length == 0) throw IOException("riquadro")
                if (same) {
                    val x = next().toByte()
                    repeat(length) { out[n++ * bytes + c] = x }
                } else repeat(length) { out[n++ * bytes + c] = next().toByte() }
            }
        }
        return out
    }

    /** Da come sono scritti i punti a come li teniamo. */
    private inner class Color(private val channels: Int, private val mask: Boolean) {
        // i valori a 8 e 16 bit si convertono una volta sola
        private val table = if (real || wide > 2 || !linear || mask) null else IntArray(if (wide == 1) 256 else 65536) { Xcf.byte(Xcf.shown(it / (if (wide == 1) 255f else 65535f))) }

        // fino alla versione 11 i numeri lunghi sono scritti dal byte più basso
        private fun bits(b: ByteArray, at: Int): Long {
            var v = 0L
            for (i in 0 until wide) v = v shl 8 or (b[at + if (version >= 12) i else wide - 1 - i].toLong() and 255)
            return v
        }

        private fun value(b: ByteArray, at: Int, color: Boolean): Int {
            if (wide == 1) return (b[at].toInt() and 255).let { if (color && table != null) table[it] else it }
            val v = bits(b, at)
            if (!real && wide == 2) return if (color && table != null) table[v.toInt()] else (v.toInt() * 255 + 32767) / 65535
            val x = when {
                !real -> (v / 4294967295.0).toFloat()
                wide == 2 -> Xcf.half(v.toInt())
                wide == 4 -> Float.fromBits(v.toInt())
                else -> Double.fromBits(v).toFloat()
            }.let { if (it.isFinite()) it else 0f }
            return Xcf.byte(if (color && linear) Xcf.shown(x) else x)
        }

        fun of(b: ByteArray, at: Int): Int {
            val first = value(b, at, !mask)
            if (mask) return first
            val alpha = if (channels % 2 == 0) value(b, at + (channels - 1) * wide, false) else 255
            val rgb = when {
                base == 2 -> colors.getOrElse(b[at].toInt() and 255) { 0 }
                channels < 3 -> first * 0x10101
                else -> first or (value(b, at + wide, true) shl 8) or (value(b, at + 2 * wide, true) shl 16)
            }
            return rgb or (alpha shl 24)
        }
    }

    // ---------------------------------------------------------------- i nostri dati

    /** Il progetto com'era, se il file l'abbiamo scritto noi e nessuno l'ha cambiato. */
    private fun ours(records: List<Record>, width: Int, height: Int): PhotoProject? = try {
        val n = if (f.size < XcfNotes.SIZE) null else XcfNotes.read(f.bytes(f.size - XcfNotes.SIZE, XcfNotes.SIZE.toLong()))
        val until = f.size - XcfNotes.SIZE
        if (n == null || n.end !in 0..until || n.points !in n.end..until || n.points - n.end > Input.MAX_PIECE / 4 || RandomAccessFile(file, "r").use { PsdNotes.sum(it, 0, n.end) } != n.sum) null else {
            val was = LinkedHashSet(lost)
            val p = OwnData.restore(Json.parse(f.bytes(n.end, n.points - n.end).toString(Charsets.UTF_8)) as JsonObject, width, height) { place, r ->
                fun number(name: String) = (place[name] as? JsonNumber)?.raw?.toLongOrNull()
                val layer = number("layer")
                if (layer != null) pixels(records[layer.toInt()], null) else {
                    val (at, size) = n.points + number("at")!! to number("size")!!
                    if (at < n.points || size < 0 || at + size > until) throw IOException("punti")
                    store.adopt(r) { target -> target.outputStream().use { out -> f.stream(at, size).copyTo(out, 1 shl 16) } }
                }
            }
            p.takeIf { lost == was }
        }
    } catch (e: Exception) {
        // dati nostri rovinati: ci sono sempre i livelli del file
        null
    }
}
