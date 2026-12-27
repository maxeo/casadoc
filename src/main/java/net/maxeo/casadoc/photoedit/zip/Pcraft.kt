package net.maxeo.casadoc.photoedit.zip

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNull
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photo.decode.Colors
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Hues
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Lost
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.Opened
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.STILL
import net.maxeo.casadoc.photoedit.Selections
import net.maxeo.casadoc.photoedit.Shift
import net.maxeo.casadoc.photoedit.exact
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.maskRows
import net.maxeo.casadoc.photoedit.psd.PsdAdjustments
import net.maxeo.casadoc.retouch.Affine
import java.io.File
import java.io.IOException
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * I file .pcraft: uno ZIP con `manifest.json`, che descrive i livelli, e i punti a riquadri di 256 in `tiles/`, ognuno col nome della sua impronta
 * BLAKE3. Un riquadro che manca è tutto del colore di fondo. I livelli non hanno una posizione: i riquadri si contano dall'angolo dell'immagine.
 */
internal object Pcraft {
    const val MANIFEST = "manifest.json"
    const val WHOLE = "composite/preview.png"
    const val SMALL = "thumb.png"
    const val SIDE = 256

    private val NAMES = mapOf(Blend.DODGE to "ColorDodge", Blend.BURN to "ColorBurn", Blend.ADD to "LinearDodge")
    fun name(b: Blend) = NAMES[b] ?: b.name.split('_').joinToString("") { it[0] + it.drop(1).lowercase() }
    fun blend(name: String?) = Blend.entries.find { name(it) == name }

    /** La misura scritta in [pack]. */
    fun size(document: JsonObject?): Pair<Int, Int> {
        val s = document?.get("size") as? JsonObject
        fun of(n: String) = (s?.get(n) as? JsonNumber)?.raw?.toIntOrNull() ?: 0
        val (w, h) = of("width") to of("height")
        if (w !in 1..300_000 || h !in 1..300_000 || w.toLong() * h > 600_000_000) throw IOException("misure")
        return w to h
    }

    fun document(pack: Pack) = pack.json(MANIFEST)?.get("document") as? JsonObject ?: throw IOException("manifest")
}

private fun num(v: Int) = JsonNumber(v.toLong())
private fun num(v: Float) = JsonNumber(v.toString())
private val EMPTY = JsonArray(emptyList())
private fun nums(vararg v: Float) = JsonArray(v.map(::num))

/** Un oggetto dove anche quello che manca si scrive: chi legge vuole ogni campo. */
private fun full(vararg fields: Pair<String, JsonValue?>) = JsonObject(*fields.map { (k, v) -> k to (v ?: JsonNull) }.toTypedArray())

internal class PcraftWriter(store: PixelStore, drawing: Drawing, folder: File, private val app: String) : ZipFormat(store, drawing, folder) {
    private val written = HashSet<String>()
    private var next = 1
    private var done = 0

    override fun native(a: Adjustment) = PsdAdjustments.native(a)

    override fun file(out: PackWriter, layers: List<Layer>, progress: (Float) -> Unit) {
        val total = layers.sumOf { it.all.size }.coerceAtLeast(1)
        val all = JsonArray(layers.map { layer(out, it) { progress(done.toFloat() / total) } })
        out.stored(Pcraft.SMALL, small(256, null))
        out.stored(Pcraft.WHOLE, small(1024, null))
        val document = full(
            "id" to num(1), "name" to JsonText("CasaDoc"), "size" to full("width" to num(p.width), "height" to num(p.height)), "resolution_dpi" to num(p.density), "mode" to JsonText("Rgb"), "depth" to JsonText("U8"), "icc_profile" to null, "layers" to all,
            "channels" to EMPTY, "guides" to full("horizontal" to EMPTY, "vertical" to EMPTY), "ruler_origin" to nums(0f, 0f), "selection" to null, "metadata" to full("xmp" to null, "exif" to null, "psd_resources" to EMPTY, "psd_global_blocks" to EMPTY),
            "global_light" to full("angle" to num(120f), "altitude" to num(30f)), "paths" to EMPTY, "work_path" to null, "clipping_path" to null, "quick_mask" to null, "patterns" to EMPTY, "color_table" to null, "duotone" to null, "layer_comps" to EMPTY,
            "last_applied_comp" to null, "last_document_state" to null, "variables" to full("defs" to EMPTY, "data_sets" to EMPTY, "active" to null), "timeline" to null,
            "measurement" to full("scale" to full("pixel_length" to num(1f), "logical_length" to num(1f), "units" to JsonText("pixels")), "count_groups" to EMPTY, "active_count_group" to num(0), "ruler" to null), "notes" to EMPTY,
            "text_styles" to full("character" to EMPTY, "paragraph" to EMPTY, "basic" to full("id" to num(0), "name" to JsonText("Basic Paragraph"), "para_attrs" to JsonObject(), "char_attrs" to JsonObject()), "psd_raw" to null),
        )
        out.entry(Pcraft.MANIFEST) { it.write(Json.compact(full("format_version" to num(1), "generator" to JsonText(app), "document" to document, "thumbnail" to JsonText(Pcraft.SMALL), "composite" to JsonText(Pcraft.WHOLE))).toByteArray()) }
    }

