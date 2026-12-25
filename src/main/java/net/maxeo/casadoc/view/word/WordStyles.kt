package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css

/** Uno stile, ancora da sovrapporre a quelli da cui deriva. */
internal class WordStyle(val id: String, node: XmlNode) {
    val name = node.value("name") ?: id
    val basedOn = node.value("basedOn")
    val paragraph = node.child("pPr")
    val run = node.child("rPr")
    val table = node.child("tblPr")

    /** I formati di intestazione, righe alterne e simili di uno stile di tabella. */
    val conditionals = node.children("tblStylePr")
}

internal class WordStyles(root: XmlNode?) {
    private val byId = HashMap<String, WordStyle>()
    private val chains = HashMap<String, List<WordStyle>>()

    val defaultRun = root?.path("docDefaults", "rPrDefault", "rPr")
    val defaultParagraph = root?.path("docDefaults", "pPrDefault", "pPr")
    var defaultParagraphStyle: String? = null
        private set
    var defaultTableStyle: String? = null
        private set

    init {
        for (node in root?.children("style").orEmpty()) {
            val id = node["styleId"] ?: continue
            byId[id] = WordStyle(id, node)
            if (node.bool("default") == true) when (node["type"] ?: "paragraph") {
                "paragraph" -> defaultParagraphStyle = id
                "table" -> defaultTableStyle = id
            }
        }
    }

    /** Lo stile con quelli da cui deriva, dal più generale; un giro chiuso si ferma. */
    fun chain(id: String?): List<WordStyle> = if (id == null) emptyList() else chains.getOrPut(id) {
        val chain = LinkedHashSet<WordStyle>()
        var at = byId[id]
        while (at != null && chain.size < MAX_CHAIN && chain.add(at)) at = byId[at.basedOn]
        chain.toList().asReversed()
    }

    /** Il livello di titolo, dal nome dello stile o dalla struttura; 0 se non è un titolo. */
    fun headingLevel(id: String?, outline: Int?): Int {
        for (style in chain(id).asReversed()) {
            val name = style.name.lowercase()
            if (name == "title") return 1
            if (name.startsWith("heading ")) name.drop(8).toIntOrNull()?.let { return it.coerceIn(1, 9) }
        }
        return if (outline != null && outline in 0..8) outline + 1 else 0
    }

    private companion object {
        const val MAX_CHAIN = 24
    }
}

/** I colori e i caratteri del tema. */
internal class WordTheme(root: XmlNode?) {
    private val colors = HashMap<String, String>()
    private val major: String
    private val minor: String

    init {
        val elements = root?.child("themeElements")
        for (c in elements?.child("clrScheme")?.children.orEmpty()) (c.value("srgbClr") ?: c.child("sysClr")?.get("lastClr"))?.let { colors[c.name.lowercase()] = it }
        val fonts = elements?.child("fontScheme")
        major = fonts?.path("majorFont", "latin")?.get("typeface")?.ifBlank { null } ?: "Calibri Light"
        minor = fonts?.path("minorFont", "latin")?.get("typeface")?.ifBlank { null } ?: "Calibri"
    }

    /** Un colore del tema, col nome che ha nel testo o in un disegno. */
    fun color(name: String?): String? = Css.hex(colors[when (name) {
        null -> ""
        "dark1", "text1", "tx1" -> "dk1"
        "light1", "background1", "bg1" -> "lt1"
        "dark2", "text2", "tx2" -> "dk2"
        "light2", "background2", "bg2" -> "lt2"
        "hyperlink" -> "hlink"
        "followedHyperlink" -> "folhlink"
        else -> name.lowercase()
    }])

    fun font(name: String): String = if (name.startsWith("major", true)) major else minor
}
