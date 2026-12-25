package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.powerpoint.model.ChartElement
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import net.maxeo.casadoc.view.powerpoint.model.TextBody

/**
 * I caratteri di una slide, sotto nomi propri (`sky-pptx-Calibri`) che puntano a quelli installati: così il grassetto e il corsivo si
 * trovano anche dove hanno un nome a parte.
 */
internal object FontFaces {
    /** Quello di quando la presentazione non ne dice uno: lo usa anche powerpoint.css. */
    private const val DEFAULT = "Calibri"
    private const val PREFIX = "sky-pptx-"
    private val IN_SVG = Regex("['\";]$PREFIX([^'\"&;]+)")

    /** Le famiglie CSS per [font]: il nome proprio e poi quello vero. */
    fun family(font: String): String = clean(font).let { "'$PREFIX$it','$it'" }

    /** Le stesse famiglie senza virgolette, come le vuole chi disegna i grafici. */
    fun names(font: String): String = clean(font).let { "$PREFIX$it,$it" }

    fun css(elements: List<SlideElement>): String {
        val fonts = linkedSetOf(DEFAULT)
        elements.forEach { collect(it, fonts) }
        return fonts.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.joinToString("") { f ->
            face(f, 400, "normal", f, "$f Regular", "$f-Regular") +
                face(f, 700, "normal", "$f Bold", "$f-Bold") +
                face(f, 400, "italic", "$f Italic", "$f-Italic") +
                face(f, 700, "italic", "$f Bold Italic", "$f-BoldItalic")
        }
    }

    private fun face(font: String, weight: Int, style: String, vararg names: String) =
        "@font-face{font-family:'$PREFIX$font';font-weight:$weight;font-style:$style;src:${names.joinToString(",") { "local('$it')" }};}"

    private fun collect(e: SlideElement, fonts: MutableSet<String>) {
        fun add(text: TextBody) = text.paragraphs.forEach { p -> p.runs.forEach { r -> r.font?.let { fonts += clean(it) } } }
        when (e) {
            is GroupElement -> e.children.forEach { collect(it, fonts) }
            is ShapeElement -> e.text?.let(::add)
            is TableElement -> e.rows.forEach { row -> row.cells.forEach { add(it.text) } }
            is ChartElement -> IN_SVG.findAll(e.svg).forEach { fonts += clean(it.groupValues[1]) }
            else -> {}
        }
    }

    private fun clean(font: String) = font.filter { it.isLetterOrDigit() || it in " -_." }.trim()
}
