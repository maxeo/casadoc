package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Mood

/** Un'immagine a livelli scritta in JSON: nella bozza, e accanto ai livelli nei file che si salvano. Quello che si legge non è fidato: le misure devono tornare. */
object ProjectJson {
    const val VERSION = 1

    fun write(p: PhotoProject): JsonObject = JsonObject(
        "version" to number(VERSION), "width" to number(p.width), "height" to number(p.height), "wide" to only(p.wide), "density" to number(p.density), "layers" to JsonArray(p.layers.map(::layer)), "selection" to p.selection?.let(::mask),
    )

    fun read(v: JsonValue): PhotoProject {
        val o = v as? JsonObject ?: throw JsonException("immagine")
        if (o.int("version") != VERSION) throw JsonException("versione")
        val p = PhotoProject(o.int("width"), o.int("height"), o.list("layers").map(::layer), o.flag("wide"), o.float("density", 72f).takeIf { it in 1f..30_000f } ?: 72f, o.obj("selection")?.let(::mask))
        if (p.width !in 1..MOST || p.height !in 1..MOST || p.all.distinctBy { it.id }.size != p.all.size) throw JsonException("misure")
        return p
    }

    private const val MOST = 300_000

    private fun layer(l: Layer): JsonObject = JsonObject(
        "id" to JsonText(l.id), "name" to JsonText(l.name), "opacity" to number(l.opacity).takeIf { l.opacity != 1f }, "fill" to number(l.fill).takeIf { l.fill != 1f }, "blend" to JsonText(l.blend.name).takeIf { l.blend != Blend.NORMAL },
        "hidden" to only(!l.visible), "locked" to only(l.locked), "clipped" to only(l.clipped), "tag" to number(l.tag).takeIf { l.tag != 0 },
        "mask" to l.mask?.let(::mask),
        "picture" to (l.content as? Picture)?.let { JsonObject("pixels" to pixels(it.pixels), "place" to place(it.place), "made" to it.made?.let(::made)) },
        "group" to (l.content as? Group)?.let { g -> JsonObject("through" to JsonBool(g.through), "layers" to JsonArray(g.layers.map(::layer))) },
        "adjust" to l.adjustment?.let(::adjustment),
    )

    private fun layer(o: JsonObject): Layer {
        val content = o.obj("picture")?.let { Picture(pixels(it), place(it), it.obj("made")?.let(::made)) } ?: o.obj("group")?.let { g -> Group(g.list("layers").map(::layer), g.flag("through")) }
            ?: o.obj("adjust")?.let { Adjust(adjustment(it)) } ?: throw JsonException("livello")
        return Layer(o.string("id"), o.string("name"), content, o.float("opacity", 1f).coerceIn(0f, 1f), o["blend"].text?.let { b -> Blend.entries.find { it.name == b } } ?: Blend.NORMAL,
            !o.flag("hidden"), o.flag("locked"), o.flag("clipped"), o.obj("mask")?.let(::mask), o.float("fill", 1f).coerceIn(0f, 1f), Tags.known((o["tag"] as? JsonNumber)?.raw?.toIntOrNull() ?: 0))
    }

    private fun mask(m: Mask) = JsonObject("pixels" to pixels(m.pixels), "place" to place(m.place), "outside" to number(m.outside), "off" to only(!m.on))
    private fun mask(o: JsonObject) = Mask(pixels(o), place(o), o.int("outside").coerceIn(0, 255), !o.flag("off"))

    private fun pixels(p: PixelRef) = JsonObject("name" to JsonText(p.name), "width" to number(p.width), "height" to number(p.height), "clear" to only(p.clear))

    private val NAME = Regex("[0-9A-Za-z-]{1,60}\\.px")

    private fun pixels(o: JsonObject): PixelRef {
        val p = o.obj("pixels") ?: throw JsonException("punti")
        // il nome diventa un percorso: solo quelli che facciamo noi
        return PixelRef(p.string("name").also { if (!NAME.matches(it)) throw JsonException("nome") }, p.int("width"), p.int("height"), p.flag("clear"))
    }

    private fun place(a: Affine) = JsonArray(listOf(a.a, a.b, a.c, a.d, a.e, a.f).map { JsonNumber(it) })

    private fun place(o: JsonObject): Affine {
        val v = (o["place"] as? JsonArray)?.items?.map { (it as? JsonNumber)?.double ?: Double.NaN }.orEmpty()
        if (v.size != 6 || v.any { !it.isFinite() || kotlin.math.abs(it) > 1e7 } || kotlin.math.abs(v[0] * v[4] - v[1] * v[3]) < 1e-9) throw JsonException("posto")
        return Affine(v[0], v[1], v[2], v[3], v[4], v[5])
    }

    // ---------------------------------------------------------------- testi, forme e disegni

