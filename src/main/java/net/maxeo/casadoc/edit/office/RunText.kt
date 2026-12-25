package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/**
 * Il testo di un paragrafo di Word, o di una cella con più stili, così come si corregge: tabulazioni e a capo sono caratteri, e quello che non
 * è testo (un'immagine, una nota, un campo) è un [FIXED] che non si tocca. [rewrite] cambia solo i pezzi in cui il testo è diverso, e chi
 * si aggiunge prende la formattazione del punto in cui sta.
 */
class RunText(private val tree: XmlTree, private val block: XmlSpan, private val prefix: String, private val word: Boolean) {
    /** [top] è il figlio del paragrafo in cui sta [run]: il pezzo stesso, o un collegamento. */
    private class Slot(val text: String, val element: XmlSpan, val run: XmlSpan?, val top: XmlSpan) {
        val fixed get() = text == FIXED.toString()
        var at = 0
    }

    private val slots = ArrayList<Slot>()
    private var fields = 0
    val text: String

    init {
        read(block, null)
        if (fields != 0) throw NotEditable(UiText(R.string.officeedit_field))
        text = buildString {
            for (s in slots) {
                s.at = length
                append(s.text)
            }
        }
    }

    val hasFixed get() = slots.any { it.fixed }

    private fun local(e: XmlSpan) = if (prefix.isEmpty() || e.name.startsWith(prefix)) e.name.removePrefix(prefix) else e.name

    private fun read(parent: XmlSpan, top: XmlSpan?) {
        for (e in parent.children) when (local(e)) {
            "r" -> run(e, top ?: e)
            "hyperlink", "smartTag", "dir", "bdo" -> read(e, top ?: e)
            in SILENT -> Unit
            else -> if (fields == 0) slots += Slot(FIXED.toString(), e, null, top ?: e)
        }
    }

    private fun run(r: XmlSpan, top: XmlSpan) {
        val hidden = r.child("${prefix}rPr")?.child("${prefix}vanish")?.let { tree.attribute(it, "${prefix}val") !in OFF } == true
        for (e in r.children) {
            val kind = local(e)
            if (kind == "fldChar") when (tree.attribute(e, "${prefix}fldCharType")) {
                // un campo intero, dal codice al risultato, è un pezzo solo
                "begin" -> if (fields++ == 0) slots += Slot(FIXED.toString(), e, r, top)
                "end" -> if (--fields < 0) throw NotEditable(UiText(R.string.officeedit_field))
            }
            if (fields > 0 || hidden || kind == "fldChar" || kind in RUN_SILENT) continue
            slots += Slot(when (kind) {
                "t" -> written(e)
                "tab" -> "\t"
                "cr" -> "\n"
                "br" -> if (tree.attribute(e, "${prefix}type").let { it == null || it == "textWrapping" }) "\n" else FIXED.toString()
                "noBreakHyphen" -> "\u2011"
                "softHyphen" -> "\u00AD"
                else -> FIXED.toString()
            }, e, r, top)
        }
    }

    private fun written(e: XmlSpan): String {
        val text = tree.text(e)
        // verrebbe scambiato per uno dei pezzi che non si toccano
        if (FIXED in text) throw NotEditable(UiText(R.string.officeedit_unusual))
        val kept = if (tree.attribute(e, "xml:space") == "preserve") text else text.trim { it in " \t\r\n" }
        return if (word) kept.replace(SPACES, " ") else kept
    }

    /** I cambi, nei byte dell'albero, perché il testo diventi [new], che ha gli stessi [FIXED] nello stesso ordine. */
    fun rewrite(part: String, new: String): List<Splice> {
        val old = text.split(FIXED)
        val next = new.replace("\r\n", "\n").replace('\r', '\n').split(FIXED)
        require(old.size == next.size)
        val out = slots.map { StringBuilder() }
        val added = ArrayList<Splice>()
        var copied = 0
        fun copy(to: Int) {
            for ((i, s) in slots.withIndex()) {
                val from = maxOf(copied, s.at)
                val end = minOf(to, s.at + s.text.length)
                if (from < end) out[i].append(s.text, from - s.at, end - s.at)
            }
            copied = to
        }
        var start = 0
        for ((n, segment) in old.withIndex()) {
            for (h in TextDiff.between(segment, next[n])) {
                val (from, to) = start + h.from to start + h.to
                copy(from)
                copied = to
                if (h.text.isEmpty()) continue
                val home = if (to > from) slotAt(from) else home(from, start, start + segment.length)
                if (home >= 0) out[home].append(h.text) else added += insertion(part, from, start, start + segment.length, h.text)
            }
            start += segment.length + 1
        }
        copy(text.length)
        return added + changes(part, out.map { it.toString() }, new.isEmpty() && added.isEmpty())
    }

    private fun slotAt(at: Int) = slots.indexOfFirst { at in it.at until it.at + it.text.length }

    private fun isLink(s: Slot) = local(s.top) == "hyperlink"

    // dove va quello che si aggiunge fra due caratteri: con quello prima, come in Word, ma un collegamento non si allunga
    private fun home(at: Int, from: Int, to: Int): Int {
        val before = if (at > from) slotAt(at - 1) else -1
        val after = if (at < to) slotAt(at) else -1
        if (before >= 0 && (!isLink(slots[before]) || after >= 0 && slots[after].top === slots[before].top)) return before
        if (after >= 0 && (!isLink(slots[after]) || after > 0 && slots[after - 1].top === slots[after].top)) return after
        return -1
    }

