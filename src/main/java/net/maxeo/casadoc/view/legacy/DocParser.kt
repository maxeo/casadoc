package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.WordFields
import net.maxeo.casadoc.view.word.flow.Flow
import net.maxeo.casadoc.view.word.flow.FlowPages
import net.maxeo.casadoc.view.word.flow.FlowText
import net.maxeo.casadoc.view.word.flow.RowFormat
import net.maxeo.casadoc.view.word.flow.SectionFormat
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Marker
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Symbols
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.TextDocument

/** Mette insieme un documento Word 97-2003: percorre i caratteri del testo, e per ognuno chiede alle tabelle del file che formato ha. */
internal class DocParser(private val file: DocFile, private val pictures: DocPictures, private val maxBlocks: Int) {
    val document = TextDocument()
    val warnings = LinkedHashSet<String>()

    private val styles = DocStyles(file)
    private val formats = DocFormats(file)
    private val lists = DocLists(file, styles)
    private val drawings = DocDrawings(file, pictures)

    // le note richiamate nel corpo: a quale carattere, di che tipo e quale
    private val references = HashMap<Int, Reference>()
    private val bookmarks = HashMap<Int, ArrayList<String>>()
    private val notes = ArrayList<Note>()
    private var footnotes = 0
    private var endnotes = 0

    private var section = SectionFormat()
    private var sectionBlocks = 0
    private var pastFirstPage = false
    private var blocks = 0
    private var limitReached = false

    private class Reference(val index: Int, val end: Boolean, val counted: Boolean)

    /** I testi del file che non sono il corpo. */
    private enum class Part(val story: Int) { BODY(0), NOTE(1), EDGE(2), END_NOTE(5), BOX(6), EDGE_BOX(7) }

    fun parse() {
        file.part(PROPERTIES)?.takeIf { it.size >= 12 }?.let { p -> p.u16(10).takeIf { it > 0 }?.let { document.defaultTab = (it / DocStyles.TWIPS).coerceIn(4.0, 1000.0) } }
        references(NOTES, false)
        references(END_NOTES, true)
        bookmarks()
        val text = file.story(Part.BODY.story)
        val sections = DocSections.read(file).ifEmpty { listOf(DocSection(text.last, SectionFormat())) }
        val body = Story(Part.BODY, null, ::pageArea)
        val pages = FlowPages(document)
        val header = arrayOfNulls<List<Block>>(EDGES)
        var at = text.first
        for ((i, s) in sections.withIndex()) {
            if (limitReached) break
            val end = if (i == sections.size - 1) text.last else s.end.coerceIn(at - 1, text.last)
            section = s.format
            if (!s.format.continuous) {
                sectionBlocks = 0
                pastFirstPage = false
            }
            val read = body.read(at..end)
            at = end + 1
            for (e in 0 until EDGES) edge(i, e)?.let { header[e] = it }
            pages.add(section, read, notes.toList()) { first -> header[if (first) 4 else 1].orEmpty() to header[if (first) 5 else 3].orEmpty() }
            notes.clear()
        }
    }

    // ---------------------------------------------------------------- tabelle del file

    private fun references(table: Int, end: Boolean) {
        val refs = file.positions(table, 2) ?: return
        for (i in 0 until refs.count) references[refs.position(i)] = Reference(i, end, refs.data.u16(refs.at(i)) != 0)
    }

    private fun bookmarks() {
        val names = file.part(BOOKMARK_NAMES) ?: return
        val starts = file.positions(BOOKMARK_STARTS, 4) ?: return
        var at = 6
        for (i in 0 until starts.count) {
            if (at + 2 > names.size) return
            val length = names.u16(at)
            at += 2
            if (at + length * 2 > names.size) return
            val name = String(CharArray(length) { names.u16(at + it * 2).toChar() })
            at += length * 2
            if (name != "_GoBack") bookmarks.getOrPut(starts.position(i)) { ArrayList() } += name
        }
    }

    /** Il pezzo numero [index] di una parte, coi confini scritti nella tabella [table]. */
    private fun part(part: Part, table: Int, size: Int, index: Int): IntRange? {
        val all = file.story(part.story)
        val limits = file.positions(table, size) ?: return null
        if (index !in 0 until limits.count) return null
        val from = limits.position(index)
        val to = limits.position(index + 1)
        val length = all.last - all.first + 1
        return if (from < 0 || to <= from || to > length) null else all.first + from until all.first + to
    }

    // prima ci sono le righe di separazione delle note; una mancante è quella della sezione di prima
    private fun edge(section: Int, kind: Int): List<Block>? {
        val range = part(Part.EDGE, EDGE_LIMITS, 0, EDGES + section * EDGES + kind) ?: return null
        val area = this.section.page().let { p -> Area(p, top = if (kind == 0 || kind == 1 || kind == 4) p.headerDistance else p.height - p.marginBottom) }
        // l'ultimo segno di paragrafo non è di nessuno
        return Story(Part.EDGE, null) { area }.read(range.first until range.last)
    }

