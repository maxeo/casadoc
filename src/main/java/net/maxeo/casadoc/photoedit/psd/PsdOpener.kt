package net.maxeo.casadoc.photoedit.psd

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.Psd
import net.maxeo.casadoc.photo.decode.PsdInks
import net.maxeo.casadoc.photo.decode.PsdLayer
import net.maxeo.casadoc.photo.decode.PsdLayers
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Content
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
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.photoedit.STILL
import net.maxeo.casadoc.photoedit.Tags
import net.maxeo.casadoc.retouch.Affine
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.abs

/** Apre un PSD o un PSB coi suoi livelli, i cui punti vanno in [store]. Il file può venire da chiunque: quello che non torna ferma tutto con un'eccezione, o si salta. */
class PsdOpener(private val file: File, private val store: PixelStore, private val progress: (Float) -> Unit = {}) {
    private class Block(val at: Long, val size: Long)
    private class Shape(val left: Int, val top: Int, val width: Int, val height: Int)

    private class Record(
        val shape: Shape, val channels: List<Pair<Int, Long>>, val blend: String, val opacity: Float, val fill: Float, val clipped: Boolean, val hidden: Boolean, val name: String,
        val mask: Shape?, val outside: Int, val maskOn: Boolean, val blocks: Map<String, Block>,
    ) {
        val places = HashMap<Int, Pair<Long, Long>>()
    }

    private val lost = LinkedHashSet<Lost>()
    private lateinit var f: Input
    private lateinit var psd: Psd
    private var points = 0L

    fun open(): Opened = Input(file).use { input ->
        f = input
        psd = Psd(input)
        val records = try {
            psd.layers.start()?.let(::records).orEmpty()
        } catch (e: IOException) {
            lost += Lost.DAMAGED
            emptyList()
        }
        ours(records)?.let { return Opened(it, emptySet(), null) }
        if (psd.depth > 8) lost += Lost.DEPTH
        if (psd.mode !in setOf(1, 3, 8)) lost += Lost.COLORS
        // canali in più: tinte piatte, o selezioni salvate
        if (1006 in psd.resources && f.u16(12) > psd.colors.count + 1) lost += Lost.CHANNELS
        val wide = psd.resources[1039]?.let { (at, size) -> f.bytes(at, minOf(size, 4096)).filter { it != 0.toByte() }.toByteArray().toString(Charsets.ISO_8859_1).contains("Display P3") } == true
        val density = psd.resources[1005]?.let { (at, size) -> if (size >= 8) f.u32(at) / 65536f else null }?.takeIf { it in 1f..30_000f } ?: 72f
        val whole = if (psd.hasComposite && psd.layersEnd + 2 < f.size && holds(f.u16(psd.layersEnd), f.size - psd.layersEnd - 2, psd.width, psd.height * psd.colors.count)) try { whole() } catch (e: IOException) { null } else null
        progress(0.3f)
        val layers = tree(records)
        // senza livelli, o con livelli che non dicono niente, resta l'immagine intera
        val all = layers.ifEmpty { listOf(Layer(Edits.newId(), "", Picture(whole ?: throw IOException("nessuna immagine")))) }
        progress(1f)
        Opened(PhotoProject(psd.width, psd.height, all, wide, density), lost, whole.takeIf { layers.isNotEmpty() })
    }

    private fun long(at: Long) = if (psd.large) f.s64(at) else f.u32(at)

    // ---------------------------------------------------------------- l'elenco dei livelli