    // un pezzo nuovo, dove accanto non c'è testo a cui unirsi
    private fun insertion(part: String, at: Int, from: Int, to: Int, text: String): Splice {
        val before = if (at > 0) slotAt(at - 1) else -1
        val after = if (at < this.text.length) slotAt(at) else -1
        // fra due pezzi fissi dello stesso tratto si sta con loro
        if (before >= 0 && after >= 0 && slots[before].run != null && slots[before].run === slots[after].run) return Splice(part, slots[before].element.end, "", content(text))
        val place = when {
            before >= 0 && (at > from || after < 0 || slots[after].fixed) -> endOf(slots[before])
            after >= 0 -> slots[after].top.start
            before >= 0 -> endOf(slots[before])
            else -> block.innerEnd
        }
        val near = slots.indices.filter { !slots[it].fixed && !isLink(slots[it]) && slots[it].run != null }
        val like = near.lastOrNull { it <= before } ?: near.firstOrNull()
        val format = if (like != null) slots[like].run!!.child("${prefix}rPr") else block.child("${prefix}pPr")?.child("${prefix}rPr")
        val run = "<${prefix}r>${format?.let(tree::raw).orEmpty()}${content(text)}</${prefix}r>"
        if (!block.isEmptyTag) return Splice(part, place, "", run)
        return Splice(part, block.start, tree.raw(block), opened(tree.raw(block)) + run + "</${block.name}>")
    }

    // un campo finisce più in là di dove comincia
    private fun endOf(s: Slot): Int {
        if (s.run == null || local(s.element) != "fldChar") return s.top.end
        var depth = 0
        for (e in tree.all.subList(s.element.order, tree.all.size)) if (e.name == s.element.name) {
            when (tree.attribute(e, "${prefix}fldCharType")) {
                "begin" -> depth++
                "end" -> if (--depth == 0) return generateSequence(e) { it.parent }.first { it.parent === block }.end
            }
        }
        return s.top.end
    }

    private fun changes(part: String, out: List<String>, emptied: Boolean): List<Splice> {
        val all = ArrayList<Splice>()
        // di un paragrafo svuotato resta un tratto, che ne ricorda la formattazione
        val kept = if (emptied) slots.indexOfFirst { !it.fixed } else -1
        val gone = HashSet<XmlSpan>()
        for ((i, s) in slots.withIndex()) {
            if (s.fixed || out[i] == s.text) continue
            if (out[i].isEmpty() && i != kept) gone += s.element
            else all += Splice(part, s.element.start, tree.raw(s.element), if (s.text.isNotEmpty() && local(s.element) == "t") content(out[i], tree.openTag(s.element)) else content(out[i]))
        }
        // via anche i tratti, e i collegamenti, in cui non resta niente
        fun sweep(e: XmlSpan): Boolean {
            if (e in gone) return true
            val empty = when (local(e)) {
                "r" -> e.children.any { it in gone } && e.children.all { it in gone || local(it) in FORMAT }
                "hyperlink", "smartTag" -> e.children.isNotEmpty() && e.children.map(::sweep).all { it }
                else -> false
            }
            if (empty) gone += e
            return empty
        }
        block.children.forEach(::sweep)
        for (e in gone) if (generateSequence(e.parent) { it.parent }.none { it in gone }) all += Splice(part, e.start, tree.raw(e), "")
        return all
    }

    private fun content(text: String, tag: String = "<${prefix}t>"): String {
        if (!word) return piece(text, tag)
        return buildString {
            var from = 0
            for (i in 0..text.length) {
                val c = text.getOrNull(i)
                if (c != null && c != '\t' && c != '\n') continue
                if (i > from || text.isEmpty()) append(piece(text.substring(from, i), tag))
                if (c == '\t') append("<${prefix}tab/>") else if (c == '\n') append("<${prefix}br/>")
                from = i + 1
            }
        }
    }

    private fun piece(text: String, tag: String): String {
        val open = opened(tag)
        val edges = text.isNotEmpty() && (text[0] in " \t\n" || text.last() in " \t\n")
        return (if (edges) XmlText.with(open, "xml:space", "preserve") else open) + XmlText.encode(text) + "</${prefix}t>"
    }

    companion object {
        /** Quello che sta al posto di un pezzo che non è testo. */
        const val FIXED = '\uFFFC'
        private val SPACES = Regex("[\t\r\n]")
        private val OFF = setOf("0", "false", "off")
        private val FORMAT = setOf("rPr", "lastRenderedPageBreak")

        // non si vedono e non occupano posto: restano dove sono
        private val RUN_SILENT = FORMAT + setOf("commentReference", "annotationRef")
        val MARKS = setOf("bookmarkStart", "bookmarkEnd", "commentRangeStart", "commentRangeEnd", "permStart", "permEnd")
        private val SILENT = MARKS + setOf("pPr", "proofErr", "smartTagPr", "rPh", "phoneticPr")

        /** Un segno che apre, anche se era scritto `<nome/>`. */
        fun opened(tag: String) = if (tag.endsWith("/>")) tag.dropLast(2).trimEnd() + ">" else tag
    }
}