    private fun layer(out: PackWriter, l: Layer, step: () -> Unit): JsonObject {
        val id = next++
        val c = l.content
        val content = when (c) {
            is Group -> full("kind" to JsonText("group"), "children" to JsonArray(c.layers.map { layer(out, it, step) }), "expanded" to JsonBool(true), "artboard" to null)
            is Adjust -> full("kind" to JsonText("adjustment"), "adjustment" to PcraftAdjustments.write(c.settings))
            is Picture -> full("kind" to JsonText("raster"), "surface" to picture(out, c))
        }
        done++
        step()
        return full(
            "id" to num(id), "name" to JsonText(l.name), "visible" to JsonBool(l.visible), "locks" to full(*listOf("transparency", "pixels", "position", "artboard").map { it to JsonBool(false) }.toTypedArray(), "all" to JsonBool(l.locked)),
            "blend" to JsonText(if ((c as? Group)?.through == true) "PassThrough" else Pcraft.name(l.blend)), "opacity" to num(l.opacity), "fill_opacity" to num(l.fill), "clipped" to JsonBool(l.clipped), "mask" to l.mask?.let { mask(out, it) },
            "vector_mask" to null, "effects" to full("enabled" to JsonBool(true), "items" to EMPTY, "psd_raw" to null, "reference" to null), "label" to JsonText("None"), "content" to content, "psd_blocks" to EMPTY, "psd_id" to num(id), "fill_cache" to null,
            "link_group" to null, "video" to null,
        )
    }

    private fun picture(out: PackWriter, c: Picture): JsonObject {
        val a = area(c)
        val surface = surface(out, a, 4, 0) { rows -> strips(c, a, 256, rows) }
        if (direct(c) && from(c.pixels) === store && !p.wide) places.putIfAbsent(c.pixels.name, JsonObject("surface" to surface, "left" to num(a.left), "top" to num(a.top)))
        return surface
    }

    private fun mask(out: PackWriter, m: Mask): JsonObject {
        val straight = m.place.exact
        val a = if (straight) Area(m.place.c.roundToInt(), m.place.f.roundToInt(), m.pixels.width, m.pixels.height) else Area(0, 0, p.width, p.height)
        val surface = surface(out, a, 1, m.outside) { rows ->
            val into = IntArray(a.width * minOf(256, a.height))
            for (top in 0 until a.height step 256) minOf(256, a.height - top).let { n ->
                if (straight) store.read(m.pixels, 0, 0, top, a.width, n, into) else store.maskRows(m.copy(on = true), 0, top, a.width, n, into)
                rows(into, n)
            }
        }
        if (straight) places.putIfAbsent(m.pixels.name, JsonObject("surface" to surface, "left" to num(a.left), "top" to num(a.top)))
        return full("surface" to surface, "enabled" to JsonBool(m.on), "linked" to JsonBool(true), "density" to num(1f), "feather" to num(0f))
    }

