package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Note

/** Le note a piè di pagina e di chiusura: si numerano e si leggono quando il testo le richiama. */
internal class WordNotes(private val context: WordContext, footnotes: XmlNode?, footnotesPart: String?, endnotes: XmlNode?, endnotesPart: String?) {
    private class Kind(root: XmlNode?, name: String, val part: String?, val format: String) {
        val byId = root?.children(name).orEmpty().associateBy { it["id"] }
        val read = ArrayList<Note>()
        var count = 0
    }

    private val foot = Kind(footnotes, "footnote", footnotesPart, context.settings?.child("footnotePr").value("numFmt") ?: "decimal")
    private val end = Kind(endnotes, "endnote", endnotesPart, context.settings?.child("endnotePr").value("numFmt") ?: "lowerRoman")

    /** Il segno della nota che si sta leggendo. */
    var mark: String? = null
        private set

    val endnotes: List<Note> get() = end.read

    /** Legge la nota richiamata e dà il segno da mettere nel testo (vuoto se lo scrive il documento). */
    fun reference(node: XmlNode): String {
        val kind = if (node.name == "endnoteReference") end else foot
        val sign = if (node.bool("customMarkFollows") == true) "" else Lists.number(++kind.count, kind.format)
        // una nota dentro una nota non si legge: un file rovinato potrebbe farlo all'infinito
        if (mark != null) return sign
        val note = kind.byId[node["id"]] ?: return sign
        mark = sign
        try {
            kind.read += Note(context.inPart(kind.part!!, context.area.inside()) { context.blocks.read(note) })
        } finally {
            mark = null
        }
        return sign
    }

    /** Le note a piè di pagina richiamate finora: vanno alla pagina che si chiude. */
    fun takeFootnotes(): List<Note> = foot.read.toList().also { foot.read.clear() }
}