    private fun made(m: Made) = JsonObject("place" to place(m.by), "art" to art(m.art))

    fun art(a: Art): JsonObject = when (a) {
        Ink -> JsonObject("kind" to JsonText("ink"))
        is Words -> JsonObject(
            "kind" to JsonText("words"), "text" to JsonText(a.text), "size" to number(a.size), "color" to number(a.color), "face" to JsonText(a.face.name), "bold" to only(a.bold), "italic" to only(a.italic), "align" to JsonText(a.align.name),
            "spacing" to number(a.spacing), "outline" to number(a.outline), "outlineColor" to number(a.outlineColor), "shadow" to only(a.shadow), "back" to a.back?.let(::number),
        )
        is Figure -> JsonObject(
            "kind" to JsonText("figure"), "figure" to JsonText(a.kind.name), "width" to number(a.width), "height" to number(a.height), "color" to number(a.color), "thick" to number(a.thick), "fill" to a.fill?.let(::number), "round" to number(a.round),
            "shadow" to only(a.shadow),
        )
    }

    private fun made(o: JsonObject) = Made(art(o.obj("art") ?: throw JsonException("disegno")), place(o))

    fun art(a: JsonObject): Art {
        fun color(name: String) = (a[name] as? JsonNumber)?.double?.toInt()?.and(0xffffff)
        fun size(name: String, most: Float = 100_000f) = a.float(name, 0f).coerceIn(-most, most)
        return when (a["kind"].text) {
            "ink" -> Ink
            "words" -> Words(a.string("text").take(5000), size("size").coerceAtLeast(1f), color("color") ?: 0, Face.entries.find { it.name == a["face"].text } ?: Face.PLAIN, a.flag("bold"), a.flag("italic"), Align.entries.find { it.name == a["align"].text } ?: Align.CENTER,
                a.float("spacing", 1.1f).coerceIn(0.5f, 3f), a.float("outline", 0f).coerceIn(0f, 1f), color("outlineColor") ?: 0, a.flag("shadow"), color("back"))
            "figure" -> Figure(FigureKind.entries.find { it.name == a["figure"].text } ?: throw JsonException("forma"), size("width"), size("height"), color("color") ?: 0, size("thick", 10_000f).coerceAtLeast(0f), color("fill"), a.float("round", 0f).coerceIn(0f, 1f), a.flag("shadow"))
            else -> throw JsonException("disegno")
        }
    }

    // ---------------------------------------------------------------- regolazioni

    fun adjustment(a: Adjustment): JsonObject = when (a) {
        is Light -> JsonObject("kind" to JsonText("light"), "light" to number(a.light), "contrast" to number(a.contrast), "shadows" to number(a.shadows), "highlights" to number(a.highlights), "saturation" to number(a.saturation), "warmth" to number(a.warmth))
        is Levels -> JsonObject("kind" to JsonText("levels"), "ranges" to JsonArray(listOf(a.all, a.red, a.green, a.blue).map { r -> numbers(r.black, r.gamma, r.white, r.outBlack, r.outWhite) }))
        is Curves -> JsonObject("kind" to JsonText("curves"), "curves" to JsonArray(listOf(a.all, a.red, a.green, a.blue).map { c -> JsonArray(c.map { numbers(it.x, it.y) }) }))
        is HueSaturation -> JsonObject("kind" to JsonText("hue"), "all" to shift(a.all), "each" to JsonArray(a.each.map(::shift)), "bands" to JsonArray(a.bands.map { numbers(*it.toTypedArray()) }), "colorize" to only(a.colorize))
        is Balance -> JsonObject("kind" to JsonText("balance"), "tones" to JsonArray(listOf(a.shadows, a.midtones, a.highlights).map { numbers(*it.toTypedArray()) }), "keepLight" to JsonBool(a.keepLight))
        is BlackWhite -> JsonObject("kind" to JsonText("gray"), "each" to numbers(*a.each.toTypedArray()), "tint" to a.tint?.let(::number))
        is Exposure -> JsonObject("kind" to JsonText("exposure"), "exposure" to number(a.exposure), "offset" to number(a.offset), "gamma" to number(a.gamma))
        Invert -> JsonObject("kind" to JsonText("invert"))
        is Mixer -> JsonObject("kind" to JsonText("mixer"), "rows" to JsonArray(a.rows.map { numbers(*it.toTypedArray()) }))
        is Sharpen -> JsonObject("kind" to JsonText("sharpen"), "amount" to number(a.amount), "radius" to number(a.radius))
        is Blur -> JsonObject("kind" to JsonText("blur"), "radius" to number(a.radius))
        is Grain -> JsonObject("kind" to JsonText("grain"), "amount" to number(a.amount), "size" to number(a.size))
        is Vignette -> JsonObject("kind" to JsonText("vignette"), "amount" to number(a.amount), "size" to number(a.size))
        is Filter -> JsonObject("kind" to JsonText("filter"), "mood" to JsonText(a.mood.name))
        is Style -> JsonObject("kind" to JsonText("style"), "style" to JsonText(a.kind.name), "amount" to number(a.amount), "size" to number(a.size))
    }