    // ---------------------------------------------------------------- testo

    /** Un testo con paragrafi suoi. [sign] è il numero della nota, se lo è. */
    private inner class Story(private val part: Part, private val sign: String?, private val area: () -> Area) {
        private val fields = WordFields()
        private val text = FlowText(fields)
        private val flow = Flow()
        private val start = file.story(part.story).first

        fun read(range: IntRange): List<Block> {
            var at = range.first
            while (at <= range.last && !limitReached) {
                var end = at
                while (end < range.last && !ends(end)) end++
                paragraph(at, end, end == range.last)
                at = end + 1
            }
            return flow.finish()
        }

        private fun ends(position: Int) = char(position).let { it == PARAGRAPH || it == CELL }

        private fun paragraph(from: Int, to: Int, last: Boolean) {
            val mark = char(to)
            val piece = file.piece(to)
            val changes = piece?.let { formats.paragraph(byte(it, to)) }
            val p = styles.paragraph(changes?.style ?: 0).copy()
            p.style = changes?.style ?: 0
            if (changes != null) styles.apply(p, changes.data, changes.from, changes.to)
            piece?.changes?.let { styles.apply(p, it, 0, it.size) }
            val base = styles.run(p.style)
            // la fine di una sezione è anche quella del paragrafo
            val closed = mark == PARAGRAPH || mark == CELL || last && mark == PAGE
            runs(from, if (closed) to - 1 else to, base)
            if (p.rowEnd && mark == CELL) return flow.endRow(1, changes?.let(DocRows::read) ?: RowFormat())
            if (p.innerRowEnd) return flow.endRow(p.depth.coerceAtLeast(2), changes?.let(DocRows::read) ?: RowFormat())
            if (mark == PAGE && closed && text.isEmpty) return
            if (++blocks > maxBlocks) {
                warnings += tr(R.string.office_document_too_long, Formats.number(maxBlocks.toLong()))
                limitReached = true
                return
            }
            if (part == Part.BODY) {
                sectionBlocks++
                if (p.format.pageBreak) pastFirstPage = true
            }
            val own = piece?.let { run(it, byte(it, to), base).format } ?: base
            val level = lists.level(p.list, p.level)
            if (level != null) {
                // quello che il paragrafo dice di suo conta più del livello, che conta più degli stili
                val depth = p.depth
                styles.apply(p, level.paragraph, 0, level.paragraph.size)
                if (changes != null) styles.apply(p, changes.data, changes.from, changes.to)
                p.depth = depth
            }
            val marker = level?.let { marker(p, it, own) }
            val cell = mark == CELL && p.inTable
            flow.add(text.paragraph(p.format, own, styles.level(p.style, p.format.outline), marker), if (cell) 1 else p.tables)
            if (cell) flow.endCell(1) else if (p.innerCell) flow.endCell(p.depth.coerceAtLeast(2))
        }

        private fun marker(p: DocParagraph, level: DocLevel, own: RunFormat): Marker? {
            val number = lists.next(p.list, p.level)
            if (number.isBlank()) return null
            val run = DocRun(own.copy())
            styles.apply(run, level.run, 0, level.run.size, own)
            return Marker(number, maxOf(-(p.format.first ?: 0.0), MIN_MARKER), run.format.copy(font = null).css())
        }

        /** I caratteri da [from] a [to], a tratti con lo stesso formato. */
        private fun runs(from: Int, to: Int, base: RunFormat) {
            var at = from
            while (at <= to) {
                val piece = file.piece(at)
                if (piece == null) {
                    at++
                    continue
                }
                val offset = byte(piece, at)
                val size = if (piece.wide) 2 else 1
                val limit = formats.run(offset)?.let { (it.end.toLong() - offset + size - 1) / size } ?: 1L
                val end = minOf(to + 1L, piece.to.toLong(), at + limit.coerceAtLeast(1)).toInt()
                val run = run(piece, offset, base)
                for (i in at until end) character(i, char(i), run)
                plain(run)
                at = end
            }
        }

        private val waiting = StringBuilder()

        private fun plain(run: DocRun) {
            if (waiting.isEmpty()) return
            if (fields.inCode) fields.code(waiting.toString()) else if (!run.deleted) text.text(waiting.toString(), run.format)
            waiting.setLength(0)
        }

        private fun character(position: Int, c: Char, run: DocRun) {
            if (part == Part.BODY && !fields.inCode) bookmarks[position]?.let { text.bookmarks += it }
            val reference = if (part == Part.BODY) references[position] else null
            if (c >= ' ' && reference == null && run.symbol == null) {
                waiting.append(c)
                return
            }
            plain(run)
            when (c) {
                '\u0013' -> return fields.begin()
                '\u0014' -> return if (fields.separate()) text.pageNumber(run.format) else Unit
                '\u0015' -> return if (fields.end()) text.pageNumber(run.format) else Unit
            }
            if (fields.inCode || run.deleted || run.format.hidden == true) return
            if (reference != null) note(reference, c, run)
            else if (c >= ' ') run.symbol.let { s ->
                if (s == null) waiting.append(c) else text.text(Symbols.char(s.second, styles.font(s.first)).toString(), run.format)
            } else when (c) {
                '\t' -> text.add(TabStop)
                '\u000B' -> text.breaks(Break.Kind.LINE)
                PAGE -> {
                    text.breaks(Break.Kind.PAGE)
                    if (part == Part.BODY) pastFirstPage = true
                }
                '\u000E' -> text.breaks(Break.Kind.COLUMN)
                '\u001E' -> waiting.append('\u2011')
                '\u001F' -> waiting.append('\u00AD')
                else -> if (run.special) special(position, c, run)
            }
        }

        private fun special(position: Int, c: Char, run: DocRun) {
            when (c) {
                '\u0000' -> text.pageNumber(run.format)
                '\u0001' -> if (run.picture >= 0) drawings.inline(run.picture)?.let(text::add)
                '\u0002' -> if (sign != null) text.text(sign, run.format)
                '\u0008' -> if (part == Part.BODY || part == Part.EDGE) {
                    val edge = part == Part.EDGE
                    val shape = drawings.anchored(position - start, edge, area()) { box(it, edge) }
                    if (shape != null) text.add(shape) else warnings += tr(R.string.office_shapes_not_shown)
                }
            }
        }

        private fun box(index: Int, edge: Boolean): List<Block> {
            val range = (if (edge) part(Part.EDGE_BOX, EDGE_BOXES, BOX_SIZE, index - 1) else part(Part.BOX, BOXES, BOX_SIZE, index - 1)) ?: return emptyList()
            val inside = area().inside()
            // in fondo c'è un paragrafo in più, che non è di nessuno
            val end = if (range.last > range.first && char(range.last) == PARAGRAPH && char(range.last - 1) == PARAGRAPH) range.last - 1 else range.last
            return Story(if (edge) Part.EDGE_BOX else Part.BOX, null) { inside }.read(range.first..end)
        }

        private fun note(reference: Reference, c: Char, run: DocRun) {
            val number = if (!reference.counted) c.toString() else if (reference.end) Lists.number(++endnotes, "lowerRoman") else (++footnotes).toString()
            text.text(number, run.format)
            val range = part(if (reference.end) Part.END_NOTE else Part.NOTE, if (reference.end) END_NOTE_LIMITS else NOTE_LIMITS, 0, reference.index) ?: return
            val inside = area().inside()
            val read = Story(if (reference.end) Part.END_NOTE else Part.NOTE, number) { inside }.read(range)
            if (read.isNotEmpty()) (if (reference.end) document.endnotes else notes) += Note(read)
        }
    }

