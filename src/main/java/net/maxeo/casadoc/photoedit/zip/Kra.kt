package net.maxeo.casadoc.photoedit.zip

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photoedit.Adjustment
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
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.maskRows
import net.maxeo.casadoc.photoedit.xcf.Xcf
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** KRA, il formato di Krita: uno ZIP con `maindoc.xml` che dice come stanno insieme i livelli, e i punti di ognuno a riquadri di 64. */
internal object Kra {
    const val MIME = "application/x-krita"
    const val DOCUMENT = "maindoc.xml"
    const val WHOLE = "mergedimage.png"
    const val SMALL = "preview.png"
    const val SIDE = 64

    private val OPS = mapOf(
        Blend.NORMAL to "normal", Blend.MULTIPLY to "multiply", Blend.SCREEN to "screen", Blend.OVERLAY to "overlay", Blend.SOFT_LIGHT to "soft_light_svg", Blend.LIGHTEN to "lighten", Blend.DARKEN to "darken", Blend.DIFFERENCE to "diff",
        Blend.COLOR to "color", Blend.LUMINOSITY to "luminize", Blend.HUE to "hue", Blend.SATURATION to "saturation", Blend.HARD_LIGHT to "hard_light", Blend.DODGE to "dodge", Blend.BURN to "burn", Blend.ADD to "add",
        Blend.LINEAR_BURN to "linear_burn", Blend.EXCLUSION to "exclusion", Blend.SUBTRACT to "subtract", Blend.DIVIDE to "divide", Blend.VIVID_LIGHT to "vivid_light", Blend.LINEAR_LIGHT to "linear light", Blend.PIN_LIGHT to "pin_light",
        Blend.HARD_MIX to "hard mix",
    )
    private val SAME = mapOf("soft_light" to Blend.SOFT_LIGHT, "linear_dodge" to Blend.ADD, "hard_mix_photoshop" to Blend.HARD_MIX)

    fun op(b: Blend) = OPS.getValue(b)
    fun blend(op: String?) = if (op.isNullOrEmpty()) Blend.NORMAL else OPS.entries.find { it.value == op }?.key ?: SAME[op]
}

/** LZF, la compressione dei riquadri di Krita: veloce, a pezzi già visti negli ultimi 8 KB. */
internal object Lzf {
    /** [b] compresso, o null se non diventa più corto. */
    fun pack(b: ByteArray): ByteArray? {
        val out = ByteArray(b.size + b.size / 32 + 8)
        val seen = IntArray(1 shl 13) { -1 }
        var to = 0
        var at = 0
        /** Da dove cominciano i byte da scrivere come sono. */
        var loose = 0
        fun flush() {
            while (loose < at) {
                val n = minOf(32, at - loose)
                out[to++] = (n - 1).toByte()
                System.arraycopy(b, loose, out, to, n)
                to += n
                loose += n
            }
        }
        while (at + 2 < b.size) {
            val h = (((b[at].toInt() and 255 shl 16) or (b[at + 1].toInt() and 255 shl 8) or (b[at + 2].toInt() and 255)) * -0x61c88647) ushr 19
            val was = seen[h]
            seen[h] = at
            if (was < 0 || at - was > 8192 || b[was] != b[at] || b[was + 1] != b[at + 1] || b[was + 2] != b[at + 2]) {
                at++
                continue
            }
            var n = 3
            while (n < 264 && at + n < b.size && b[was + n] == b[at + n]) n++
            flush()
            val far = at - was - 1
            out[to++] = ((minOf(n - 2, 7) shl 5) or (far shr 8)).toByte()
            if (n - 2 >= 7) out[to++] = (n - 9).toByte()
            out[to++] = far.toByte()
            at += n
            loose = at
        }
        at = b.size
        flush()
        return if (to < b.size) out.copyOf(to) else null
    }

