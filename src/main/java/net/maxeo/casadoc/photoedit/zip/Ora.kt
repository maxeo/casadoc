package net.maxeo.casadoc.photoedit.zip

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Lost
import net.maxeo.casadoc.photoedit.Opened
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** OpenRaster: uno ZIP con un PNG per livello e `stack.xml` che dice come stanno insieme. */
internal object Ora {
    const val MIME = "image/openraster"
    const val WHOLE = "mergedimage.png"
    const val SMALL = "Thumbnails/thumbnail.png"

    private val OPS = mapOf(
        Blend.NORMAL to "svg:src-over", Blend.MULTIPLY to "svg:multiply", Blend.SCREEN to "svg:screen", Blend.OVERLAY to "svg:overlay", Blend.DARKEN to "svg:darken", Blend.LIGHTEN to "svg:lighten", Blend.DODGE to "svg:color-dodge",
        Blend.BURN to "svg:color-burn", Blend.HARD_LIGHT to "svg:hard-light", Blend.SOFT_LIGHT to "svg:soft-light", Blend.DIFFERENCE to "svg:difference", Blend.COLOR to "svg:color", Blend.LUMINOSITY to "svg:luminosity", Blend.HUE to "svg:hue",
        Blend.SATURATION to "svg:saturation", Blend.ADD to "svg:plus",
    )

    fun op(b: Blend) = OPS[b]
    fun blend(op: String?) = if (op == null) Blend.NORMAL else OPS.entries.find { it.value == op }?.key
}

/**
 * Scrive in OpenRaster. Questo formato non ha regolazioni, maschere né livelli agganciati: negli altri programmi si vedono già applicati, e qui si
 * ritrovano com'erano (vedi [OwnData]).
 */
internal class OraWriter(store: PixelStore, drawing: Drawing, folder: File, private val profile: ByteArray?) : ZipFormat(store, drawing, folder) {
    private var count = 0
    private val total by lazy { p.all.size.coerceAtLeast(1) }

    override fun native(a: Adjustment): List<Adjustment>? = null
    override val adds get() = false

    override fun file(out: PackWriter, layers: List<Layer>, progress: (Float) -> Unit) {
        // deve essere la prima, e non compressa: così si riconosce il file dai primi byte
        out.stored("mimetype", Ora.MIME.toByteArray())
        val xml = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<image version=\"0.0.6\" w=\"${p.width}\" h=\"${p.height}\" xres=\"${p.density.roundToInt()}\" yres=\"${p.density.roundToInt()}\">\n<stack>\n")
        stack(out, layers, xml, progress)
        xml.append("</stack>\n</image>\n")
        out.entry("stack.xml") { it.write(xml.toString().toByteArray()) }
        out.entry(Ora.WHOLE, 0) { o -> png(o, p.width, p.height, profile) { rows -> drawing.strips(p) { pixels, n, _ -> rows(pixels, n) } } }
        out.stored(Ora.SMALL, small(256, profile))
    }

    private fun attributes(l: Layer) = "name=\"${escaped(l.name)}\" opacity=\"${l.cover}\" visibility=\"${if (l.visible) "visible" else "hidden"}\" composite-op=\"${Ora.op(l.blend)}\"" + if (l.locked) " edit-locked=\"true\"" else ""

    private fun escaped(s: String) = s.filter { it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")

    /** Dal livello più alto, come vuole il formato. */
    private fun stack(out: PackWriter, layers: List<Layer>, xml: StringBuilder, progress: (Float) -> Unit) {
        for (g in layers.clippings().reversed()) {
            var base = g[0]
            val c = base.content
            val known = Ora.op(base.blend) != null
            if (c is Group && g.size == 1 && base.mask == null && known) {
                xml.append("<stack ${attributes(base)} isolation=\"${if (c.through) "auto" else "isolate"}\">\n")
                stack(out, c.layers, xml, progress)
                xml.append("</stack>\n")
                continue
            }
            if (c !is Picture || g.size > 1 || base.mask != null) base = base.copy(content = Picture(baked(listOf(base.copy(opacity = 1f, fill = 1f, blend = Blend.NORMAL, visible = true)) + g.drop(1))), mask = null)
            if (!known) base = base.copy(blend = Blend.NORMAL)
            val picture = base.content as Picture
            val whole = area(picture)
            val a = trimmed(picture, whole)
            if (a.empty) continue
            val name = "data/layer${count++}.png"
            out.entry(name, 0) { o -> png(o, a.width, a.height, profile) { rows -> strips(picture, a, 256, rows) } }
            // questi punti nel file ci sono già: non si scrivono una seconda volta
            if (a.width == whole.width && a.height == whole.height && direct(picture) && from(picture.pixels) === store) places.putIfAbsent(picture.pixels.name, JsonObject("image" to JsonText(name)))
            xml.append("<layer ${attributes(base)} src=\"$name\" x=\"${a.left}\" y=\"${a.top}\"/>\n")
            progress((count.toFloat() / total).coerceAtMost(1f))
        }
    }
}