    /** I punti di [a] divisi nei riquadri dell'immagine; quelli tutti di [ground] non si scrivono. */
    private fun surface(out: PackWriter, a: Area, channels: Int, ground: Int, read: ((IntArray, Int) -> Unit) -> Unit): JsonObject {
        val s = Pcraft.SIDE
        val tiles = ArrayList<JsonValue>()
        if (!a.empty) {
            val first = Math.floorDiv(a.left, s)
            val last = Math.floorDiv(a.left + a.width - 1, s)
            val band = Array(last - first + 1) { ByteArray(s * s * channels).also { b -> if (ground != 0) b.fill(ground.toByte()) } }
            var y = a.top
            fun flush(ty: Int) {
                for ((i, b) in band.withIndex()) {
                    if (b.any { it != ground.toByte() }) {
                        val hash = Blake3.hash(b)
                        if (written.add(hash)) out.entry("tiles/$hash.zst") { it.write(Zstd.wrap(b)) }
                        tiles += JsonObject("tx" to num(first + i), "ty" to num(ty), "hash" to JsonText(hash))
                    }
                    b.fill(ground.toByte())
                }
            }
            read { pixels, count ->
                for (row in 0 until count) {
                    val line = Math.floorMod(y, s) * s
                    for (x in 0 until a.width) {
                        val at = a.left + x - first * s
                        val b = band[at / s]
                        val to = (line + at % s) * channels
                        val v = pixels[row * a.width + x]
                        if (channels == 1) b[to] = v.toByte() else {
                            val c = if (p.wide) Wide.narrow(v) else v
                            b[to] = c.toByte()
                            b[to + 1] = (c shr 8).toByte()
                            b[to + 2] = (c shr 16).toByte()
                            b[to + 3] = (c ushr 24).toByte()
                        }
                    }
                    y++
                    if (Math.floorMod(y, s) == 0 || y == a.top + a.height) flush(Math.floorDiv(y - 1, s))
                }
            }
        }
        return full("format" to full("mode" to JsonText(if (channels == 1) "Grayscale" else "Rgb"), "sample" to JsonText("U8"), "alpha" to JsonBool(channels == 4)), "default" to JsonText("%02x".format(ground).repeat(channels)), "tiles" to JsonArray(tiles))
    }
}

/** Da Display P3 a sRGB: il formato qui si scrive senza profilo. Quello che sRGB non ha si ferma al più vicino. */
private object Wide {
    private val open = FloatArray(256) { i -> (i / 255f).let { if (it <= 0.04045f) it / 12.92f else ((it + 0.055f) / 1.055f).pow(2.4f) } }
    private val shut = ByteArray(4097) { i -> (i / 4096f).let { if (it <= 0.0031308f) it * 12.92f else 1.055f * it.pow(1 / 2.4f) - 0.055f }.let { (it * 255).roundToInt().toByte() } }

    fun narrow(c: Int): Int {
        val r = open[c and 255]
        val g = open[c shr 8 and 255]
        val b = open[c shr 16 and 255]
        fun part(v: Float) = shut[(v * 4096).roundToInt().coerceIn(0, 4096)].toInt() and 255
        return part(1.2249401f * r - 0.2249404f * g) or (part(-0.0420569f * r + 1.0420571f * g) shl 8) or (part(-0.0196376f * r - 0.0786361f * g + 1.0982735f * b) shl 16) or (c and 0xff000000.toInt())
    }
}

/** Le regolazioni come le dice il formato; misure da 0 a 1 dove qui vanno da 0 a 255. */
internal object PcraftAdjustments {
    fun write(a: Adjustment): JsonValue = when (a) {
        is Levels -> JsonObject("Levels" to full("master" to range(a.all), "per_channel" to JsonArray(listOf(a.red, a.green, a.blue).map(::range)), "space" to JsonText("Rgb"), "black" to range(Range())))
        is Curves -> JsonObject("Curves" to full("master" to knots(a.all), "per_channel" to JsonArray(listOf(a.red, a.green, a.blue).map(::knots)), "space" to JsonText("Rgb"), "black" to EMPTY, "pencil" to JsonBool(false)))
        is HueSaturation -> JsonObject("HueSaturation" to full(
            "hue" to num(a.all.hue.toFloat()), "saturation" to num(a.all.saturation.toFloat()), "lightness" to num(a.all.lightness.toFloat()), "colorize" to JsonBool(a.colorize),
            "ranges" to JsonArray(a.each.mapIndexed { i, s -> full("hue" to num(s.hue.toFloat()), "saturation" to num(s.saturation.toFloat()), "lightness" to num(s.lightness.toFloat()), "bounds" to JsonArray(rising(a.bands[i]).map { num(it.toFloat()) })) }),
        ))
        is Balance -> JsonObject("ColorBalance" to full("shadows" to floats(a.shadows), "midtones" to floats(a.midtones), "highlights" to floats(a.highlights), "preserve_luminosity" to JsonBool(a.keepLight)))
        is BlackWhite -> JsonObject("BlackWhite" to full("weights" to floats(a.each), "tint" to a.tint?.let { t -> nums((t shr 16 and 255) / 255f, (t shr 8 and 255) / 255f, (t and 255) / 255f) }))
        is Exposure -> JsonObject("Exposure" to full("exposure" to num(a.exposure), "offset" to num(a.offset), "gamma" to num(a.gamma)))
        is Mixer -> JsonObject("ChannelMixer" to full("matrix" to JsonArray(a.rows.map { r -> nums(*FloatArray(4) { r[it] / 100f }) }), "monochrome" to JsonBool(false)))
        Invert -> JsonText("Invert")
        else -> throw IOException("regolazione")
    }