    fun unpack(b: ByteArray, from: Int, size: Int): ByteArray {
        val out = ByteArray(size)
        var at = from
        var to = 0
        fun next() = if (at < b.size) b[at++].toInt() and 255 else throw IOException("riquadro")
        while (at < b.size) {
            val c = next()
            if (c < 32) {
                if (at + c + 1 > b.size || to + c + 1 > size) throw IOException("riquadro")
                System.arraycopy(b, at, out, to, c + 1)
                at += c + 1
                to += c + 1
            } else {
                val n = (c shr 5).let { if (it == 7) 7 + next() else it } + 2
                val was = to - ((c and 31 shl 8) or next()) - 1
                if (was < 0 || to + n > size) throw IOException("riquadro")
                // può copiare anche byte appena scritti
                for (i in 0 until n) out[to + i] = out[was + i]
                to += n
            }
        }
        if (to != size) throw IOException("riquadro")
        return out
    }
}

/**
 * Scrive per Krita. I livelli agganciati lì diventano un gruppo in cui quelli sopra prendono la trasparenza di quello sotto; le regolazioni si vedono
 * già applicate, e qui si ritrovano com'erano (vedi [OwnData]).
 */
internal class KraWriter(store: PixelStore, drawing: Drawing, folder: File, private val profile: ByteArray?, private val version: String) : ZipFormat(store, drawing, folder) {
    private var count = 0
    private var done = 0
    private val total by lazy { p.all.size.coerceAtLeast(1) }
    private val colors get() = if (profile == null) "sRGB-elle-V2-srgbtrc.icc" else "Display P3"

    override fun native(a: Adjustment): List<Adjustment>? = null