    fun adjustment(o: JsonObject): Adjustment {
        fun part(name: String, low: Float = 0f) = o.float(name, 0f).coerceIn(low, 1f)
        fun rows(name: String, count: Int, each: Int) = (o[name] as? JsonArray)?.items?.map(::floats)?.takeIf { r -> r.size == count && r.all { it.size == each } } ?: throw JsonException(name)
        fun ints(r: List<Float>, low: Int, high: Int) = r.map { it.toInt().coerceIn(low, high) }
        return when (o["kind"].text) {
            "light" -> Light(part("light", -1f), part("contrast", -1f), part("shadows", -1f), part("highlights", -1f), part("saturation", -1f), part("warmth", -1f))
            "levels" -> rows("ranges", 4, 5).map { Range(it[0].toInt().coerceIn(0, 253), it[1].coerceIn(0.1f, 9.99f), it[2].toInt().coerceIn(2, 255), it[3].toInt().coerceIn(0, 255), it[4].toInt().coerceIn(0, 255)) }.let { Levels(it[0], it[1], it[2], it[3]) }
            "curves" -> ((o["curves"] as? JsonArray)?.items?.map { c -> (c as? JsonArray)?.items?.map { ints(floats(it), 0, 255) }?.map { Knot(it.getOrElse(0) { 0 }, it.getOrElse(1) { 0 }) }.orEmpty() }?.takeIf { it.size == 4 && it.all { c -> c.size in 2..64 } }
                ?: throw JsonException("curves")).let { Curves(it[0], it[1], it[2], it[3]) }
            "hue" -> HueSaturation(shift(floats(o["all"])), rows("each", 6, 3).map(::shift), o.flag("colorize"), rows("bands", 6, 4).map { ints(it, 0, 360) })
            "balance" -> rows("tones", 3, 3).map { ints(it, -100, 100) }.let { Balance(it[0], it[1], it[2], o.flag("keepLight")) }
            "gray" -> BlackWhite(ints(floats(o["each"]), -200, 300).also { if (it.size != 6) throw JsonException("each") }, (o["tint"] as? JsonNumber)?.double?.toInt()?.and(0xffffff))
            "exposure" -> Exposure(o.float("exposure", 0f).coerceIn(-20f, 20f), o.float("offset", 0f).coerceIn(-1f, 1f), o.float("gamma", 1f).coerceIn(0.01f, 9.99f))
            "invert" -> Invert
            "mixer" -> Mixer(rows("rows", 3, 4).map { ints(it, -200, 200) })
            "sharpen" -> Sharpen(part("amount"), part("radius"))
            "blur" -> Blur(part("radius"))
            "grain" -> Grain(part("amount"), part("size"))
            "vignette" -> Vignette(part("amount", -1f), part("size"))
            "filter" -> Filter(Mood.entries.find { it.name == o["mood"].text } ?: throw JsonException("filtro"))
            "style" -> Style(Trick.entries.find { it.name == o["style"].text } ?: throw JsonException("effetto"), part("amount"), part("size"))
            else -> throw JsonException("regolazione")
        }
    }

    private fun shift(s: Shift) = numbers(s.hue, s.saturation, s.lightness)
    private fun shift(v: List<Float>) = if (v.size != 3) throw JsonException("tinta") else Shift(v[0].toInt().coerceIn(-360, 360), v[1].toInt().coerceIn(-100, 100), v[2].toInt().coerceIn(-100, 100))

    // ---------------------------------------------------------------- pezzi

    private fun number(v: Int) = JsonNumber(v.toLong())
    private fun number(v: Float) = JsonNumber(v.toString())
    private fun numbers(vararg v: Number) = JsonArray(v.map { JsonNumber(it.toString()) })
    private fun only(on: Boolean) = if (on) JsonBool(true) else null
    private fun floats(v: JsonValue?) = (v as? JsonArray)?.items.orEmpty().map { x -> (x as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: throw JsonException("numero") }
    private fun JsonObject.obj(name: String) = this[name] as? JsonObject
    private fun JsonObject.string(name: String) = this[name].text ?: throw JsonException(name)
    private fun JsonObject.int(name: String) = (this[name] as? JsonNumber)?.raw?.toIntOrNull() ?: throw JsonException(name)
    private fun JsonObject.float(name: String, fallback: Float) = if (this[name] == null) fallback else (this[name] as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: throw JsonException(name)
    private fun JsonObject.flag(name: String) = (this[name] as? JsonBool)?.value ?: false
    private fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()
}