    private fun floats(v: List<Int>) = nums(*FloatArray(v.size) { v[it].toFloat() })
    private fun range(r: Range) = full("in_black" to num(r.black / 255f), "in_white" to num(r.white / 255f), "gamma" to num(r.gamma), "out_black" to num(r.outBlack / 255f), "out_white" to num(r.outWhite / 255f))
    private fun knots(k: List<Knot>) = JsonArray(k.map { full("input" to num(it.x / 255f), "output" to num(it.y / 255f)) })

    /** La banda dei rossi comincia prima dello zero: 315, 345, 15, 45 diventa -45, -15, 15, 45. */
    private fun rising(b: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        for (v in b) out += out.lastOrNull()?.let { last -> var x = v; while (x < last) x += 360; x } ?: v
        return if (out.last() > 360) out.map { it - 360 } else out
    }

    /** Null se è una regolazione che qui non c'è. */
    fun read(v: JsonValue?): Adjustment? {
        if (v.text == "Invert") return Invert
        val (name, o) = (v as? JsonObject)?.fields?.entries?.firstOrNull()?.let { it.key to (it.value as? JsonObject ?: return null) } ?: return null
        fun f(o: JsonObject?, n: String, other: Float = 0f) = (o?.get(n) as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: other
        fun byte(o: JsonObject?, n: String, other: Float) = (f(o, n, other) * 255).roundToInt().coerceIn(0, 255)
        fun list(x: JsonValue?) = (x as? JsonArray)?.items.orEmpty()
        fun ints(x: JsonValue?, scale: Float = 1f) = list(x).map { (((it as? JsonNumber)?.double ?: 0.0) * scale).let { d -> if (d.isFinite()) d.coerceIn(-1000.0, 1000.0).roundToInt() else 0 } }
        fun range(x: JsonValue?) = (x as? JsonObject).let { Range(byte(it, "in_black", 0f).coerceAtMost(253), f(it, "gamma", 1f).coerceIn(0.01f, 9.99f), byte(it, "in_white", 1f).coerceAtLeast(2), byte(it, "out_black", 0f), byte(it, "out_white", 1f)) }
        fun knots(x: JsonValue?) = list(x).map { Knot(byte(it as? JsonObject, "input", 0f), byte(it as? JsonObject, "output", 0f)) }.sortedBy { it.x }.distinctBy { it.x }.take(64).takeIf { it.size > 1 } ?: Curves.LINE
        return when (name) {
            "Levels" -> list(o["per_channel"]).map(::range).let { c -> Levels(range(o["master"]), c.getOrElse(0) { Range() }, c.getOrElse(1) { Range() }, c.getOrElse(2) { Range() }) }
            "Curves" -> list(o["per_channel"]).map(::knots).let { c -> Curves(knots(o["master"]), c.getOrElse(0) { Curves.LINE }, c.getOrElse(1) { Curves.LINE }, c.getOrElse(2) { Curves.LINE }) }
            "HueSaturation" -> {
                fun shift(x: JsonObject?) = Shift(f(x, "hue").roundToInt().coerceIn(-360, 360), f(x, "saturation").roundToInt().coerceIn(-100, 100), f(x, "lightness").roundToInt().coerceIn(-100, 100))
                val r = list(o["ranges"]).map { it as? JsonObject }
                val bands = r.map { x -> ints(x?.get("bounds")).map { it.mod(360) } }
                HueSaturation(shift(o), if (r.size == 6) r.map(::shift) else List(6) { Shift() }, (o["colorize"] as? JsonBool)?.value == true, if (bands.size == 6 && bands.all { it.toSet().size >= 3 && it.size == 4 }) bands else Hues.BANDS)
            }
            "ColorBalance" -> listOf("shadows", "midtones", "highlights").map { n -> ints(o[n]).map { it.coerceIn(-100, 100) } }.takeIf { all -> all.all { it.size == 3 } }?.let { Balance(it[0], it[1], it[2], (o["preserve_luminosity"] as? JsonBool)?.value != false) }
            "BlackWhite" -> ints(o["weights"]).takeIf { it.size == 6 }?.let { w -> BlackWhite(w.map { it.coerceIn(-200, 300) }, ints(o["tint"], 255f).takeIf { it.size >= 3 }?.map { it.coerceIn(0, 255) }?.let { (it[0] shl 16) or (it[1] shl 8) or it[2] }) }
            "Exposure" -> Exposure(f(o, "exposure").coerceIn(-20f, 20f), f(o, "offset").coerceIn(-1f, 1f), f(o, "gamma", 1f).coerceIn(0.01f, 9.99f))
            "ChannelMixer" -> list(o["matrix"]).map { r -> ints(r, 100f).map { it.coerceIn(-200, 200) } }.takeIf { m -> m.isNotEmpty() && m.all { it.size == 4 } }?.let { m -> if ((o["monochrome"] as? JsonBool)?.value == true) Mixer(List(3) { m[0] }) else if (m.size == 3) Mixer(m) else null }
            "BrightnessContrast" -> PsdAdjustments.brightness(f(o, "brightness").roundToInt().coerceIn(-150, 150), f(o, "contrast").roundToInt().coerceIn(-100, 100), (o["legacy"] as? JsonBool)?.value == true)
            else -> null
        }
    }
}

/** Apre un .pcraft, di chiunque sia: quello che non torna ferma tutto con un'eccezione, o si salta. */
internal class PcraftOpener(private val file: File, private val store: PixelStore, private val progress: (Float) -> Unit = {}) {
    private val lost = LinkedHashSet<Lost>()
    private lateinit var pack: Pack
    private var width = 0
    private var height = 0
    private var points = 0L
    private var count = 0
    private var done = 0

