package net.maxeo.casadoc.photoedit.xcf

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.LayersWriter
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.maskRows
import net.maxeo.casadoc.photoedit.psd.PsdOut
import java.io.File
import java.util.stream.IntStream
import java.util.zip.Deflater
import kotlin.math.roundToInt

/**
 * Scrive un file per GIMP, dalla 2.10. Regolazioni e livelli agganciati lì non ci sono: si vedono già applicati, e qui si ritrovano com'erano grazie
 * a quello che si scrive in fondo, dopo la fine dell'immagine (vedi [XcfNotes]).
 */
internal class XcfWriter(store: PixelStore, drawing: Drawing, folder: File, private val profile: ByteArray?) : LayersWriter(store, drawing, folder) {
    /** Un livello da scrivere, col suo posto fra i gruppi, contando dall'alto; [picture] null per un gruppo. */
    private class Item(val layer: Layer, val path: List<Int>, val picture: Picture?)

    private lateinit var out: PsdOut

    override fun native(a: Adjustment): List<Adjustment>? = null

    override fun write(target: File, layers: List<Layer>, temporary: File, progress: (Float) -> Unit) = PsdOut(target).use { o ->
        out = o
        val items = items(layers, emptyList())
        out.text("gimp xcf v011\u0000")
        out.u32(p.width)
        out.u32(p.height)
        out.u32(0)
        // otto bit, coi valori come si vedono
        out.u32(150)
        property(Xcf.COMPRESSION, 1) { out.u8(2) }
        property(Xcf.RESOLUTION, 8) { repeat(2) { out.u32(p.density.toRawBits()) } }
        if (profile != null) property(Xcf.PARASITES, 4 + Xcf.PROFILE.length + 1 + 8 + profile.size) {
            string(Xcf.PROFILE)
            out.u32(3)
            out.u32(profile.size)
            out.bytes(profile)
        }
        property(Xcf.END, 0) {}
        val table = out.at
        repeat(items.size + 2) { out.u64(0) }
        items.forEachIndexed { i, item ->
            out.patch(table + i * 8L, out.at)
            layer(item, i)
            progress((i + 1f) / items.size * 0.9f)
        }
        ours(temporary)
        out.sync()
    }

    private fun items(layers: List<Layer>, path: List<Int>): List<Item> = layers.clippings().reversed().map(::ready).filterNotNull().flatMapIndexed { i, l ->
        val c = l.content
        if (c is Group) listOf(Item(l, path + i, null)) + items(c.layers, path + i) else listOf(Item(l, path + i, c as Picture))
    }

    /** Un livello con quelli agganciati, come lo può tenere il formato; null se è vuoto. */
    private fun ready(g: List<Layer>): Layer? {
        val base = g[0]
        val c = base.content
        if (g.size == 1 && (c is Picture || c is Group && base.mask == null)) return base
        return base.copy(content = Picture(baked(listOf(base.copy(opacity = 1f, fill = 1f, blend = Blend.NORMAL, visible = true)) + g.drop(1))), mask = null)
    }

    private inline fun property(kind: Int, size: Int, write: () -> Unit) {
        out.u32(kind)
        out.u32(size)
        write()
    }

    private fun number(kind: Int, v: Int) = property(kind, 4) { out.u32(v) }

    private fun string(s: String) {
        val b = s.replace("\u0000", "").toByteArray()
        out.u32(b.size + 1)
        out.bytes(b)
        out.u8(0)
    }

    /** Ogni cosa viene dopo chi ci punta: un puntatore all'indietro per GIMP è un file rovinato. */
    private fun layer(item: Item, index: Int) {
        val l = item.layer
        val c = item.picture
        val whole = c?.let(::area)
        val a = c?.let { trimmed(it, whole!!) }?.takeIf { !it.empty } ?: Area(whole?.left ?: 0, whole?.top ?: 0, 1, 1)
        val empty = c == null || whole!!.empty || trimmed(c, whole).empty
        if (c != null && !empty && a.width == whole!!.width && a.height == whole.height && direct(c) && from(c.pixels) === store) places.putIfAbsent(c.pixels.name, JsonObject("layer" to JsonNumber(index.toLong())))
        val mask = l.mask?.takeIf { c != null }
        out.u32(a.width)
        out.u32(a.height)
        out.u32(1)
        string(l.name)
        if (c == null) property(Xcf.GROUP, 0) {}
        if (item.path.size > 1) property(Xcf.PATH, item.path.size * 4) { item.path.forEach(out::u32) }
        number(Xcf.OPACITY, (l.cover * 255).roundToInt())
        number(Xcf.FLOAT_OPACITY, l.cover.toRawBits())
        number(Xcf.VISIBLE, if (l.visible) 1 else 0)
        number(Xcf.LOCK_CONTENT, if (l.locked) 1 else 0)
        if (mask != null) number(Xcf.APPLY_MASK, if (mask.on) 1 else 0)
        property(Xcf.OFFSETS, 8) {
            out.u32(a.left)
            out.u32(a.top)
        }
        number(Xcf.MODE, if ((l.content as? Group)?.through == true) Xcf.THROUGH else Xcf.mode(l.blend))
        // si fondono i valori come si vedono, come fanno gli altri programmi, e non la luce vera
        number(Xcf.COMPOSITE_SPACE, 2)
        number(Xcf.BLEND_SPACE, 2)
        property(Xcf.END, 0) {}
        val pointers = out.at
        out.u64(pointers + 16)
        out.u64(0)
        tiles(a.width, a.height, 4) { rows -> if (empty) rows(IntArray(1), 1) else strips(c!!, a, Xcf.SIDE, rows) }
        if (mask != null) {
            out.patch(pointers + 8, out.at)
            mask(mask, a, l.name)
        }
    }