    override fun file(out: PackWriter, layers: List<Layer>, progress: (Float) -> Unit) {
        out.stored("mimetype", Kra.MIME.toByteArray())
        val xml = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE DOC PUBLIC '-//KDE//DTD krita 2.0//EN' 'http://www.calligra.org/DTD/krita-2.0.dtd'>\n")
        xml.append("<DOC xmlns=\"http://www.calligra.org/DTD/krita\" editor=\"$version\" syntaxVersion=\"2.0\" kritaVersion=\"5.2.0\">\n")
        xml.append("<IMAGE name=\"$NAME\" mime=\"application/x-kra\" description=\"\" width=\"${p.width}\" height=\"${p.height}\" x-res=\"${p.density}\" y-res=\"${p.density}\" colorspacename=\"RGBA\" profile=\"$colors\">\n<layers>\n")
        stack(out, layers, xml, progress)
        xml.append("</layers>\n</IMAGE>\n</DOC>\n")
        out.entry(Kra.DOCUMENT) { it.write(xml.toString().toByteArray()) }
        out.entry("documentinfo.xml") { it.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<document-info xmlns=\"http://www.calligra.org/DTD/document-info\"><about><title></title></about><author></author></document-info>\n".toByteArray()) }
        if (profile != null) out.entry("$NAME/annotations/icc") { it.write(profile) }
        out.entry(Kra.WHOLE, 0) { o -> png(o, p.width, p.height, profile) { rows -> drawing.strips(p) { pixels, n, _ -> rows(pixels, n) } } }
        out.stored(Kra.SMALL, small(256, profile))
    }

    private fun attributes(l: Layer, name: String) = "name=\"${escaped(l.name)}\" uuid=\"{${java.util.UUID.randomUUID()}}\" filename=\"$name\" opacity=\"${(l.cover * 255).roundToInt()}\" compositeop=\"${Kra.op(l.blend)}\" visible=\"${if (l.visible) 1 else 0}\" " +
        "locked=\"${if (l.locked) 1 else 0}\" collapsed=\"0\" colorlabel=\"0\" channelflags=\"${if (l.clipped) "1110" else ""}\""

    private fun escaped(s: String) = s.filter { it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    /** Dal livello più alto, come vuole il formato. */
    private fun stack(out: PackWriter, layers: List<Layer>, xml: StringBuilder, progress: (Float) -> Unit) {
        for (g in layers.clippings().reversed()) {
            val base = g[0].copy(clipped = false)
            if (g.size > 1) {
                group(out, base.copy(mask = null, locked = false), false, listOf(base.copy(opacity = 1f, fill = 1f, blend = Blend.NORMAL, visible = true)) + g.drop(1), xml, progress)
            } else one(out, base, xml, progress)
        }
    }

    private fun group(out: PackWriter, l: Layer, through: Boolean, inside: List<Layer>?, xml: StringBuilder, progress: (Float) -> Unit) {
        xml.append("<layer nodetype=\"grouplayer\" ${attributes(l, "layer${++count}")} passthrough=\"${if (through) 1 else 0}\" x=\"0\" y=\"0\">\n")
        l.mask?.let { mask(out, it, Area(0, 0, p.width, p.height), xml) }
        xml.append("<layers>\n")
        // quelli agganciati sono già sopra il loro, uno per uno
        if (inside != null) inside.reversed().forEach { one(out, it, xml, progress) } else stack(out, (l.content as Group).layers, xml, progress)
        xml.append("</layers>\n</layer>\n")
    }

    private fun one(out: PackWriter, l: Layer, xml: StringBuilder, progress: (Float) -> Unit) {
        val c = l.content
        if (c is Group) return group(out, l, c.through, null, xml, progress)
        c as Picture
        val whole = area(c)
        val a = trimmed(c, whole)
        val name = "layer${++count}"
        val place = Area(a.left, a.top, a.width.coerceAtLeast(1), a.height.coerceAtLeast(1))
        tiles(out, "$NAME/layers/$name", place, 4, 0) { rows -> if (!a.empty) strips(c, a, Kra.SIDE, rows) }
        if (a.width == whole.width && a.height == whole.height && direct(c) && from(c.pixels) === store) places.putIfAbsent(c.pixels.name, JsonObject("layer" to JsonText(name)))
        xml.append("<layer nodetype=\"paintlayer\" ${attributes(l, name)} colorspacename=\"RGBA\" channellockflags=\"\" onionskin=\"0\" x=\"${a.left}\" y=\"${a.top}\">\n")
        l.mask?.let { mask(out, it, place, xml) }
        xml.append("</layer>\n")
        progress((++done).toFloat() / total)
    }

    private fun mask(out: PackWriter, m: Mask, a: Area, xml: StringBuilder) {
        val name = "mask${++count}"
        tiles(out, "$NAME/layers/$name.pixelselection", a, 1, m.outside) { rows ->
            val into = IntArray(a.width * Kra.SIDE)
            for (top in 0 until a.height step Kra.SIDE) minOf(Kra.SIDE, a.height - top).let { n -> rows(store.maskRows(m, a.left, a.top + top, a.width, n, into), n) }
        }
        xml.append("<masks><mask nodetype=\"transparencymask\" name=\"Mask\" uuid=\"{${java.util.UUID.randomUUID()}}\" filename=\"$name\" visible=\"${if (m.on) 1 else 0}\" locked=\"0\" colorlabel=\"0\" x=\"${a.left}\" y=\"${a.top}\"/></masks>\n")
    }

    /** Scrive la voce [name] coi punti che [each] dà a strisce; i riquadri dove c'è solo [outside] si saltano. */
    private fun tiles(out: PackWriter, name: String, a: Area, channels: Int, outside: Int, each: ((IntArray, Int) -> Unit) -> Unit) {
        val s = Kra.SIDE
        val w = a.width
        val across = (w + s - 1) / s
        val band = IntArray(w * s)
        var held = 0
        var top = 0
        var tiles = 0
        val f = File(folder, "riquadri-${System.nanoTime()}")
        try {
            f.outputStream().buffered(1 shl 16).use { to ->
                fun flush() {
                    val rows = held
                    val packed = arrayOfNulls<ByteArray>(across)
                    IntStream.range(0, across).parallel().forEach { x ->
                        val wide = minOf(s, w - x * s)
                        // fuori dal livello, nell'ultimo riquadro, vale quello che c'è intorno
                        val b = ByteArray(s * s * channels) { outside.toByte() }
                        var any = false
                        for (y in 0 until rows) for (i in 0 until wide) {
                            val c = band[y * w + x * s + i]
                            if (c != outside) any = true
                            val at = y * s + i
                            // un canale dopo l'altro, dal blu
                            if (channels == 1) b[at] = c.toByte() else {
                                b[at] = (c shr 16).toByte()
                                b[at + s * s] = (c shr 8).toByte()
                                b[at + 2 * s * s] = c.toByte()
                                b[at + 3 * s * s] = (c ushr 24).toByte()
                            }
                        }
                        if (any) packed[x] = Lzf.pack(b)?.let { byteArrayOf(1) + it } ?: raw(b, channels)
                    }
                    packed.forEachIndexed { x, b ->
                        if (b != null) {
                            to.write("${x * s},$top,LZF,${b.size}\n".toByteArray())
                            to.write(b)
                            tiles++
                        }
                    }
                    top += s
                    held = 0
                }
                each { pixels, n ->
                    var from = 0
                    while (from < n) {
                        val take = minOf(n - from, s - held)
                        System.arraycopy(pixels, from * w, band, held * w, take * w)
                        held += take
                        from += take
                        if (held == s) flush()
                    }
                }
                if (held > 0) flush()
            }
            out.entry(name, 3) { o ->
                o.write("VERSION 2\nTILEWIDTH $s\nTILEHEIGHT $s\nPIXELSIZE $channels\nDATA $tiles\n".toByteArray())
                f.inputStream().use { it.copyTo(o, 1 shl 16) }
            }
            out.entry("$name.defaultpixel") { it.write(ByteArray(channels) { outside.toByte() }) }
            if (channels == 4 && profile != null) out.entry("$name.icc") { it.write(profile) }
        } finally {
            f.delete()
        }
    }

    /** Un riquadro non compresso: qui i canali stanno insieme, punto per punto. */
    private fun raw(b: ByteArray, channels: Int): ByteArray {
        val n = b.size / channels
        return ByteArray(b.size + 1).also { for (i in 0 until n) for (c in 0 until channels) it[1 + i * channels + c] = b[c * n + i] }
    }

    private companion object {
        const val NAME = "CasaDoc"
    }
}