    private fun records(from: Long): List<Record> {
        val wide = if (psd.large) 8 else 4
        val count = abs(f.s16(from))
        if (count > MOST) throw IOException("troppi livelli")
        var p = from + 2
        fun shape(at: Long): Shape {
            val (top, left, bottom, right) = List(4) { f.s32(at + it * 4) }
            if (listOf(top, left, bottom, right).any { abs(it.toLong()) > 3_000_000 }) throw IOException("misure")
            return Shape(left, top, maxOf(0, right - left), maxOf(0, bottom - top))
        }
        val all = List(count) {
            val shape = shape(p)
            val n = f.u16(p + 16)
            if (n > 60) throw IOException("canali")
            p += 18
            val channels = List(n) { i -> f.s16(p + i * (2L + wide)) to long(p + i * (2L + wide) + 2) }
            if (channels.any { it.second !in 0..f.size }) throw IOException("canali")
            p += n * (2L + wide)
            if (!f.has(p, "8BIM")) throw IOException("livello")
            val blend = f.text(p + 4, 4)
            val opacity = f.u8(p + 8)
            val clipped = f.u8(p + 9) != 0
            val flags = f.u8(p + 10)
            val extra = p + 16
            val end = extra + f.u32(p + 12)
            if (end > f.size) throw IOException("livello")
            val maskSize = f.u32(extra)
            val masked = maskSize >= 18
            var q = extra + 4 + maskSize
            q += 4 + f.u32(q)
            var name = f.text(q + 1, f.u8(q))
            q += (f.u8(q) + 4) / 4 * 4
            val blocks = LinkedHashMap<String, Block>()
            while (q + 12 <= end && (f.has(q, "8BIM") || f.has(q, "8B64"))) {
                val key = f.text(q + 4, 4)
                val long = psd.large && key in PsdLayers.LONG
                val size = if (long) f.s64(q + 8) else f.u32(q + 8)
                val data = q + if (long) 16 else 12
                if (size < 0 || data + size > end) break
                blocks[key] = Block(data, size)
                q = data + size + (size and 1)
            }
            blocks["luni"]?.let { b -> f.u32(b.at).let { n -> if (n in 1..2000 && 4 + n * 2 <= b.size) name = String(CharArray(n.toInt()) { f.u16(b.at + 4 + it * 2L).toChar() }).trimEnd('\u0000') } }
            val fill = blocks["iOpa"]?.let { f.u8(it.at) } ?: 255
            p = end
            Record(shape, channels, blend, opacity / 255f, fill / 255f, clipped, flags and 2 != 0, name.take(200),
                if (masked) shape(extra + 4) else null, if (masked) f.u8(extra + 20) else 0, !masked || f.u8(extra + 21) and 2 == 0, blocks)
        }
        for (r in all) for ((id, size) in r.channels) {
            r.places[id] = p to size
            p += size
        }
        return all
    }

    // ---------------------------------------------------------------- i livelli

    private fun tree(records: List<Record>): List<Layer> {
        val stack = ArrayDeque(listOf(ArrayList<Layer>()))
        for ((i, r) in records.withIndex()) {
            val divider = (r.blocks["lsct"] ?: r.blocks["lsdk"])?.takeIf { it.size >= 4 }
            when (divider?.let { f.s32(it.at) } ?: 0) {
                3 -> stack.addLast(ArrayList())
                1, 2 -> {
                    val inside = if (stack.size > 1) stack.removeLast() else ArrayList()
                    val key = if (divider!!.size >= 12) f.text(divider.at + 8, 4) else r.blend
                    // il gruppo di una tavola da disegno ritaglia quello che contiene
                    if (r.blocks.keys.any { it == "artb" || it == "artd" }) lost += Lost.SHAPES
                    if (inside.isNotEmpty()) stack.last() += layer(r, Group(settled(inside), key == "pass"), if (key == "pass") Blend.NORMAL.key else key)
                }
                else -> content(r)?.let { stack.last() += layer(r, it, r.blend) }
            }
            progress(0.3f + 0.7f * (i + 1) / records.size)
        }
        // un gruppo mai chiuso: i suoi livelli restano, fuori da ogni gruppo
        while (stack.size > 1) stack.removeLast().let { stack.last() += it }
        return settled(stack.last())
    }

    private fun settled(all: List<Layer>) = if (all.firstOrNull()?.clipped == true) listOf(all[0].copy(clipped = false)) + all.drop(1) else all

    private fun layer(r: Record, content: Content, key: String): Layer {
        if (r.blocks.keys.any { it in EFFECTS }) lost += Lost.EFFECTS
        val blend = Blend.of(key) ?: Blend.NORMAL.also { lost += Lost.BLENDING }
        val locks = r.blocks["lspf"]?.takeIf { it.size >= 4 }?.let { f.s32(it.at) } ?: 0
        return Layer(Edits.newId(), r.name, content, r.opacity, blend, !r.hidden, locks < 0 || locks and 6 == 6, r.clipped, mask(r), r.fill, r.blocks["lclr"]?.takeIf { it.size >= 2 }?.let { Tags.known(f.u16(it.at)) } ?: 0)
    }