    private fun byte(piece: DocPiece, position: Int): Int = piece.offset + (position - piece.from) * if (piece.wide) 2 else 1

    private var current: DocPiece? = null

    private fun char(position: Int): Char {
        val piece = current?.takeIf { position >= it.from && position < it.to } ?: file.piece(position)?.also { current = it } ?: return PARAGRAPH
        val at = byte(piece, position)
        if (at < 0 || at + 2 > file.main.size) return PARAGRAPH
        return if (piece.wide) file.main.u16(at).toChar() else LATIN[file.main.u8(at)]
    }

    private fun run(piece: DocPiece, offset: Int, base: RunFormat): DocRun {
        val run = DocRun(base.copy())
        formats.run(offset)?.let { styles.apply(run, it.data, it.from, it.to, base) }
        piece.changes?.let { styles.apply(run, it, 0, it.size, base) }
        return run
    }

    private fun pageArea(): Area = section.area(!pastFirstPage && sectionBlocks < FlowPages.FIRST_PAGE)

    companion object {
        private const val PROPERTIES = 31
        private const val NOTES = 2
        private const val NOTE_LIMITS = 3
        private const val EDGE_LIMITS = 11
        private const val BOOKMARK_NAMES = 21
        private const val BOOKMARK_STARTS = 22
        private const val END_NOTES = 46
        private const val END_NOTE_LIMITS = 47
        private const val BOXES = 56
        private const val EDGE_BOXES = 58
        private const val BOX_SIZE = 22
        private const val MIN_MARKER = 24.0

        // intestazione e piè di pagina delle pagine pari, delle dispari e della prima
        private const val EDGES = 6
        private const val PARAGRAPH = '\r'
        private const val CELL = '\u0007'
        private const val PAGE = '\u000C'

        /** I 256 caratteri a un byte. */
        val LATIN: String = String(ByteArray(256) { it.toByte() }, charset("windows-1252"))
    }
}