/** Apre un file di Krita, di chiunque sia. */
internal class KraOpener(private val file: File, private val store: PixelStore, private val progress: (Float) -> Unit = {}) {
    private val lost = LinkedHashSet<Lost>()
    private lateinit var pack: Pack

    /** Le voci coi punti, per nome del livello: la cartella ha il nome dell'immagine, che può essere qualunque. */
    private lateinit var entries: Map<String, String>
    private var points = 0L
    private var wide = false
    private var width = 0
    private var height = 0
    private var total = 1
    private var done = 0

    fun open(): Opened = Pack(file).use { zip ->
        pack = zip
        entries = zip.zip.entries().asSequence().filter { "/layers/" in it.name }.associate { it.name.substringAfterLast("/layers/") to it.name }
        val image = zip.xml(Kra.DOCUMENT, 32 shl 20).child("IMAGE") ?: throw IOException("nessuna immagine")
        width = image["width"]?.toIntOrNull() ?: 0
        height = image["height"]?.toIntOrNull() ?: 0
        if (width !in 1..300_000 || height !in 1..300_000 || width.toLong() * height > 600_000_000) throw IOException("misure")
        OwnData.read(zip, store, width, height) { place, r -> pixels(place["layer"].text ?: throw IOException("punti"), "RGBA", null, r.width to r.height).first }?.let { return Opened(it, emptySet(), null) }
        points = 0
        lost.clear()
        wide = image["profile"]?.contains("P3") == true
        total = image.descendants().count { it.name == "layer" }.coerceAtLeast(1)
        val layers = image.child("layers")?.let { stack(it, 0) }.orEmpty()
        progress(0.9f)
        val whole = if (zip.has(Kra.WHOLE)) runCatching { picture(Kra.WHOLE) }.getOrNull()?.takeIf { it.width == width && it.height == height } else null
        progress(1f)
        val density = image["x-res"]?.toFloatOrNull()?.takeIf { it in 1f..30_000f } ?: 72f
        Opened(PhotoProject(width, height, layers.ifEmpty { listOf(Layer(Edits.newId(), "", Picture(whole ?: throw IOException("nessuna immagine")))) }, wide, density), lost, whole.takeIf { layers.isNotEmpty() })
    }

