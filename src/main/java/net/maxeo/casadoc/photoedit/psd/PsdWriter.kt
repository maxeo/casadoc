package net.maxeo.casadoc.photoedit.psd

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.photoedit.exact
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.maskRows
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.JpegWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Oltre i due gigabyte che un PSD può avere. */
class PsdTooLarge : IOException("PSD troppo grande")

/**
 * Scrive un'immagine a livelli in un PSD a 8 bit che aprono anche gli altri programmi (vedi [PsdPlan]), con l'immagine composta e la miniatura.
 * [large]: un PSB, che è lo stesso formato coi numeri più lunghi e può passare i due gigabyte.
 * In fondo al file, dove nessuno guarda, c'è quello che serve a riaprirla qui com'era: vale solo se i livelli non sono cambiati (vedi [PsdNotes]).
 */
class PsdWriter(private val store: PixelStore, private val drawing: Drawing, private val folder: File, private val large: Boolean = false) {
    private class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val empty get() = width <= 0 || height <= 0
    }

    /** Un livello come sta nel file; [divider] 3 è il fondo di un gruppo, 1 la sua cima. */
    private inner class Record(val layer: Layer, val divider: Int = 0) {
        val picture = layer.content as? Picture

        /** I punti si scrivono come sono; altrimenti si disegnano al loro posto, dentro l'immagine. */
        val direct = picture != null && picture.place.exact && maxOf(picture.pixels.width, picture.pixels.height) <= PhotoProject.LONGEST
        val area = picture?.let { c -> c.place.around(c.pixels.box).let { b -> if (direct) Area(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt()) else
            Area(floor(b.left).toInt().coerceAtLeast(0), floor(b.top).toInt().coerceAtLeast(0), ceil(b.right).toInt().coerceAtMost(p.width), ceil(b.bottom).toInt().coerceAtMost(p.height)) } }?.takeIf { !it.empty } ?: Area(0, 0, 0, 0)
        val mask = layer.mask.takeIf { divider != 3 }
        val maskDirect = mask != null && mask.place.exact && maxOf(mask.pixels.width, mask.pixels.height) <= PhotoProject.LONGEST
        val maskArea = mask?.let { m -> if (maskDirect) Area(m.place.c.roundToInt(), m.place.f.roundToInt(), m.place.c.roundToInt() + m.pixels.width, m.place.f.roundToInt() + m.pixels.height) else Area(0, 0, p.width, p.height) }

        /** Dove si scrive la lunghezza di ogni canale, quando si sa. */
        var lengths = 0L
    }

    private lateinit var p: PhotoProject

    /** [profile]: il profilo dei colori, se non sono sRGB. [progress] va da 0 a 1; può fermare tutto con un'eccezione. */
    fun write(project: PhotoProject, target: File, profile: ByteArray? = null, progress: (Float) -> Unit = {}) {
        p = project
        if (maxOf(p.width, p.height) > PhotoProject.LONGEST) throw PsdTooLarge()
        val temporary = File(folder, "psd-${System.nanoTime()}")
        if (!temporary.mkdirs()) throw IOException("cartella di passaggio")
        try {
            PixelStore(temporary).use { made ->
                val plan = PsdPlan(p, drawing, made)
                val layers = plan.layers()
                progress(0.2f)
                val whole = Composite(temporary)
                whole.use {
                    drawing.strips(p) { pixels, count, _ -> whole.rows(pixels, count) }
                    whole.planes.finish()
                    progress(0.4f)
                    PsdOut(target).use { out -> file(out, records(layers), whole, plan, made, profile, temporary, progress) }
                }
            }
        } finally {
            temporary.deleteRecursively()
        }
    }

    private fun records(layers: List<Layer>): List<Record> = layers.flatMap { l ->
        val g = l.content as? Group ?: return@flatMap listOf(Record(l))
        listOf(Record(Layer(l.id, "</Layer group>", g), 3)) + records(g.layers) + Record(l, 1)
    }

    /** L'immagine intera, coi colori stesi sul bianco dove è trasparente, e la sua miniatura. */
    private inner class Composite(folder: File) : Closeable {
        val planes = Planes(folder, p.width, p.height, 4, large)
        var clear = false
        private val s = minOf(1.0, SMALL.toDouble() / maxOf(p.width, p.height))
        private val w = (p.width * s).roundToInt().coerceAtLeast(1)
        private val h = (p.height * s).roundToInt().coerceAtLeast(1)
        private val sums = LongArray(w * h * 4)
        private val columns = IntArray(p.width) { x -> (x.toLong() * w / p.width).toInt() }
        private var row = 0

        private fun matted(v: Int, a: Int) = if (a == 255) v else (v * a + 255 * (255 - a) + 127) / 255

        fun rows(pixels: IntArray, count: Int) {
            for (i in 0 until p.width * count) {
                val c = pixels[i]
                val a = c ushr 24
                if (a == 255) continue
                clear = true
                pixels[i] = matted(c and 255, a) or (matted(c shr 8 and 255, a) shl 8) or (matted(c shr 16 and 255, a) shl 16) or (a shl 24)
            }
            planes.rows(pixels, count, ORDER)
            for (y in 0 until count) {
                val to = ((row + y).toLong() * h / p.height).toInt() * w
                val line = y * columns.size
                for (x in columns.indices) {
                    val at = (to + columns[x]) * 4
                    val c = pixels[line + x]
                    sums[at] += (c and 255).toLong()
                    sums[at + 1] += (c shr 8 and 255).toLong()
                    sums[at + 2] += (c shr 16 and 255).toLong()
                    sums[at + 3]++
                }
            }
            row += count
        }

        fun thumbnail(): ByteArray {
            val small = IntArray(w * h) { i -> sums[i * 4 + 3].coerceAtLeast(1).let { n -> (sums[i * 4] / n).toInt() or ((sums[i * 4 + 1] / n).toInt() shl 8) or ((sums[i * 4 + 2] / n).toInt() shl 16) or (255 shl 24) } }
            val jpeg = ByteArrayOutputStream().also { o ->
                JpegWriter(o, w, h, null, null, 85).run {
                    rows(small, h)
                    finish()
                }
            }.toByteArray()
            val stride = (w * 3 + 3) / 4 * 4
            return java.nio.ByteBuffer.allocate(28 + jpeg.size).putInt(1).putInt(w).putInt(h).putInt(stride).putInt(stride * h).putInt(jpeg.size).putShort(24).putShort(1).put(jpeg).array()
        }

        override fun close() = planes.close()
    }

    private fun file(out: PsdOut, records: List<Record>, whole: Composite, plan: PsdPlan, made: PixelStore, profile: ByteArray?, temporary: File, progress: (Float) -> Unit) {
        val channels = if (whole.clear) 4 else 3
        out.text("8BPS")
        out.u16(if (large) 2 else 1)
        repeat(3) { out.u16(0) }
        out.u16(channels)
        out.u32(p.height)
        out.u32(p.width)
        out.u16(8)
        out.u16(3)
        out.u32(0)
        var notes = 0L
        out.sized {
            fun resource(id: Int, data: ByteArray): Long {
                out.text("8BIM")
                out.u16(id)
                out.u16(0)
                out.u32(data.size)
                val at = out.at
                out.bytes(data)
                if (data.size % 2 == 1) out.u8(0)
                return at
            }
            val density = (p.density * 65536).roundToInt()
            resource(1005, java.nio.ByteBuffer.allocate(16).putInt(density).putShort(1).putShort(1).putInt(density).putShort(1).putShort(1).array())
            resource(1036, whole.thumbnail())
            if (profile != null) resource(1039, profile)
            // l'immagine composta è vera
            val app = "CasaDoc"
            val version = ByteArrayOutputStream().also { b -> java.io.DataOutputStream(b).run { writeInt(1); writeByte(1); repeat(2) { writeInt(app.length); writeChars(app) }; writeInt(1) } }.toByteArray()
            resource(1057, version)
            notes = resource(PsdNotes.RESOURCE, ByteArray(PsdNotes.SIZE))
        }
        val from = out.at
        out.sized(2, large) {
            if (records.isNotEmpty()) out.sized(4, large) {
                out.u16(if (whole.clear) -records.size else records.size)
                records.forEach { record(out, it) }
                records.forEachIndexed { i, r ->
                    channels(out, r, if (r.picture != null && plan.isMade(r.picture.pixels)) made else store, temporary)
                    progress(0.4f + 0.4f * (i + 1) / records.size)
                }
            }
            else if (large) out.u64(0)
            out.u32(0)
        }
        if (!large && out.at - from > Int.MAX_VALUE) throw PsdTooLarge()
        out.u16(1)
        for (c in 0 until channels) whole.planes.table(c, out)
        for (c in 0 until channels) whole.planes.data(c, out)
        val end = out.at
        ours(out, records, plan, temporary)
        if (!large && out.at > Int.MAX_VALUE) throw PsdTooLarge()
        progress(0.9f)
        out.note(notes, PsdNotes.write(from, end, out.at, out.sum(from, end)))
        out.sync()
        progress(1f)
    }

    private fun record(out: PsdOut, r: Record) {
        val l = r.layer
        fun box(a: Area) {
            out.u32(a.top)
            out.u32(a.left)
            out.u32(a.bottom)
            out.u32(a.right)
        }
        box(r.area)
        val ids = listOf(-1, 0, 1, 2) + if (r.mask != null) listOf(-2) else emptyList()
        out.u16(ids.size)
        r.lengths = out.at
        for (c in ids) {
            out.u16(c)
            if (large) out.u64(0) else out.u32(0)
        }
        val g = l.content as? Group
        val end = r.divider == 3
        out.text("8BIM")
        out.text(if (g?.through == true && !end) "pass" else if (end) Blend.NORMAL.key else l.blend.key)
        out.u8(if (end) 255 else (l.opacity * 255).roundToInt())
        out.u8(if (l.clipped) 1 else 0)
        // 8 e 16: i punti di questo livello non contano
        out.u8((if (l.visible) 0 else 2) or (if (l.adjustment != null) 24 else 8))
        out.u8(0)
        out.sized {
            val m = r.mask
            if (m == null) out.u32(0) else {
                out.u32(20)
                box(r.maskArea!!)
                out.u8(m.outside)
                out.u8(if (m.on) 0 else 2)
                out.u16(0)
            }
            out.u32(0)
            val name = l.name.take(60).map { if (it.code in 32..126) it else '_' }.joinToString("").toByteArray(Charsets.US_ASCII)
            out.u8(name.size)
            out.bytes(name)
            repeat((3 - name.size % 4).let { if (it < 0) it + 4 else it }) { out.u8(0) }
            fun block(key: String, data: ByteArray) {
                out.text("8BIM")
                out.text(key)
                out.u32(data.size)
                out.bytes(data)
            }
            block("luni", ByteArrayOutputStream().also { b -> java.io.DataOutputStream(b).run { l.name.take(250).let { writeInt(it.length); writeChars(it); if (it.length % 2 == 1) writeShort(0) } } }.toByteArray())
            // sempre: dove manca, per alcune fusioni gli altri prendono l'opacità per il riempimento
            if (!end) block("iOpa", byteArrayOf((l.fill * 255).roundToInt().toByte(), 0, 0, 0))
            if (l.tag != 0 && !end) block("lclr", byteArrayOf(0, l.tag.toByte(), 0, 0, 0, 0, 0, 0))
            if (l.locked && !end) block("lspf", byteArrayOf(0x80.toByte(), 0, 0, 0))
            if (r.divider == 3) block("lsct", byteArrayOf(0, 0, 0, 3))
            if (r.divider == 1) block("lsct", byteArrayOf(0, 0, 0, 1) + "8BIM${if (g!!.through) "pass" else l.blend.key}".toByteArray(Charsets.US_ASCII))
            l.adjustment?.let { a -> PsdAdjustments.write(a).let { (key, data) -> block(key, data) } }
        }
    }

    private fun channels(out: PsdOut, r: Record, from: PixelStore, temporary: File) {
        var next = 0
        fun done(size: Long) {
            if (large) return out.patch(r.lengths + next++ * 10L + 2, size)
            if (size > Int.MAX_VALUE) throw PsdTooLarge()
            out.patch(r.lengths + next++ * 6L + 2, size.toInt())
        }
        if (r.area.empty) repeat(4) {
            out.u16(0)
            done(2)
        } else Planes(temporary, r.area.width, r.area.height, 4, large).use { planes ->
            val picture = r.picture!!
            if (r.direct) whole(from, picture.pixels, r.area) { pixels, count -> planes.rows(pixels, count, CLEAR_FIRST) }
            else drawing.strips(Edits.canvas(p.copy(layers = listOf(Layer("one", "", picture))), r.area.width, r.area.height, Affine.move(-r.area.left.toDouble(), -r.area.top.toDouble()))) { pixels, count, _ -> planes.rows(pixels, count, CLEAR_FIRST) }
            planes.finish()
            for (c in 0..3) {
                planes.write(c, out)
                done(planes.size(c))
            }
        }
        val m = r.mask ?: return
        val area = r.maskArea!!
        Planes(temporary, area.width, area.height, 1, large).use { planes ->
            if (r.maskDirect) whole(store, m.pixels, area) { pixels, count -> planes.rows(pixels, count, ORDER) } else drawn(m, area) { pixels, count -> planes.rows(pixels, count, ORDER) }
            planes.finish()
            planes.write(0, out)
            done(planes.size(0))
        }
    }

    private fun whole(from: PixelStore, ref: PixelRef, area: Area, rows: (IntArray, Int) -> Unit) = strips(area) { top, count, into ->
        from.read(ref, 0, 0, top, area.width, count, into)
        rows(into, count)
    }

    private fun drawn(m: Mask, area: Area, rows: (IntArray, Int) -> Unit) = strips(area) { top, count, into ->
        store.maskRows(m, area.left, area.top + top, area.width, count, into)
        rows(into, count)
    }

    private fun strips(area: Area, each: (Int, Int, IntArray) -> Unit) {
        val high = minOf(area.height, 256)
        val into = IntArray(area.width * high)
        for (top in 0 until area.height step high) each(top, minOf(high, area.height - top), into)
    }

    /** I nostri dati: il progetto, e i punti che nei livelli del file non ci sono uguali. */
    private fun ours(out: PsdOut, records: List<Record>, plan: PsdPlan, temporary: File) {
        val places = LinkedHashMap<String, JsonObject>()
        records.forEachIndexed { i, r ->
            if (r.direct && r.divider == 0 && !plan.isMade(r.picture!!.pixels)) places.putIfAbsent(r.picture.pixels.name, JsonObject("layer" to JsonNumber(i.toLong())))
            if (r.mask != null && r.maskDirect) places.putIfAbsent(r.mask.pixels.name, JsonObject("mask" to JsonNumber(i.toLong())))
        }
        val files = ArrayList<File>()
        var at = 0L
        val refs = p.all.flatMap { listOfNotNull((it.content as? Picture)?.pixels, it.mask?.pixels) }.distinctBy { it.name }
        for (r in refs) if (r.name !in places) {
            val f = store.single(r, temporary)
            places[r.name] = JsonObject("at" to JsonNumber(at), "size" to JsonNumber(f.length()))
            files += f
            at += f.length()
        }
        val text = Json.compact(JsonObject("project" to ProjectJson.write(p), "pixels" to JsonArray(places.map { (name, place) -> place.with("name", JsonText(name)) }))).toByteArray()
        out.u32(text.size)
        out.bytes(text)
        files.forEach(out::file)
    }

    private companion object {
        const val SMALL = 256
        val ORDER = intArrayOf(0, 8, 16, 24)

        /** Nei livelli viene prima la trasparenza. */
        val CLEAR_FIRST = intArrayOf(24, 0, 8, 16)
    }
}

