package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css

/**
 * Gli stili di un documento OpenDocument. I nomi degli stili automatici valgono solo nel file in cui stanno: per il contenuto si dà
 * [own] di `content.xml`, per intestazioni e piè di pagina quello di `styles.xml`. [common] è la radice di `styles.xml`.
 */
internal class OdfStyles(common: XmlNode?, own: XmlNode?) {
    private val styles = HashMap<Pair<String, String>, XmlNode>()
    private val defaults = HashMap<String, XmlNode>()
    private val chains = HashMap<Pair<String, String?>, List<XmlNode>>()
    private val families = HashMap<String, String>()

    val lists = HashMap<String, XmlNode>()
    val layouts = HashMap<String, XmlNode>()
    val masters = LinkedHashMap<String, XmlNode>()

    /** La numerazione dei titoli. */
    var outline: XmlNode? = null
        private set

    /** Come si scrivono le note: una voce per le note a piè di pagina (`footnote`) e una per quelle di chiusura (`endnote`). */
    val notes = HashMap<String, XmlNode>()

    init {
        for (root in listOfNotNull(common, own).distinct()) root.child("font-face-decls")?.children("font-face")?.forEach { f -> f["name"]?.let { families[it] = plain(f["font-family"] ?: it) } }
        common?.child("styles")?.children?.forEach(::add)
        own?.child("automatic-styles")?.children?.forEach(::add)
        // le pagine e i loro margini sono sempre in styles.xml
        common?.child("automatic-styles")?.children("page-layout")?.forEach(::add)
        common?.child("master-styles")?.children("master-page")?.forEach { masters[it["name"].orEmpty()] = it }
    }

    private fun add(node: XmlNode) {
        val name = node["name"].orEmpty()
        when (node.name) {
            "style" -> styles[node["family"].orEmpty() to name] = node
            "default-style" -> defaults[node["family"].orEmpty()] = node
            "list-style" -> lists[name] = node
            "page-layout" -> layouts[name] = node
            "outline-style" -> outline = node
            "notes-configuration" -> node["note-class"]?.let { notes[it] = node }
        }
    }

    /** Lo stile [name] con quelli da cui deriva, dal più generale (quello predefinito della famiglia); un giro chiuso si ferma. */
    fun chain(family: String, name: String?): List<XmlNode> = chains.getOrPut(family to name) {
        val chain = LinkedHashSet<XmlNode>()
        var at = name?.let { styles[family to it] }
        while (at != null && chain.size < MAX_CHAIN && chain.add(at)) at = at["parent-style-name"]?.let { styles[family to it] }
        listOfNotNull(defaults[family]) + chain.toList().asReversed()
    }

    /** Il valore più preciso di una proprietà: [group] è, per esempio, `graphic-properties`. */
    fun property(chain: List<XmlNode>, group: String, attribute: String): String? = chain.asReversed().firstNotNullOfOrNull { it.child(group)?.get(attribute) }

    /** La famiglia di un carattere dichiarato nel documento. */
    fun font(name: String): String = families[name] ?: name

    companion object {
        private const val MAX_CHAIN = 24

        /** Una lunghezza con la sua unità, in pixel. */
        fun pixels(s: String?): Double? {
            val t = s?.trim() ?: return null
            val scale = when (t.takeLast(2).lowercase()) {
                "cm" -> 96 / 2.54
                "mm" -> 96 / 25.4
                "in" -> 96.0
                "pt" -> 4 / 3.0
                "pc" -> 16.0
                "px" -> 1.0
                else -> return null
            }
            return t.dropLast(2).trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.times(scale)
        }

        /** Una percentuale come frazione: «150%» è 1.5. */
        fun percent(s: String?): Double? = s?.trim()?.takeIf { it.endsWith("%") }?.dropLast(1)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }?.div(100)

        /** Un colore `#rrggbb` come CSS; null se manca o è trasparente. */
        fun color(s: String?): String? = Css.hex(s?.trim()?.removePrefix("#"))

        /** Un bordo, «0.5pt solid #000000», come CSS: `none` se è tolto, null se non è scritto. */
        fun border(s: String?): String? {
            val words = s?.trim()?.split(' ')?.filter { it.isNotEmpty() } ?: return null
            if (words.isEmpty() || "none" in words || "hidden" in words) return "none"
            val style = words.firstOrNull { it in BORDERS } ?: "solid"
            return Css.border(words.firstNotNullOfOrNull(::pixels) ?: 1.0, if (style in CSS_BORDERS) style else "solid", words.firstNotNullOfOrNull(::color) ?: "#000000")
        }

        // il nome può essere fra apici, e avere dopo i caratteri di ripiego
        private fun plain(family: String) = family.trim().let { if (it.startsWith("'")) it.drop(1).substringBefore('\'') else it.substringBefore(',') }.trim(' ', '"')

        private val CSS_BORDERS = setOf("solid", "double", "dotted", "dashed")
        private val BORDERS = CSS_BORDERS + setOf("groove", "ridge", "inset", "outset", "double-thin", "fine-dashed", "dash-dot", "dash-dot-dot")
    }
}