    /** I livelli dal più basso. */
    private fun stack(s: XmlNode, deep: Int): List<Layer> {
        if (deep > 50) throw IOException("troppi gruppi")
        val out = ArrayList<Layer>()
        for (n in s.children("layer").reversed()) {
            val shown = n["visible"] != "0"
            val content = when (n["nodetype"]) {
                "paintlayer" -> try {
                    val (r, at) = pixels(n["filename"].orEmpty(), n["colorspacename"] ?: "RGBA", null, null)
                    Picture(r, place(n, at))
                } catch (e: Unknown) {
                    lost += Lost.COLORS
                    null
                } catch (e: IOException) {
                    lost += Lost.DAMAGED
                    null
                }
                "grouplayer" -> n.child("layers")?.let { stack(it, deep + 1) }?.ifEmpty { null }?.let { Group(it, n["passthrough"] == "1") }
                "adjustmentlayer" -> null.also { lost += Lost.ADJUSTMENTS }
                "clonelayer", "filelayer" -> null.also { lost += Lost.SMART }
                else -> null.also { lost += Lost.SHAPES }
            }
            progress(0.05f + 0.85f * ++done / total)
            if (content == null) continue
            if (!n["layerstyle"].isNullOrEmpty()) lost += Lost.EFFECTS
            val blend = Kra.blend(n["compositeop"])
            if (blend == null && shown) lost += Lost.BLENDING
            // la trasparenza presa da sotto: lì vale tutto quello che c'è sotto nel gruppo, qui solo un livello
            val flags = n["channelflags"].orEmpty()
            val clipped = flags.length > 1 && flags.last() == '0' && flags.dropLast(1).all { it == '1' } && out.isNotEmpty()
            if (shown && (clipped && out.count { !it.clipped } > 1 || !clipped && '0' in flags && out.isNotEmpty())) lost += Lost.BLENDING
            out += Layer(Edits.newId(), n["name"].orEmpty().take(200), content, ((n["opacity"]?.toIntOrNull() ?: 255) / 255f).coerceIn(0f, 1f), blend ?: Blend.NORMAL, shown, n["locked"] == "1", clipped, mask = mask(n.child("masks")))
        }
        return out
    }

    private fun place(n: XmlNode, at: Pair<Int, Int>): Affine {
        val (x, y) = (n["x"]?.toIntOrNull() ?: 0) to (n["y"]?.toIntOrNull() ?: 0)
        if (abs(x) > 1_000_000 || abs(y) > 1_000_000) throw IOException("posto")
        return Affine.move((x + at.first).toDouble(), (y + at.second).toDouble())
    }

    private fun mask(n: XmlNode?): Mask? {
        var found: Mask? = null
        for (m in n?.children("mask").orEmpty()) {
            val on = m["visible"] != "0"
            if (m["nodetype"] == "selectionmask") continue
            if (m["nodetype"] != "transparencymask" || found != null) {
                if (on) lost += Lost.EFFECTS
                continue
            }
            try {
                val name = m["filename"].orEmpty() + ".pixelselection"
                val outside = default(name, 1)?.get(0)?.toInt()?.and(255) ?: 0
                val (r, at) = pixels(name, "", outside, null)
                found = Mask(r, place(m, at), outside, on)
            } catch (e: IOException) {
                lost += Lost.DAMAGED
            }
        }
        return found
    }

    /** I colori di un livello non si sanno leggere. */
    private class Unknown : IOException("colori")

    private fun default(name: String, size: Int) = entries["$name.defaultpixel"]?.let { pack.bytes(it, 64) }?.takeIf { it.size == size }

    /**
     * I punti della voce [name] e dove comincia il primo; con [outside] sono una maschera. [size]: le misure, quando si sanno già: un livello scritto da
     * noi parte sempre da zero.
     */
    private fun pixels(name: String, space: String, outside: Int?, size: Pair<Int, Int>?): Pair<PixelRef, Pair<Int, Int>> {
        val entry = entries[name] ?: throw IOException("manca $name")
        val color = Color(space, outside != null, name)
        // la cartella nasce col primo livello scritto, che può essere questo
        if (!store.folder.isDirectory && !store.folder.mkdirs()) throw IOException("cartella dei punti")
        val f = File.createTempFile("riquadri", null, store.folder)
        try {
            pack.stream(entry).use { s ->
                f.outputStream().use { out ->
                    // quanto pesa davvero lo dice solo leggerla
                    var left = width.toLong() * height * color.bytes * 9 + (256L shl 20)
                    val part = ByteArray(1 shl 16)
                    while (true) {
                        val n = s.read(part)
                        if (n < 0) break
                        left -= n
                        if (left < 0) throw IOException("troppi punti")
                        out.write(part, 0, n)
                    }
                }
            }
            return Input(f).use { read(it, name, color, outside, size) }
        } finally {
            f.delete()
        }
    }