    private class Format(val mode: String, val sample: String, val alpha: Boolean) {
        val colors = when (mode) { "Rgb", "Lab" -> 3; "Cmyk" -> 4; "Grayscale" -> 1; else -> throw IOException("colori $mode") }
        val channels = colors + if (alpha) 1 else 0
        val wide = when (sample) { "U8" -> 1; "U16" -> 2; "F32" -> 4; else -> throw IOException("punti $sample") }
        val bytes = channels * wide
    }

    fun open(): Opened = Pack(file).use { p ->
        pack = p
        val d = Pcraft.document(p)
        val (w, h) = Pcraft.size(d)
        width = w
        height = h
        OwnData.read(p, store, w, h) { place, ref -> own(place, ref) }?.let { return Opened(it, emptySet(), null) }
        points = 0
        lost.clear()
        if (d["depth"].text != "U8") lost += Lost.DEPTH
        if (d["mode"].text !in setOf("Rgb", "Grayscale")) lost += Lost.COLORS
        if ((d["channels"] as? JsonArray)?.items?.isNotEmpty() == true) lost += Lost.CHANNELS
        count = items(d["layers"]).size
        progress(0.1f)
        val layers = settled(layers(d["layers"], 0))
        // l'immagine composta è ridotta: serve solo se è a grandezza vera, o se non c'è altro
        val whole = runCatching { png(Pcraft.WHOLE) }.getOrNull()
        val density = (d["resolution_dpi"] as? JsonNumber)?.double?.toFloat()?.takeIf { it in 1f..30_000f } ?: 72f
        progress(1f)
        val all = layers.ifEmpty {
            val r = whole ?: throw IOException("nessuna immagine")
            lost += Lost.DAMAGED
            listOf(Layer(Edits.newId(), "", Picture(r, Affine(w.toDouble() / r.width, 0.0, 0.0, 0.0, h.toDouble() / r.height, 0.0))))
        }
        Opened(PhotoProject(w, h, all, density = density), lost, whole?.takeIf { layers.isNotEmpty() && it.width == w && it.height == h })
    }

