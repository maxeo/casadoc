package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.odf.OdfStyles.Companion.pixels
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.NumberLevel
import net.maxeo.casadoc.view.word.model.Numbering
import net.maxeo.casadoc.view.word.model.ParagraphFormat

/** Un livello di uno stile di elenco: il numero e dove sta il testo. */
internal class OdtLevel(node: XmlNode, styles: OdfStyles) {
    private val position = node.child("list-level-properties")
    private val alignment = position?.child("list-level-label-alignment")?.takeIf { position["list-level-position-and-space-mode"] == "label-alignment" }

    val styleName = node["style-name"]
    val text = node.child("text-properties")
    val number: NumberLevel

    /** Se fra il numero e il testo c'è una tabulazione; altrimenti stanno vicini. */
    val tabbed = alignment == null || alignment["label-followed-by"] != "space" && alignment["label-followed-by"] != "nothing"
    val spaced = alignment?.get("label-followed-by") == "space"

    init {
        val font = (text?.get("font-name") ?: styles.property(styles.chain("text", styleName), "text-properties", "font-name"))?.let(styles::font)
        val level = (node["level"]?.toIntOrNull() ?: 1).coerceIn(1, Numbering.LEVELS)
        number = when {
            node.name == "list-level-style-bullet" -> NumberLevel(1, "bullet", node["num-prefix"].orEmpty() + node["bullet-char"].orEmpty() + node["num-suffix"].orEmpty(), font)
            node.name == "list-level-style-image" -> NumberLevel(1, "bullet", "•")
            node["num-format"].isNullOrEmpty() -> NumberLevel(1, "none", "")
            else -> {
                val shown = (node["display-levels"]?.toIntOrNull() ?: 1).coerceIn(1, level)
                // un «%» scritto da chi ha fatto il documento non deve sembrare un numero
                fun plain(s: String?) = s.orEmpty().replace("%", "％")
                NumberLevel(node["start-value"]?.toIntOrNull() ?: 1, format(node["num-format"]!!), plain(node["num-prefix"]) + (level - shown + 1..level).joinToString(".") { "%$it" } + plain(node["num-suffix"]))
            }
        }
    }

    /** Sposta il paragrafo dove lo vuole l'elenco; [own] dice se un rientro del paragrafo (`margin-left`, `text-indent`) conta più di quello dell'elenco. */
    fun place(format: ParagraphFormat, own: (String) -> Boolean) {
        if (alignment != null) {
            if (!own("margin-left")) format.left = pixels(alignment["margin-left"]) ?: 0.0
            if (!own("text-indent")) format.first = pixels(alignment["text-indent"]) ?: 0.0
        } else {
            // nei documenti vecchi il rientro dell'elenco si aggiunge a quello del paragrafo
            val label = pixels(position?.get("min-label-width")) ?: 0.0
            format.left = (format.left ?: 0.0) + (pixels(position?.get("space-before")) ?: 0.0) + label
            format.first = -label
        }
    }

    companion object {
        /** I livelli di uno stile di elenco o della numerazione dei titoli. */
        fun of(style: XmlNode?, styles: OdfStyles): List<OdtLevel?> {
            val levels = arrayOfNulls<OdtLevel>(Numbering.LEVELS)
            for (l in style?.children.orEmpty()) l["level"]?.toIntOrNull()?.takeIf { it in 1..levels.size }?.let { levels[it - 1] = OdtLevel(l, styles) }
            return levels.toList()
        }

        /** Come si scrivono i numeri, col nome che dà loro [net.maxeo.casadoc.view.word.model.Lists]. */
        fun format(odf: String): String = when (odf) {
            "a" -> "lowerLetter"
            "A" -> "upperLetter"
            "i" -> "lowerRoman"
            "I" -> "upperRoman"
            "" -> "none"
            else -> "decimal"
        }
    }
}

/** Gli elenchi del documento: quelli aperti, uno dentro l'altro, e i contatori di quelli già finiti, che si possono continuare. */
internal class OdtLists(private val styles: OdfStyles) {
    private val levels = HashMap<String, List<OdtLevel?>>()
    private val byStyle = HashMap<String, Numbering>()
    private val byId = HashMap<String, Numbering>()
    private val headings = OdtLevel.of(styles.outline, styles)
    private val headingCount = Numbering(headings.map { it?.number })

    /** Il punto dell'elenco che si sta leggendo: il numero va solo al suo primo paragrafo. */
    class Item(val style: String?, val depth: Int, val numbering: Numbering?, var start: Int?, var numbered: Boolean)

    var item: Item? = null

    fun level(style: String?, depth: Int): OdtLevel? = style?.let { name -> levels.getOrPut(name) { OdtLevel.of(styles.lists[name], styles) } }?.getOrNull(depth)

    /** I contatori per un elenco che comincia: nuovi, o quelli dell'elenco che continua. */
    fun numbering(node: XmlNode, style: String?): Numbering {
        fun new() = Numbering(List(Numbering.LEVELS) { level(style, it)?.number })
        val old = node["continue-list"]?.let(byId::get) ?: if (node["continue-numbering"] == "true") byStyle[style.orEmpty()] else null
        return (old ?: new()).also {
            byStyle[style.orEmpty()] = it
            node["id"]?.let { id -> byId[id] = it }
        }
    }

    /** Il livello con cui si numera un titolo; null se i titoli così non hanno numero. */
    fun heading(level: Int): OdtLevel? = headings.getOrNull(level - 1)?.takeIf { it.number.format != "none" }

    fun nextHeading(level: Int, start: Int?): String = headingCount.next(level - 1, start, start != null)
}