    private class Tile(val at: Long, val size: Int)

    private fun read(f: Input, name: String, color: Color, outside: Int?, size: Pair<Int, Int>?): Pair<PixelRef, Pair<Int, Int>> {
        var at = 0L
        fun line(): String {
            val n = minOf(80L, f.size - at)
            val b = if (n > 0) f.bytes(at, n) else throw IOException("riquadri")
            val end = b.indexOf('\n'.code.toByte())
            if (end < 0) throw IOException("riquadri")
            at += end + 1
            return String(b, 0, end, Charsets.ISO_8859_1)
        }
        val head = HashMap<String, Int>()
        while ("DATA" !in head) line().split(' ').let { (it.size == 2 && head.size < 8 && it[1].toIntOrNull() != null).also { ok -> if (!ok) throw IOException("riquadri") }; head[it[0]] = it[1].toInt() }
        val s = Kra.SIDE
        if (head["VERSION"] != 2 || head["TILEWIDTH"] != s || head["TILEHEIGHT"] != s || head["PIXELSIZE"] != color.bytes) throw IOException("riquadri")
        val tiles = HashMap<Long, Tile>()
        var (left, top) = Int.MAX_VALUE to Int.MAX_VALUE
        var (right, bottom) = Int.MIN_VALUE to Int.MIN_VALUE
        fun reach(l: Int, t: Int, r: Int, b: Int) {
            left = minOf(left, l)
            top = minOf(top, t)
            right = maxOf(right, r)
            bottom = maxOf(bottom, b)
        }
        repeat(head.getValue("DATA")) {
            val v = line().split(',')
            val (x, y, n) = listOf(0, 1, 3).map { v.getOrNull(it)?.toIntOrNull() ?: throw IOException("riquadro") }
            if (abs(x) > 1_000_000 || abs(y) > 1_000_000 || x % s != 0 || y % s != 0 || n !in 1..(s * s * color.bytes + 1) || n > f.size - at) throw IOException("riquadro")
            tiles[key(x / s, y / s)] = Tile(at, n)
            at += n
            reach(x, y, x + s, y + s)
        }
        val plain = default(name, color.bytes)?.let { color.of(it, 0) } ?: outside ?: 0
        // dove non c'è un riquadro vale questo colore: se si vede, riempie almeno l'immagine
        if (size != null) {
            left = 0
            top = 0
            right = size.first
            bottom = size.second
        } else if (tiles.isEmpty() || outside == null && plain ushr 24 != 0) reach(0, 0, if (plain == 0 || outside != null) 1 else width, if (plain == 0 || outside != null) 1 else height)
        val (w, h) = right - left to bottom - top
        points += w.toLong() * h
        if (w !in 1..300_000 || h !in 1..300_000 || points > 1_500_000_000L) throw IOException("troppi punti")
        val broken = AtomicBoolean()
        val across = (w + s - 1) / s
        val ref = store.create(w, h, if (outside != null) 1 else 4).use { out ->
            val band = IntArray(w * s)
            for (y in 0 until h step s) {
                val rows = minOf(s, h - y)
                val packed = Array(across) { x -> tiles[key(left / s + x, (top + y) / s)]?.let { f.bytes(it.at, it.size.toLong()) } }
                IntStream.range(0, across).parallel().forEach { x ->
                    val n = minOf(s, w - x * s)
                    val b = packed[x]?.let { runCatching { color.tile(it) }.getOrElse { broken.set(true); null } }
                    for (r in 0 until rows) for (i in 0 until n) band[r * w + x * s + i] = if (b == null) plain else b[r * s + i]
                }
                out.rows(band, rows)
            }
            out.finish()
        }
        if (broken.get()) lost += Lost.DAMAGED
        return ref to (left to top)
    }

