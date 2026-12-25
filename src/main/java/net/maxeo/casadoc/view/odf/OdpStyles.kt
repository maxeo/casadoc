package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode

/** Gli stili di una parte del file: quelli con un nome, comuni a tutti, e quelli automatici, che valgono solo dove sono scritti. */
internal class OdpStyles(private val common: OdpNames, private val automatic: OdpNames = common) {
    fun find(family: String, name: String?): XmlNode? = name?.let { automatic.styles[family to it] ?: common.styles[family to it] }

    /** Uno stile e quelli da cui eredita, dal più specifico al più generale, senza quello predefinito della famiglia. */
    fun chain(family: String, name: String?): List<XmlNode> {
        val out = ArrayList<XmlNode>(4)
        var at = find(family, name)
        while (at != null && out.size < MAX_PARENTS && at !in out) {
            out += at
            at = at["parent-style-name"]?.let { find(family, it) }
        }
        return out
    }

    fun default(family: String): List<XmlNode> = listOfNotNull(common.defaults[family] ?: automatic.defaults[family])

    /** Il carattere vero dietro un nome dichiarato nel documento. */
    fun font(name: String): String = automatic.fonts[name] ?: common.fonts[name] ?: name

    companion object {
        private const val MAX_PARENTS = 20

        /** Il primo valore di [attribute] nel gruppo [group] (`text-properties`…), risalendo gli stili. */
        fun List<XmlNode>.property(group: String, attribute: String): String? {
            for (s in this) for (c in s.children) if (c.name == group) c[attribute]?.let { return it }
            return null
        }

        /** Come [property], in qualunque gruppo: per le celle i programmi non sono d'accordo su dove si scrivono sfondo e margini. */
        fun List<XmlNode>.anyProperty(attribute: String): String? {
            for (s in this) for (c in s.children) c[attribute]?.let { return it }
            return null
        }
    }
}

/** Quello che un file dichiara per nome: stili per famiglia, sfumature, immagini di sfondo, elenchi, pagine mastro… */
internal class OdpNames {
    val styles = HashMap<Pair<String, String>, XmlNode>()
    val defaults = HashMap<String, XmlNode>()
    val fonts = HashMap<String, String>()

    fun add(n: XmlNode) {
        when (n.name) {
            "default-style" -> n["family"]?.let { defaults.putIfAbsent(it, n) }
            "font-face" -> n["name"]?.let { fonts[it] = clean(n["font-family"] ?: it) }
            // sfumature, elenchi, tabelle… hanno il nome dell'elemento al posto della famiglia
            else -> n["name"]?.let { styles[(if (n.name == "style") n["family"].orEmpty() else n.name) to it] = n }
        }
    }

    companion object {
        /** Il primo carattere di un elenco CSS, senza virgolette. */
        fun clean(font: String) = font.split(',').first().trim().trim('\'', '"')
    }
}