    private fun content(r: Record): Content? {
        for (k in r.blocks.keys) when (k) {
            "TySh", "tySh" -> lost += Lost.TEXT
            "SoLd", "SoLE", "PlLd", "plLd" -> lost += Lost.SMART
            "vmsk", "vsms", "vogk" -> lost += Lost.SHAPES
        }
        val key = r.blocks.keys.firstOrNull { it in PsdAdjustments.KEYS }
        if (key != null && key !in FILLS) {
            val b = r.blocks.getValue(key)
            val a = runCatching { PsdAdjustments.read(f, key, b.at, b.size, r.blocks["CgEd"]?.at) }.getOrNull()
            if (a == null) lost += Lost.ADJUSTMENTS
            return a?.let(::Adjust)
        }
        if (key != null) lost += Lost.SHAPES
        val at = cut(r.shape)
        if (at == null) {
            // un colore pieno può non avere i suoi punti
            val color = r.blocks["SoCo"]?.let { b -> runCatching { Descriptor.color(Descriptor.read(f, b.at + 4)) }.getOrNull() } ?: return null
            return Picture(store.create(psd.width, psd.height).use { w ->
                val line = IntArray(psd.width) { color }
                repeat(psd.height) { w.rows(line, 1) }
                w.finish()
            })
        }
        if (!holds(r, if (r.places[0] == null) -1 else 0, r.shape)) {
            lost += Lost.DAMAGED
            return null
        }
        return Picture(color(r, at), Affine.move(at.left.toDouble(), at.top.toDouble()))
    }

    /** Il canale [id] può davvero contenere tutti i punti che dice: un file finto promette miliardi di punti in pochi byte. */
    private fun holds(r: Record, id: Int, s: Shape): Boolean {
        val (at, size) = r.places[id] ?: return true
        return size <= 2 || holds(f.u16(at), size - 2, s.width, s.height)
    }

    private fun holds(compression: Int, size: Long, width: Int, height: Int): Boolean = size >= when (compression) {
        0 -> width.toLong() * height * psd.depth / 8
        1 -> height * ((if (psd.large) 4 else 2) + (width.toLong() * psd.depth / 8 + 127) / 128 * 2)
        else -> width.toLong() * height * psd.depth / 8 / 1100
    }

    /** La parte di un livello da leggere: tutto, se fuori dall'immagine non c'è molto più che dentro. */
    private fun cut(s: Shape): Shape? {
        if (s.width == 0 || s.height == 0) return null
        val area = s.width.toLong() * s.height
        val out = if (area <= psd.width.toLong() * psd.height * 4 + 16_000_000 && maxOf(s.width, s.height) <= maxOf(psd.width, psd.height) * 4) s else {
            val (l, t) = maxOf(0, s.left) to maxOf(0, s.top)
            Shape(l, t, minOf(psd.width, s.left + s.width) - l, minOf(psd.height, s.top + s.height) - t)
        }
        if (out.width <= 0 || out.height <= 0) return null
        points += out.width.toLong() * out.height
        if (points > ALL) throw IOException("troppi punti")
        return out
    }

    private fun plane(r: Record, id: Int, s: Shape) = r.places[id]?.takeIf { it.second > 2 }?.let { PsdLayer(s.top, s.left, s.height, s.width, 255, mapOf(id to it)) }
        // le maschere hanno i numeri sotto -1, che il lettore delle miniature salta
        ?.let { l -> l.planes(f, psd.large, psd.depth, all = true)[id] }

    private fun color(r: Record, at: Shape): PixelRef {
        val s = r.shape
        val inks = psd.colors
        val planes = List(inks.count) { plane(r, it, s) }
        val clear = plane(r, -1, s)
        val lines = Array(5) { IntArray(s.width) }
        val out = IntArray(at.width)
        var broken = false
        return store.create(at.width, at.height).use { w ->
            if (planes[0] == null) lines[0].fill(255)
            for (y in at.top - s.top until at.top - s.top + at.height) {
                if (!broken) try {
                    for (c in 0 until inks.count) (planes[c] ?: continue).row(y, lines[c])
                    clear?.row(y, lines[4], false)
                } catch (e: IOException) {
                    // un canale rovinato non deve far perdere gli altri livelli
                    broken = true
                    lost += Lost.DAMAGED
                    lines[4].fill(0)
                }
                pixels(inks, lines, clear != null || broken, at.left - s.left, out)
                w.rows(out, 1)
            }
            w.finish()
        }
    }

    private fun pixels(inks: PsdInks, lines: Array<IntArray>, clear: Boolean, from: Int, out: IntArray) {
        for (x in out.indices) {
            val a = if (clear) lines[4][from + x] else 255
            out[x] = if (inks.mode == 3) lines[0][from + x] or (lines[1][from + x] shl 8) or (lines[2][from + x] shl 16) or (a shl 24) else swapped(inks.color(lines, from + x)) and 0xffffff or (a shl 24)
        }
    }

    private fun swapped(c: Int) = c and 0xff00ff00.toInt() or (c and 255 shl 16) or (c shr 16 and 255)