/** Il biglietto fra le risorse del PSD che dice dove stanno i nostri dati, e se il resto del file è ancora quello che avevamo scritto. */
internal object PsdNotes {
    /** Una delle risorse lasciate libere per i programmi: gli altri la conservano senza guardarla. */
    const val RESOURCE = 4017
    const val SIZE = 40
    private const val MAGIC = 0x43444f43
    private const val VERSION = 1

    class Note(val from: Long, val end: Long, val until: Long, val sum: Long)

    fun write(from: Long, end: Long, until: Long, sum: Long): ByteArray = java.nio.ByteBuffer.allocate(SIZE).putInt(MAGIC).putInt(VERSION).putLong(from).putLong(end).putLong(until).putLong(sum).array()

    fun read(b: ByteArray): Note? = java.nio.ByteBuffer.wrap(b).let { d ->
        if (b.size < SIZE || d.getInt() != MAGIC || d.getInt() != VERSION) null else Note(d.getLong(), d.getLong(), d.getLong(), d.getLong())
    }

    /** La somma di controllo di un pezzo di [f]. */
    fun sum(f: RandomAccessFile, from: Long, end: Long): Long {
        val crc = CRC32()
        val part = ByteArray(1 shl 18)
        f.seek(from)
        var left = end - from
        while (left > 0) {
            val n = f.read(part, 0, minOf(left, part.size.toLong()).toInt())
            if (n < 0) throw IOException("fine del file")
            crc.update(part, 0, n)
            left -= n
        }
        return crc.value
    }
}