    private fun items(v: JsonValue?) = (v as? JsonArray)?.items.orEmpty()

    private fun layers(v: JsonValue?, deep: Int): List<Layer> {
        if (deep > 50) throw IOException("troppi gruppi")
        return items(v).filterIsInstance<JsonObject>().mapNotNull { l ->
            if (++done > 4000) throw IOException("troppi livelli")
            val c = l["content"] as? JsonObject ?: return@mapNotNull null
            val content = content(c, deep)
            if (deep == 0) progress(0.1f + 0.8f * minOf(1f, done.toFloat() / count.coerceAtLeast(1)))
            layer(l, content ?: return@mapNotNull null)
        }
    }

    private fun settled(all: List<Layer>) = if (all.firstOrNull()?.clipped == true) listOf(all[0].copy(clipped = false)) + all.drop(1) else all

    private fun flag(o: JsonObject?, n: String) = (o?.get(n) as? JsonBool)?.value == true
    private fun part(o: JsonObject, n: String) = ((o[n] as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: 1f).coerceIn(0f, 1f)

    private fun layer(l: JsonObject, content: net.maxeo.casadoc.photoedit.Content): Layer {
        val effects = l["effects"] as? JsonObject
        if (items(effects?.get("items")).isNotEmpty()) lost += Lost.EFFECTS
        if (l["vector_mask"] is JsonObject) lost += Lost.SHAPES
        val name = l["blend"].text
        val blend = if (name == "PassThrough") Blend.NORMAL else Pcraft.blend(name) ?: Blend.NORMAL.also { lost += Lost.BLENDING }
        return Layer(Edits.newId(), l["name"].text.orEmpty().take(200), if (content is Group) content.copy(through = name == "PassThrough") else content, part(l, "opacity"), blend, (l["visible"] as? JsonBool)?.value != false,
            (l["locks"] as? JsonObject).let { flag(it, "all") || flag(it, "pixels") && flag(it, "position") }, flag(l, "clipped"), (l["mask"] as? JsonObject)?.let(::mask), part(l, "fill_opacity"))
    }

    private fun content(c: JsonObject, deep: Int): net.maxeo.casadoc.photoedit.Content? = when (val kind = c["kind"].text) {
        "group" -> layers(c["children"], deep + 1).let(::settled).takeIf { it.isNotEmpty() }?.let { Group(it) }
        "adjustment" -> PcraftAdjustments.read(c["adjustment"])?.let(::Adjust) ?: null.also { lost += Lost.ADJUSTMENTS }
        "raster" -> (c["surface"] as? JsonObject)?.let(::picture)
        "fill" -> solid(((c["fill"] as? JsonObject)?.get("Solid")) as? JsonObject).also { lost += Lost.SHAPES }
        else -> {
            lost += when (kind) { "text" -> Lost.TEXT; "shape" -> Lost.SHAPES; else -> Lost.SMART }
            // di testi, forme e oggetti il file ha anche i punti, già disegnati
            c.fields.values.firstNotNullOfOrNull { v -> (v as? JsonObject)?.takeIf { it["tiles"] is JsonArray && it["format"] is JsonObject } }?.let(::picture)
        }
    }

    private fun solid(s: JsonObject?): Picture? {
        val c = items(s?.get("c")).map { ((it as? JsonNumber)?.double ?: 0.0).coerceIn(0.0, 1.0).toFloat() }
        if (s == null || c.size < 4) return null
        val f = runCatching { Format(s["mode"].text ?: "Rgb", "U8", false) }.getOrNull() ?: return null
        return Picture(store.create(1, 1, intArrayOf(color(f, c[0], c[1], c[2], c[3], part(s, "alpha")))), Affine(width.toDouble(), 0.0, 0.0, 0.0, height.toDouble(), 0.0))
    }

    // ---------------------------------------------------------------- i punti

    private class Tile(val x: Int, val y: Int, val hash: String)
    private class Surface(val format: Format, val ground: ByteArray, val tiles: Map<Pair<Int, Int>, Tile>)

    private val HASH = Regex("[0-9a-f]{64}")

    private fun surface(o: JsonObject): Surface {
        val f = o["format"] as? JsonObject ?: throw IOException("punti")
        val format = Format(f["mode"].text ?: "", f["sample"].text ?: "", flag(f, "alpha"))
        val ground = (o["default"].text ?: "").chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray().let { if (it.size == format.bytes) it else ByteArray(format.bytes) }
        val tiles = items(o["tiles"]).filterIsInstance<JsonObject>().mapNotNull { t ->
            fun at(n: String) = (t[n] as? JsonNumber)?.raw?.toIntOrNull()?.takeIf { it in -4000..4000 }
            Tile(at("tx") ?: return@mapNotNull null, at("ty") ?: return@mapNotNull null, t["hash"].text?.takeIf(HASH::matches) ?: return@mapNotNull null)
        }
        return Surface(format, ground, tiles.associateBy { it.x to it.y })
    }

    private fun color(f: Format, a: Float, b: Float, c: Float, d: Float, alpha: Float): Int {
        fun part(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
        // i numeri a 32 bit sono luce vera, non valori da schermo
        fun shown(v: Float) = part(if (f.sample != "F32") v else if (v <= 0.0031308f) v * 12.92f else 1.055f * v.coerceAtLeast(0f).pow(1 / 2.4f) - 0.055f)
        val rgb = when (f.mode) {
            "Rgb" -> shown(a) or (shown(b) shl 8) or (shown(c) shl 16)
            "Grayscale" -> shown(a) * 0x10101
            "Cmyk" -> swapped(Colors.cmyk(part(a), part(b), part(c), part(d)))
            else -> swapped(Colors.lab(a * 100, b * 255 - 128, c * 255 - 128))
        }
        return rgb or (part(alpha) shl 24)
    }

    private fun swapped(c: Int) = c and 0xff00 or (c and 255 shl 16) or (c shr 16 and 255)

    private fun sample(f: Format, b: ByteArray, at: Int): Float = when (f.wide) {
        1 -> (b[at].toInt() and 255) / 255f
        2 -> ((b[at].toInt() and 255) or (b[at + 1].toInt() and 255 shl 8)) / 65535f
        else -> Float.fromBits((b[at].toInt() and 255) or (b[at + 1].toInt() and 255 shl 8) or (b[at + 2].toInt() and 255 shl 16) or (b[at + 3].toInt() shl 24)).let { if (it.isFinite()) it else 0f }
    }

    /** Il punto che comincia a [at]; in una maschera solo il suo valore. */
    private fun pixel(f: Format, b: ByteArray, at: Int, mask: Boolean): Int {
        if (f.sample == "U8" && f.mode == "Rgb") return (b[at].toInt() and 255) or (b[at + 1].toInt() and 255 shl 8) or (b[at + 2].toInt() and 255 shl 16) or ((if (f.alpha) b[at + 3].toInt() else 255) shl 24)
        val first = sample(f, b, at)
        if (mask) return (first * 255).roundToInt().coerceIn(0, 255)
        fun of(i: Int) = if (i < f.colors) sample(f, b, at + i * f.wide) else 0f
        return color(f, first, of(1), of(2), of(3), if (f.alpha) sample(f, b, at + f.colors * f.wide) else 1f)
    }

    /** Una zona dei punti di [s], in un file nostro. */
    private fun region(s: Surface, left: Int, top: Int, w: Int, h: Int, mask: Boolean): PixelRef {
        points += w.toLong() * h
        if (points > 1_500_000_000L) throw IOException("troppi punti")
        val side = Pcraft.SIDE
        val f = s.format
        val ground = pixel(f, s.ground, 0, mask)
        return store.create(w, h, if (mask) 1 else 4).use { out ->
            val band = IntArray(w * side)
            var y = top
            while (y < top + h) {
                val ty = Math.floorDiv(y, side)
                val rows = minOf((ty + 1) * side, top + h) - y
                band.fill(ground, 0, w * rows)
                val columns = (Math.floorDiv(left, side)..Math.floorDiv(left + w - 1, side)).toList()
                columns.parallelStream().forEach { tx ->
                    val t = s.tiles[tx to ty] ?: return@forEach
                    val name = "tiles/${t.hash}.zst"
                    val b = Zstd.unpack(synchronized(pack) { pack.bytes(name, side * side * f.bytes * 2 + 100_000) }, side * side * f.bytes)
                    val from = maxOf(left, tx * side)
                    val to = minOf(left + w, tx * side + side)
                    for (r in 0 until rows) {
                        var at = ((y + r - ty * side) * side + from - tx * side) * f.bytes
                        val line = r * w - left
                        for (x in from until to) {
                            band[line + x] = pixel(f, b, at, mask)
                            at += f.bytes
                        }
                    }
                }
                out.rows(band, rows)
                y += rows
            }
            out.finish()
        }
    }

    /** La zona dove [s] ha dei riquadri; di quello che esce molto dall'immagine si tiene solo la parte dentro. Null se non ce n'è. */
    private fun area(s: Surface): IntArray? {
        if (s.tiles.isEmpty()) return null
        val side = Pcraft.SIDE
        var (l, t) = s.tiles.keys.minOf { it.first } * side to s.tiles.keys.minOf { it.second } * side
        var (r, b) = (s.tiles.keys.maxOf { it.first } + 1) * side to (s.tiles.keys.maxOf { it.second } + 1) * side
        // i riquadri sul bordo vanno oltre l'immagine anche quando non c'è niente
        if (l >= -side && t >= -side && r <= width + side && b <= height + side || (r - l).toLong() * (b - t) > width.toLong() * height * 4 + 16_000_000) {
            l = maxOf(0, l)
            t = maxOf(0, t)
            r = minOf(width, r)
            b = minOf(height, b)
        }
        return if (r <= l || b <= t) null else intArrayOf(l, t, r - l, b - t)
    }

    private fun picture(o: JsonObject): Picture? = try {
        val s = surface(o)
        val a = area(s)
        when {
            a != null -> Picture(region(s, a[0], a[1], a[2], a[3], false), Affine.move(a[0].toDouble(), a[1].toDouble()))
            pixel(s.format, s.ground, 0, false) ushr 24 != 0 -> Picture(region(s, 0, 0, width, height, false))
            // un livello vuoto resta: ci si può disegnare
            else -> Picture(store.blank(width, height))
        }
    } catch (e: IOException) {
        lost += Lost.DAMAGED
        null
    }

    private fun mask(o: JsonObject): Mask? = try {
        val s = surface(o["surface"] as? JsonObject ?: throw IOException("maschera"))
        val outside = (sample(s.format, s.ground, 0) * 255).roundToInt().coerceIn(0, 255)
        val a = area(s)
        // quanto conta la maschera, e di quanto è sfumata: qui diventano punti
        val density = part(o, "density")
        val feather = ((o["feather"] as? JsonNumber)?.double ?: 0.0).coerceIn(0.0, 500.0)
        fun weak(v: Int) = (255 - (255 - v) * density).roundToInt()
        var ref = if (a == null) store.create(1, 1, intArrayOf(outside), 1) else region(s, a[0], a[1], a[2], a[3], true)
        var place = if (a == null) STILL else Affine.move(a[0].toDouble(), a[1].toDouble())
        if (feather > 0.5 && a != null) Selections(store).feathered(PhotoProject(width, height, emptyList(), selection = Mask(ref, place, outside)), feather.roundToInt())?.let {
            ref = it.pixels
            place = it.place
        }
        if (density < 1f) ref = store.create(ref.width, ref.height, 1).use { w ->
            for (top in 0 until ref.height step 256) minOf(256, ref.height - top).let { n -> store.read(ref, 0, 0, top, ref.width, n).let { v -> for (i in v.indices) v[i] = weak(v[i]); w.rows(v, n) } }
            w.finish()
        }
        Mask(ref, place, weak(outside), (o["enabled"] as? JsonBool)?.value != false)
    } catch (e: IOException) {
        lost += Lost.DAMAGED
        null
    }

    private fun own(place: JsonObject, ref: PixelRef): PixelRef {
        val s = surface(place["surface"] as? JsonObject ?: throw IOException("punti"))
        fun at(n: String) = (place[n] as? JsonNumber)?.raw?.toIntOrNull() ?: throw IOException("punti")
        return region(s, at("left"), at("top"), ref.width, ref.height, s.format.mode == "Grayscale")
    }

    private fun png(name: String): PixelRef = PngReader(pack.stream(name)).use { png ->
        if (png.width > 4096 || png.height > 4096) throw IOException("anteprima")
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