    private fun key(x: Int, y: Int) = x.toLong() shl 32 or (y.toLong() and 0xffffffffL)

    /** Da come sono scritti i punti a come li teniamo. */
    private inner class Color(space: String, private val mask: Boolean, name: String) {
        private val gray = space.contains("GRAY", true)
        private val real = !mask && space.contains(Regex("F(16|32)"))
        private val size = if (mask) 1 else if (space.endsWith("32")) 4 else if (space.endsWith("16")) 2 else 1
        private val channels = if (mask) 1 else if (gray) 2 else 4
        val bytes = size * channels
        private val linear: Boolean

        init {
            if (!mask && !gray && !space.startsWith("RGBA")) throw Unknown()
            if (size > 1) lost += Lost.DEPTH
            val profile = if (mask) null else entries["$name.icc"]?.let { pack.bytes(it, 16 shl 20) }
            linear = profile?.let(::linear) ?: false
        }

        private val table = if (size == 4 || real) null else IntArray(if (size == 1) 256 else 65536) { v -> (v / (if (size == 1) 255f else 65535f)).let { Xcf.byte(if (linear) Xcf.shown(it) else it) } }

        private fun value(b: ByteArray, at: Int, color: Boolean): Int {
            fun u(i: Int) = b[at + i].toInt() and 255
            if (size == 1) return if (color && table != null) table[u(0)] else u(0)
            if (!real) return (u(0) or (u(1) shl 8)).let { if (color && table != null) table[it] else (it * 255 + 32767) / 65535 }
            val v = (if (size == 2) Xcf.half(u(0) or (u(1) shl 8)) else Float.fromBits(u(0) or (u(1) shl 8) or (u(2) shl 16) or (u(3) shl 24))).let { if (it.isFinite()) it else 0f }
            return Xcf.byte(if (color && linear) Xcf.shown(v) else v)
        }

        fun of(b: ByteArray, at: Int): Int {
            if (mask) return b[at].toInt() and 255
            val alpha = value(b, at + (channels - 1) * size, false) shl 24
            if (gray) return value(b, at, true) * 0x10101 or alpha
            val (first, middle, last) = Triple(value(b, at, true), value(b, at + size, true), value(b, at + 2 * size, true))
            // i numeri interi cominciano dal blu, quelli con la virgola dal rosso
            return (if (real) first or (last shl 16) else last or (first shl 16)) or (middle shl 8) or alpha
        }

        fun tile(b: ByteArray): IntArray {
            val n = Kra.SIDE * Kra.SIDE
            if (b[0].toInt() != 1) {
                if (b.size != n * bytes + 1) throw IOException("riquadro")
                return IntArray(n) { of(b, 1 + it * bytes) }
            }
            val apart = Lzf.unpack(b, 1, n * bytes)
            val one = ByteArray(bytes)
            return IntArray(n) { i ->
                for (c in 0 until bytes) one[c] = apart[c * n + i]
                of(one, 0)
            }
        }
    }

    /** Un profilo ICC coi valori di luce vera: la curva del rosso, o del grigio, è una retta. */
    private fun linear(b: ByteArray): Boolean = runCatching {
        val f = Input(b)
        for (i in 0 until f.u32(128).coerceAtMost(100)) {
            val tag = f.text(132 + i * 12, 4)
            if (tag != "rTRC" && tag != "kTRC") continue
            val at = f.u32(136 + i * 12)
            return@runCatching when (f.text(at, 4)) {
                "curv" -> f.u32(at + 8).let { it == 0L || it == 1L && f.u16(at + 12) == 256 }
                "para" -> f.u16(at + 8) == 0 && f.u32(at + 12) == 65536L
                else -> false
            }
        }
        false
    }.getOrDefault(false)

    private fun picture(name: String): PixelRef = PngReader(pack.stream(name)).use { png ->
        if (png.width != width || png.height != height) throw IOException("misure")
        val line = IntArray(png.width)
        store.create(png.width, png.height).use { w ->
            repeat(png.height) {
                png.row(line)
                w.rows(line, 1)
            }
            w.finish()
        }
    }
}
