package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.chart.ChartColors
import net.maxeo.casadoc.view.powerpoint.model.Link

internal const val EMU = 9525.0

internal fun XmlNode?.px(attribute: String): Double? = this?.long(attribute)?.let { it / EMU }

/** Un attributo in centomillesimi, come frazione. */
internal fun XmlNode?.fraction(attribute: String): Double? = this?.long(attribute)?.let { it / 100_000.0 }

/** Gli elementi di un disegno: dove ci sono alternative si prende quella di riserva, che è fatta delle cose più semplici. */
internal fun XmlNode?.shapes(): List<XmlNode> = this?.children.orEmpty().flatMap { c ->
    if (c.name == "AlternateContent") (c.child("Fallback")?.takeIf { it.children.isNotEmpty() } ?: c.child("Choice"))?.children.orEmpty() else listOf(c)
}

/** Quello che serve mentre si costruisce una slide: colori, caratteri e stili del suo tema, immagini, collegamenti e limiti. */
internal class SlideContext(
    val pack: OfficePackage,
    val images: PackageImages,
    val colors: SlideColors,
    private val majorFont: String?,
    val minorFont: String?,
    /** Gli stili di testo della presentazione (`defaultTextStyle`), del master (`txStyles`) e delle tabelle (`tblStyleLst`). */
    val defaultTextStyle: XmlNode?,
    val masterTextStyles: XmlNode?,
    val tableStyles: XmlNode?,
    /** Le voci delle slide, in ordine, per i collegamenti fra loro. */
    private val slides: List<String>,
    private val index: Int,
) : SlideLimits(), ChartColors {
    /** Una parte che serve solo a questa slide: non si tiene in memoria. */
    fun xml(part: String): XmlNode? = pack.open(part)?.use(Xml::parse)

    /** Il nome di un carattere, risolvendo quelli del tema (`+mj-lt`, `+mn-lt`). */
    fun fontName(typeface: String?): String? = when {
        typeface.isNullOrBlank() -> null
        typeface == "+mj-lt" -> majorFont
        typeface == "+mn-lt" -> minorFont
        typeface.startsWith("+") -> null
        else -> typeface
    }

    /** Dove porta un `hlinkClick` scritto nella parte [owner]. */
    fun link(click: XmlNode?, owner: String): Link? {
        if (click == null) return null
        val action = click["action"].orEmpty()
        val target = if (action.startsWith("ppaction://hlinkshowjump")) when (action.substringAfter("jump=", "")) {
            "firstslide" -> 0
            "lastslide" -> slides.size - 1
            "nextslide" -> index + 1
            "previousslide" -> index - 1
            else -> -1
        } else {
            val r = pack.relationship(owner, click["r:id"]) ?: return null
            if (r.external) return Link.Web(r.target)
            slides.indexOf(r.target)
        }
        return if (target in slides.indices) Link.ToSlide(target) else null
    }

    // ---------------------------------------------------------------- colori per i grafici

    override fun resolve(fill: XmlNode?): String? = when (fill?.name) {
        null -> null
        "noFill" -> "none"
        "gradFill" -> colors.first(fill.path("gsLst", "gs"))
        "pattFill" -> colors.first(fill.child("fgClr"))
        else -> colors.resolve(fill) ?: colors.first(fill)
    }

    override fun series(index: Int): String = colors.scheme("accent${index.mod(6) + 1}") ?: DEFAULT_ACCENT

    override val text get() = colors.scheme("tx1") ?: "#000000"

    override val font get() = minorFont?.let(FontFaces::names)

    companion object {
        const val DEFAULT_ACCENT = "#4472c4"
    }
}