    private fun mask(m: Mask, a: Area, name: String) {
        out.u32(a.width)
        out.u32(a.height)
        string(name)
        number(Xcf.OPACITY, 255)
        number(Xcf.VISIBLE, 1)
        property(Xcf.END, 0) {}
        out.u64(out.at + 8)
        tiles(a.width, a.height, 1) { rows ->
            val into = IntArray(a.width * Xcf.SIDE)
            for (top in 0 until a.height step Xcf.SIDE) minOf(Xcf.SIDE, a.height - top).let { n -> rows(store.maskRows(m, a.left, a.top + top, a.width, n, into), n) }
        }
    }

    /** Scrive i punti che [each] dà a strisce, dopo il loro indice. */
    private fun tiles(w: Int, h: Int, channels: Int, each: ((IntArray, Int) -> Unit) -> Unit) {
        val s = Xcf.SIDE
        val across = (w + s - 1) / s
        val count = across * ((h + s - 1) / s)
        out.u32(w)
        out.u32(h)
        out.u32(channels)
        out.u64(out.at + 16)
        out.u64(0)
        out.u32(w)
        out.u32(h)
        val index = out.at
        repeat(count + 1) { out.u64(0) }
        val places = java.nio.ByteBuffer.allocate(count * 8)
        val band = IntArray(w * s)
        var held = 0
        fun flush() {
            val packed = arrayOfNulls<ByteArray>(across)
            val rows = held
            IntStream.range(0, across).parallel().forEach { x ->
                val left = x * s
                val wide = minOf(s, w - left)
                val b = ByteArray(wide * rows * channels)
                var at = 0
                for (y in 0 until rows) for (i in y * w + left until y * w + left + wide) {
                    val c = band[i]
                    b[at++] = c.toByte()
                    if (channels == 4) {
                        b[at++] = (c shr 8).toByte()
                        b[at++] = (c shr 16).toByte()
                        b[at++] = (c ushr 24).toByte()
                    }
                }
                val d = Deflater(4)
                try {
                    d.setInput(b)
                    d.finish()
                    val into = ByteArray(b.size + b.size / 8 + 64)
                    packed[x] = into.copyOf(d.deflate(into))
                } finally {
                    d.end()
                }
            }
            for (b in packed) {
                places.putLong(out.at)
                out.bytes(b!!)
            }
            held = 0
        }
        // le strisce che arrivano possono essere alte quanto vogliono
        each { pixels, rows ->
            var from = 0
            while (from < rows) {
                val n = minOf(rows - from, s - held)
                System.arraycopy(pixels, from * w, band, held * w, n * w)
                held += n
                from += n
                if (held == s) flush()
            }
        }
        if (held > 0) flush()
        out.note(index, places.array())
    }

    private fun ours(temporary: File) {
        val end = out.at
        val files = ArrayList<File>()
        var at = 0L
        for (r in p.all.flatMap { listOfNotNull((it.content as? Picture)?.pixels, it.mask?.pixels) }.distinctBy { it.name }) if (r.name !in places) {
            val f = store.single(r, temporary)
            places[r.name] = JsonObject("at" to JsonNumber(at), "size" to JsonNumber(f.length()))
            files += f
            at += f.length()
        }
        val text = Json.compact(JsonObject("project" to ProjectJson.write(p), "pixels" to JsonArray(places.map { (name, place) -> place.with("name", JsonText(name)) }))).toByteArray()
        out.bytes(text)
        val points = out.at
        files.forEach(out::file)
        val sum = out.sum(0, end)
        out.bytes(XcfNotes.write(end, points, sum))
    }
}

/** Gli ultimi byte del file: dove cominciano i nostri dati e i loro punti, e se il resto è ancora quello che avevamo scritto. GIMP, salvando, li toglie. */
internal object XcfNotes {
    const val SIZE = 32
    private const val MAGIC = 0x43617361446f6331L

    class Note(val end: Long, val points: Long, val sum: Long)

    fun write(end: Long, points: Long, sum: Long): ByteArray = java.nio.ByteBuffer.allocate(SIZE).putLong(end).putLong(points).putLong(sum).putLong(MAGIC).array()

    fun read(b: ByteArray): Note? = java.nio.ByteBuffer.wrap(b).takeIf { b.size == SIZE && it.getLong(24) == MAGIC }?.let { Note(it.getLong(), it.getLong(), it.getLong()) }
}