    private fun mask(r: Record): Mask? {
        val s = r.mask ?: return null
        if (-3 in r.places) lost += Lost.SHAPES
        val at = cut(s)?.takeIf { holds(r, -2, s) }
        if (at == null || (r.places[-2]?.second ?: 0) <= 2) {
            if (r.outside == 255) return null
            return Mask(store.create(1, 1, intArrayOf(r.outside), 1), STILL, r.outside, r.maskOn)
        }
        return Mask(gray(r, s, at), Affine.move(at.left.toDouble(), at.top.toDouble()), r.outside, r.maskOn)
    }

    private fun gray(r: Record, s: Shape, at: Shape): PixelRef {
        val plane = plane(r, -2, s) ?: throw IOException("maschera")
        val line = IntArray(s.width)
        return store.create(at.width, at.height, 1).use { w ->
            for (y in at.top - s.top until at.top - s.top + at.height) {
                try {
                    plane.row(y, line, false)
                } catch (e: IOException) {
                    lost += Lost.DAMAGED
                }
                w.rows(line.copyOfRange(at.left - s.left, at.left - s.left + at.width), 1)
            }
            w.finish()
        }
    }

    /** L'immagine composta, tutta. */
    private fun whole(): PixelRef = store.create(psd.width, psd.height).use { w ->
        val row = IntArray(psd.width)
        psd.composite(row) {
            for (x in row.indices) row[x] = swapped(row[x])
            w.rows(row, 1)
        }.also { if (it) lost += Lost.DAMAGED }
        w.finish()
    }

    // ---------------------------------------------------------------- i nostri dati

    /** Il progetto com'era, se il file l'abbiamo scritto noi e nessuno l'ha cambiato. */
    private fun ours(records: List<Record>): PhotoProject? = try {
        note()?.let { restore(it, records) }
    } catch (e: Exception) {
        // dati nostri rovinati: ci sono sempre i livelli del file
        points = 0
        null
    }

    private fun note(): PsdNotes.Note? {
        val (at, size) = psd.resources[PsdNotes.RESOURCE] ?: return null
        val n = PsdNotes.read(f.bytes(at, minOf(size, 100))) ?: return null
        if (n.from < 0 || n.end !in n.from..f.size || n.until != f.size) return null
        return n.takeIf { RandomAccessFile(file, "r").use { r -> PsdNotes.sum(r, n.from, n.end) } == n.sum }
    }

    private fun restore(n: PsdNotes.Note, records: List<Record>): PhotoProject {
        val size = f.u32(n.end)
        val start = n.end + 4 + size
        if (size > Input.MAX_PIECE / 4 || start > f.size) throw IOException("dati")
        val o = Json.parse(f.bytes(n.end + 4, size).toString(Charsets.UTF_8)) as? JsonObject ?: throw IOException("dati")
        val p = ProjectJson.read(o["project"] ?: throw IOException("dati"))
        if (p.width != psd.width || p.height != psd.height) throw IOException("misure")
        val places = (o["pixels"] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>().associateBy { it["name"].text }
        val fresh = HashMap<String, PixelRef>()
        fun number(v: JsonObject, name: String) = (v[name] as? JsonNumber)?.raw?.toLongOrNull()
        fun pixels(r: PixelRef): PixelRef = fresh.getOrPut(r.name) {
            val place = places[r.name] ?: throw IOException("punti")
            val color = number(place, "layer")
            val mask = number(place, "mask")
            val got = when {
                color != null -> records[color.toInt()].let { it.shape.let { s -> color(it, s) } }
                mask != null -> records[mask.toInt()].let { it.mask!!.let { s -> gray(it, s, s) } }
                else -> {
                    val (from, length) = start + number(place, "at")!! to number(place, "size")!!
                    if (from < start || length < 0 || from + length > f.size) throw IOException("punti")
                    store.adopt(r) { target -> target.outputStream().use { out -> f.stream(from, length).copyTo(out, 1 shl 16) } }
                }
            }
            if (got.width != r.width || got.height != r.height || lost.isNotEmpty()) throw IOException("punti")
            progress(fresh.size.toFloat() / places.size.coerceAtLeast(1))
            got.copy(clear = r.clear)
        }
        fun layer(l: Layer): Layer = l.copy(content = when (val c = l.content) {
            is Picture -> c.copy(pixels = pixels(c.pixels))
            is Group -> c.copy(layers = c.layers.map(::layer))
            is Adjust -> c
        }, mask = l.mask?.let { it.copy(pixels = pixels(it.pixels)) })
        return p.copy(layers = p.layers.map(::layer))
    }

    private companion object {
        const val MOST = 2000
        const val ALL = 1_500_000_000L
        val FILLS = setOf("SoCo", "GdFl", "PtFl")
        val EFFECTS = setOf("lfx2", "lrFX", "lmfx")
    }
}