/** Apre un OpenRaster, di chiunque sia. */
internal class OraOpener(private val file: File, private val store: PixelStore, private val progress: (Float) -> Unit = {}) {
    private val lost = LinkedHashSet<Lost>()
    private var points = 0L
    private var wide = false

    fun open(): Opened = Pack(file).use { pack ->
        val image = pack.xml("stack.xml", 8 shl 20)
        val (w, h) = (image["w"]?.toIntOrNull() ?: 0) to (image["h"]?.toIntOrNull() ?: 0)
        if (w !in 1..300_000 || h !in 1..300_000 || w.toLong() * h > 600_000_000) throw IOException("misure")
        OwnData.read(pack, store, w, h) { place, _ -> picture(pack, place["image"].text ?: throw IOException("punti")) }?.let { return Opened(it, emptySet(), null) }
        points = 0
        lost.clear()
        progress(0.1f)
        val layers = image.child("stack")?.let { stack(pack, it, 0) }.orEmpty()
        progress(0.8f)
        val whole = if (pack.has(Ora.WHOLE)) runCatching { picture(pack, Ora.WHOLE) }.getOrNull()?.takeIf { it.width == w && it.height == h } else null
        progress(1f)
        Opened(PhotoProject(w, h, layers.ifEmpty { listOf(Layer(Edits.newId(), "", Picture(whole ?: throw IOException("nessuna immagine")))) }, wide, image["xres"]?.toFloatOrNull()?.takeIf { it in 1f..30_000f } ?: 72f), lost, whole.takeIf { layers.isNotEmpty() })
    }

    private fun stack(pack: Pack, s: XmlNode, deep: Int): List<Layer> {
        if (deep > 50) throw IOException("troppi gruppi")
        return s.children.reversed().mapNotNull { n ->
            // un gruppo può essere spostato anche lui: vale per tutto quello che contiene
            val by = Affine.move(place(n["x"]), place(n["y"]))
            val content = when (n.name) {
                "stack" -> stack(pack, n, deep + 1).ifEmpty { null }?.let { inside ->
                    Group(inside, n["isolation"] == "auto" && (n["opacity"]?.toFloatOrNull() ?: 1f) == 1f && (n["composite-op"] ?: "svg:src-over") == "svg:src-over")
                }
                "layer" -> try {
                    Picture(picture(pack, n["src"] ?: throw IOException("livello")))
                } catch (e: IOException) {
                    lost += Lost.DAMAGED
                    null
                }
                "text" -> null.also { lost += Lost.TEXT }
                else -> null
            } ?: return@mapNotNull null
            Layer(Edits.newId(), n["name"].orEmpty().take(200), content, (n["opacity"]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 1f).coerceIn(0f, 1f), Ora.blend(n["composite-op"]) ?: Blend.NORMAL.also { lost += Lost.BLENDING }, n["visibility"] != "hidden", n["edit-locked"] == "true").moved(by)
        }
    }

    private fun place(v: String?) = (v?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0).coerceIn(-1e6, 1e6)

    private fun picture(pack: Pack, name: String): PixelRef = PngReader(pack.stream(name)).use { png ->
        points += png.width.toLong() * png.height
        if (points > 1_500_000_000L) throw IOException("troppi punti")
        // un PNG finto promette miliardi di punti in pochi byte
        if (png.width.toLong() * png.height > (pack.zip.getEntry(name).size.coerceAtLeast(1)) * 9000 + 1_000_000) throw IOException("troppi punti")
        wide = wide || png.wide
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
