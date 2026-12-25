package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.word.WordReader
import java.io.File

/** La correzione di un docx: i paragrafi del corpo, che si chiamano col numero del loro elemento nel file (`data-p` nella pagina). */
class WordWork(base: File) : OfficeWork(base) {
    private val main = entry(pack.related("", "officeDocument")!!)
    private var parsed: XmlTree? = null
    private val tree: XmlTree get() = part(main).let { bytes -> parsed?.takeIf { it.bytes === bytes } ?: XmlTree(bytes).also { parsed = it } }
    private val w = tree.all[0].name.removeSuffix("document")
    private val settings = pack.related(main, "settings")?.let(pack::xml)

    init {
        val protection = settings?.child("documentProtection")
        if (protection != null && (protection.bool("enforcement") == true)) throw NotEditable(UiText(R.string.officeedit_protected))
        if (settings?.child("writeProtection")?.let { it["hash"] ?: it["hashValue"] } != null) throw NotEditable(UiText(R.string.officeedit_protected))
    }

    override val note get() = settings?.child("trackRevisions")?.takeIf { it.bool("val") != false }?.let { UiText(R.string.officeedit_tracking) }

    override fun page(file: File): PageSource = WordReader.open(file, file.name, marked = true)

    private fun paragraph(id: String): XmlSpan? = id.toIntOrNull()?.let(tree.all::getOrNull)?.takeIf { it.name == "${w}p" }

    override fun choose(id: String): Choice {
        val p = paragraph(id) ?: return Choice(id, "", UiText(R.string.officeedit_elsewhere))
        val around = place(p)
        if (around != null) return Choice(id, "", around)
        val problem = try {
            val text = text(p)
            return Choice(id, text.text, hasFixed = text.hasFixed, canAdd = true, canDelete = canDelete(p, text))
        } catch (e: NotEditable) {
            e.text
        }
        // sotto un paragrafo che non si tocca se ne può aggiungere uno, ma non in mezzo a un campo che continua
        return Choice(id, "", problem, canAdd = fields(p.end) == 0)
    }

    // perché dove sta questo paragrafo non si scrive
    private fun place(p: XmlSpan): UiText? {
        for (a in p.ancestors) when (a.name.removePrefix(w)) {
            "txbxContent" -> return UiText(R.string.officeedit_elsewhere)
            "sdt" -> return UiText(R.string.officeedit_control)
            in REVISIONS -> return UiText(R.string.officeedit_revisions)
        }
        return if (fields(p.start) != 0) UiText(R.string.officeedit_field) else null
    }

    // quanti campi sono aperti in quel punto: un indice è un campo lungo molti paragrafi
    private fun fields(at: Int): Int {
        var open = 0
        for (e in tree.all) {
            if (e.start >= at) break
            if (e.name == "${w}fldChar") when (tree.attribute(e, "${w}fldCharType")) {
                "begin" -> open++
                "end" -> open--
            }
        }
        return open
    }

    private fun text(p: XmlSpan): RunText {
        if (p.descendants().any { it.name.removePrefix(w) in REVISIONS }) throw NotEditable(UiText(R.string.officeedit_revisions))
        return RunText(tree, p, w, word = true)
    }

    override fun splices(id: String, text: String): List<Splice> = text(paragraph(id)!!).rewrite(main, text)

    // un paragrafo che chiude una sezione, una cella o separa due tabelle serve al documento
    private fun canDelete(p: XmlSpan, text: RunText): Boolean {
        val parent = p.parent ?: return false
        val blocks = parent.children.filter { it.name == "${w}p" || it.name == "${w}tbl" || it.name == "${w}sdt" }
        val at = blocks.indexOf(p)
        val (before, after) = blocks.getOrNull(at - 1) to blocks.getOrNull(at + 1)
        return !text.hasFixed && p.child("${w}pPr")?.child("${w}sectPr") == null && p.descendants().none { it.name == "${w}commentReference" } &&
            blocks.count { it.name == "${w}p" } > 1 && !(after == null && before?.name != "${w}p") && !(before?.name == "${w}tbl" && after?.name == "${w}tbl")
    }

    /** Elimina il paragrafo; i segnalibri e i commenti che cominciano o finiscono lì restano. */
    fun delete(id: String) {
        val p = paragraph(id)!!
        val marks = p.descendants().filter { it.name.removePrefix(w) in RunText.MARKS }.joinToString("") { tree.raw(it) }
        push(Step(id, true, listOf(Splice(main, p.start, tree.raw(p), marks))))
    }

    /** Aggiunge un paragrafo vuoto dopo questo, fatto come lui, e ne dà il nome. */
    fun addAfter(id: String): String {
        val p = paragraph(id)!!
        val own = p.child("${w}pPr")
        val section = own?.child("${w}sectPr")
        val splices = ArrayList<Splice>()
        // la fine della sezione passa a quello nuovo, che così resta nella stessa
        if (section != null) splices += Splice(main, section.start, tree.raw(section), "")
        splices += Splice(main, p.end, "", "<${w}p>${properties(own)}</${w}p>")
        push(Step(id, true, splices))
        val start = p.end - (section?.let { it.end - it.start } ?: 0)
        return tree.all.first { it.start == start }.order.toString()
    }

    private fun properties(own: XmlSpan?): String {
        if (own == null) return ""
        val section = own.child("${w}sectPr")?.let(tree::raw).orEmpty()
        // dopo un titolo si torna al testo, come in Word
        val style = own.child("${w}pStyle")?.let { tree.attribute(it, "${w}val") }
        val next = style?.let { s -> pack.related(main, "styles")?.let(pack::xml)?.children("style")?.firstOrNull { it["type"] == "paragraph" && it["styleId"] == s }?.child("next")?.get("val") }
        if (next != null && next != style) return "<${w}pPr><${w}pStyle ${w}val=\"${XmlText.encode(next).replace("\"", "&quot;")}\"/>$section</${w}pPr>"
        val kept = own.children.filter { it.name.removePrefix(w) !in ONCE }.joinToString("") { tree.raw(it) }
        return "<${w}pPr>$kept</${w}pPr>"
    }

    private companion object {
        val REVISIONS = setOf("ins", "del", "moveFrom", "moveTo", "rPrChange", "pPrChange", "sectPrChange", "numberingChange", "tblPrChange", "trPrChange", "tcPrChange", "cellIns", "cellDel")

        // valgono per quel paragrafo solo
        val ONCE = setOf("pageBreakBefore", "pPrChange")
    }
}
