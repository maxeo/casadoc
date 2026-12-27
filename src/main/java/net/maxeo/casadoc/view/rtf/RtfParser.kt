package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.rtf.RtfTokens.Kind
import net.maxeo.casadoc.view.word.Area
import net.maxeo.casadoc.view.word.WordFields
import net.maxeo.casadoc.view.word.flow.DrawnShape
import net.maxeo.casadoc.view.word.flow.Flow
import net.maxeo.casadoc.view.word.flow.FlowPages
import net.maxeo.casadoc.view.word.flow.FlowText
import net.maxeo.casadoc.view.word.model.Block
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Lists
import net.maxeo.casadoc.view.word.model.Marker
import net.maxeo.casadoc.view.word.model.Note
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Symbols
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.TextDocument
import java.io.ByteArrayOutputStream

/** Esegue un RTF, un pezzo alla volta, e ne ricava il documento. I gruppi aperti stanno in una pila sua: quanti siano non importa. */
internal class RtfParser(private val tokens: RtfTokens, private val pictures: RtfPictures, private val maxBlocks: Int) {
    /** Un testo con paragrafi suoi: il corpo, un'intestazione, una nota, una casella. */
    private class Story(val main: Boolean, val area: () -> Area) {
        val fields = WordFields()
        val text = FlowText(fields)
        val flow = Flow()
        var marker: Pair<String, RunFormat>? = null
    }

    private class OpenNote {
        var end = false
        var sign: String? = null
    }

    val document = TextDocument()
    val warnings = LinkedHashSet<String>()

    private val fonts = RtfFonts()
    private val formats = RtfFormats(fonts)
    private val lists = RtfLists(fonts)
    private val pages = FlowPages(document)
    private val levels = HashMap<Int, Int>()

    private val states = ArrayList<RtfState>()
    private var state = RtfState(Destination.TEXT, RunFormat(size = 12.0), RtfParagraph(), null)
    private var tooDeep = 0

    private val body = Story(true, ::pageArea)
    private var story = body
    private val edges = HashMap<String, List<Block>>()
    private val notes = ArrayList<Note>()
    private var note: OpenNote? = null
    private var noteFormat: RunFormat? = null
    private var footnotes = 0
    private var endnotes = 0

    private val shapes = ArrayList<DrawnShape>()
    private var picture: RtfPicture? = null

    // i byte di testo aspettano qui: un carattere asiatico può essere fatto di due pezzi
    private val bytes = ByteArrayOutputStream()
    private var toSkip = 0

    private var blocks = 0
    private var sectionBlocks = 0
    private var pastFirstPage = false
    private var sectionStarts = false
    private var limitReached = false

    fun parse() {
        while (!limitReached) when (tokens.next()) {
            Kind.OPEN -> open()
            Kind.CLOSE -> if (!close()) break
            Kind.WORD -> word(tokens.word, tokens.number)
            Kind.BYTE -> byte(tokens.byte)
            Kind.END -> break
        }
        // un file tagliato: si chiude quello che è rimasto aperto
        while (states.isNotEmpty()) close()
        flush()
        if (!body.text.isEmpty) paragraph()
        section()
    }

    // ---------------------------------------------------------------- gruppi

    private fun open() {
        flush()
        toSkip = 0
        if (states.size >= MAX_DEPTH) {
            tooDeep++
            return
        }
        states += state
        val outer = state
        state = outer.copy()
        if (outer.twoTexts) state.destination = Destination.SKIP
    }

    /** Falso quando finisce il gruppo che contiene tutto. */
    private fun close(): Boolean {
        flush()
        toSkip = 0
        if (tooDeep > 0) {
            tooDeep--
            return true
        }
        state.onClose?.invoke()
        state = states.removeLastOrNull() ?: return false
        return states.isNotEmpty()
    }

    private fun skip() {
        state.destination = Destination.SKIP
    }

    /** Raccoglie il testo del gruppo per darlo a [done]. */
    private fun collect(destination: Destination = Destination.COLLECT, done: (String) -> Unit) {
        val text = StringBuilder()
        state.destination = destination
        state.collected = text
        state.onClose = { done(text.toString()) }
    }

    /** Legge il gruppo come un testo a parte. */
    private fun story(place: (() -> Area)? = null, done: (List<Block>) -> Unit) {
        val outer = story
        val area = place ?: { outer.area().inside() }
        val inside = Story(false, area)
        story = inside
        state.destination = Destination.TEXT
        state.paragraph = RtfParagraph()
        formats.plain(state)
        state.onClose = {
            if (!inside.text.isEmpty) paragraph()
            story = outer
            done(inside.flow.finish())
        }
    }

    // ---------------------------------------------------------------- parole

    private fun word(word: String, number: Int?) {
        flush()
        if (tooDeep > 0) {
            if (word == "bin") tokens.skip((number ?: 0).toLong())
            return
        }
        if (word == "u") return unicode(number ?: return)
        if (toSkip > 0 && word != "bin") {
            toSkip--
            return
        }
        if (word == "*") {
            state.optional = true
            return
        }
        val optional = state.optional
        state.optional = false
        if (word == "bin") return binary((number ?: 0).toLong())
        if (state.destination == Destination.SKIP) {
            if (word == "ud") state.destination = states.last { !it.twoTexts }.destination
            return
        }
        if (group(word, number)) return
        if (optional) return skip()
        when (state.destination) {
            Destination.PICTURE -> if (picture?.word(word, number) == true) return
            Destination.LIST_LEVEL -> return lists.word(word, number)
            Destination.COLORS -> return formats.colors.word(word, number ?: 0)
            Destination.FONTS -> {
                when (word) {
                    "f" -> fontNumber = number ?: 0
                    "fcharset" -> fontSet = number
                    "cpg" -> fontPage = number
                }
                return
            }
            else -> {}
        }
        if (character(word, number)) return
        if (word.startsWith("shp")) shapes.lastOrNull()?.let { RtfShapes.word(it, word, number ?: 0) }
        when (word) {
            "ansicpg" -> number?.takeIf { it > 0 }?.let { fonts.usual = RtfFonts.page(it) }
            "mac" -> fonts.usual = RtfFonts.page(10000)
            "pc" -> fonts.usual = RtfFonts.page(437)
            "pca" -> fonts.usual = RtfFonts.page(850)
            "deff" -> fonts.first = number ?: 0
            "uc" -> state.skipAfterUnicode = (number ?: 1).coerceIn(0, 100)
            "deftab" -> number?.takeIf { it > 0 }?.let { document.defaultTab = (it / 15.0).coerceIn(4.0, 1000.0) }
            "ftnalt" -> note?.end = true
            "upr" -> state.twoTexts = true
            "pardplain" -> {
                state.paragraph = RtfParagraph()
                formats.plain(state)
            }
            else -> formats.word(word, number, state)
        }
    }

    /** Le parole che dicono di che cosa parla un gruppo. */
    private fun group(word: String, number: Int?): Boolean {
        when (word) {
            "fonttbl" -> state.destination = Destination.FONTS
            "colortbl" -> state.destination = Destination.COLORS
            "stylesheet" -> state.destination = Destination.STYLES
            "listtable", "listoverridetable" -> state.destination = Destination.LIST_LEVEL
            "leveltext" -> collect(done = lists::text)
            "nesttableprops" -> state.nestedRow = true
            "shppict", "ud", "object", "result", "shptxtbox" -> {}
            "nonesttables" -> skip()
            "listtext", "pntext" -> {
                val first = state
                collect { story.marker = it to first.run }
            }
            "field" -> {
                story.fields.begin()
                state.onClose = { if (story.fields.end()) story.text.pageNumber(state.run) }
            }
            "fldinst" -> state.destination = Destination.FIELD_CODE
            "fldrslt" -> if (story.fields.separate()) story.text.pageNumber(state.run)
            "bkmkstart" -> collect { name -> if (name.isNotBlank() && !name.startsWith("_GoBack")) story.text.bookmarks += name.trim() }
            "header", "headerr", "footer", "footerr", "headerf", "footerf" -> story({ formats.section.page().let { Area(it, top = if (word[0] == 'h') it.headerDistance else it.height - it.marginBottom) } }) { edges[word] = it }
            "footnote" -> {
                val outer = note
                val current = OpenNote()
                note = current
                val outside = story
                val format = noteFormat
                noteFormat = null
                story { blocks ->
                    note = outer
                    if (format != null) outside.text.text(sign(current), format)
                    if (blocks.isNotEmpty() && outside.main) (if (current.end) document.endnotes else notes) += Note(blocks)
                }
            }
            "pict" -> {
                val old = picture
                val current = RtfPicture()
                picture = current
                state.destination = Destination.PICTURE
                state.onClose = {
                    if (current.start >= 0 && !current.binary) current.end = tokens.position - 1
                    picture = old
                    val shape = shapes.lastOrNull()
                    val outside = states.last().destination
                    // Word scrive le formule due volte: nell'istruzione del campo e nel risultato, che è quello da mostrare
                    if (outside == Destination.FIELD_CODE) Unit
                    else if (outside != Destination.TEXT && shape != null) shape.picture = pictures.address(current) to current.crop
                    else story.text.add(Image(pictures.address(current), current.width, current.height, css = current.crop))
                }
            }
            "shp", "shpgrp" -> {
                // un gruppo di primo livello è scritto come forma con dentro il gruppo
                if (shapes.size >= MAX_SHAPES) {
                    skip()
                    return true
                }
                val shape = DrawnShape(word == "shpgrp")
                shapes += shape
                state.onClose = {
                    shapes.remove(shape)
                    val outer = shapes.lastOrNull { it.group }
                    if (outer != null) outer.children += shape else shape.inline(story.area()).let { if (it != null) story.text.add(it) else warnings += tr(R.string.office_shapes_not_shown) }
                }
                state.destination = Destination.COLLECT
                state.collected = null
            }
            "shpinst" -> {}
            "sp" -> name = ""
            "sn" -> collect { name = it.trim() }
            "sv" -> {
                val shape = shapes.lastOrNull()
                val property = name
                collect { if (shape != null && it.length < 2000) RtfShapes.property(shape, property, it) }
            }
            "shptxt" -> {
                val shape = shapes.lastOrNull()
                story { shape?.text = it }
            }
            "info", "nonshppict", "objdata", "shprslt", "do", "pn", "pnseclvl", "generator", "filetbl", "revtbl", "rsidtbl", "themedata", "colorschememapping", "datastore", "latentstyles", "xmlnstbl", "annotation", "atnid", "atnauthor", "atrfstart", "atrfend",
            "ftnsep", "ftnsepc", "ftncn", "aftnsep", "aftnsepc", "aftncn", "headerl", "footerl", "tc", "tcn", "xe", "bkmkend", "txe", "rxe", "docvar", "userprops", "template", "background", "formfield", "datafield", "comment", "picprop", "mmathPr", "levelnumbers", "listpicture", "falt", "panose", "fontemb" -> skip()
            else -> return false
        }
        return true
    }

    private var name = ""

    /** I caratteri scritti come parole, e quello che divide il testo. */
    private fun character(word: String, number: Int?): Boolean {
        CHARACTERS[word]?.let {
            text(it)
            return true
        }
        if (state.destination != Destination.TEXT) {
            // il codice di un campo può avere degli a capo
            return word == "par" || word == "tab"
        }
        when (word) {
            "par" -> paragraph()
            "tab" -> story.text.add(TabStop)
            "line" -> story.text.breaks(Break.Kind.LINE)
            "page" -> {
                story.text.breaks(Break.Kind.PAGE)
                pastFirstPage = true
            }
            "column" -> story.text.breaks(Break.Kind.COLUMN)
            "chpgn" -> story.text.pageNumber(state.run)
            "chftn" -> note.let { if (it == null) noteFormat = state.run.copy() else text(sign(it)) }
            "cell" -> cell(1)
            "nestcell" -> cell(state.paragraph.depth.coerceAtLeast(2))
            "row" -> row(1)
            "nestrow" -> row(state.paragraph.depth.coerceAtLeast(2))
            "sect" -> {
                if (!story.main) return true
                if (!story.text.isEmpty) paragraph()
                section()
            }
            else -> return false
        }
        return true
    }

    private fun sign(note: OpenNote): String = note.sign ?: (if (note.end) Lists.number(++endnotes, "lowerRoman") else (++footnotes).toString()).also { note.sign = it }

    private fun binary(length: Long) {
        val p = picture
        if (state.destination == Destination.PICTURE && p != null) {
            p.binary = true
            // la parola «bin» finisce sempre con uno spazio, già letto
            p.start = tokens.position
            p.end = p.start + length
        }
        tokens.skip(length)
    }

    // ---------------------------------------------------------------- testo

    private var fontNumber = 0
    private var fontSet: Int? = null
    private var fontPage: Int? = null

    private fun byte(value: Int) {
        if (toSkip > 0) {
            toSkip--
            return
        }
        when (state.destination) {
            Destination.SKIP, Destination.LIST_LEVEL -> {}
            Destination.PICTURE -> picture?.let { if (it.start < 0) it.start = tokens.position - 1 }
            // prima del gruppo che contiene tutto non c'è niente da leggere
            else -> if (tooDeep == 0 && states.isNotEmpty()) {
                state.optional = false
                bytes.write(value)
                if (bytes.size() >= MAX_BYTES) flush()
            }
        }
    }

    private fun unicode(number: Int) {
        toSkip = 0
        val code = if (number < 0) number + 65536 else number
        if (state.destination != Destination.SKIP) text(if (code in 0x10000..0x10FFFF) String(Character.toChars(code)) else code.toChar().toString())
        toSkip = state.skipAfterUnicode
    }

    private fun flush() {
        if (bytes.size() == 0) return
        val own = if (state.destination == Destination.FONTS) fontPage?.let(RtfFonts::page) else fonts.charset(state.font)
        val s = String(bytes.toByteArray(), own ?: fonts.usual)
        bytes.reset()
        text(s)
    }

    private fun text(s: String) {
        when (state.destination) {
            Destination.TEXT -> if (!state.deleted) story.text.text(s, state.run)
            Destination.FIELD_CODE -> story.fields.code(s)
            Destination.COLLECT -> state.collected?.let { if (it.length < MAX_TEXT) it.append(s) }
            Destination.COLORS -> formats.colors.text(s)
            Destination.FONTS -> {
                fontName.append(s)
                val end = fontName.indexOf(";")
                if (end >= 0) {
                    fonts.add(fontNumber, fontName.substring(0, end).trim(), fontSet, fontPage)
                    fontName.setLength(0)
                    fontSet = null
                    fontPage = null
                }
            }
            Destination.STYLES -> style(s)
            else -> {}
        }
    }

    private val fontName = StringBuilder()

    // degli stili serve solo sapere quali sono titoli: il formato è già scritto in ogni paragrafo
    private fun style(name: String) {
        val clean = name.substringBefore(';').trim().lowercase()
        val level = when {
            clean == "title" -> 1
            clean.startsWith("heading ") -> clean.drop(8).toIntOrNull()?.coerceIn(1, 9)
            else -> state.paragraph.format.outline?.plus(1)
        }
        if (level != null) levels[state.paragraph.style] = level
    }

    // ---------------------------------------------------------------- paragrafi, tabelle, sezioni

    private fun paragraph(depth: Int = state.paragraph.tables) {
        if (++blocks > maxBlocks) {
            if (!limitReached) warnings += tr(R.string.office_document_too_long, Formats.number(maxBlocks.toLong()))
            limitReached = true
            return
        }
        if (story.main) {
            enterSection()
            sectionBlocks++
        }
        val p = state.paragraph
        val format = p.finished()
        if (format.pageBreak && story.main) pastFirstPage = true
        val level = levels[p.style] ?: format.outline?.plus(1) ?: 0
        story.flow.add(story.text.paragraph(format, state.run, level, marker(p, format.first ?: 0.0)), depth)
    }

    private fun marker(p: RtfParagraph, first: Double): Marker? {
        val written = story.marker
        story.marker = null
        val counted = if (p.list > 0) lists.next(p.list, p.listLevel) else null
        val text = if (written != null) written.first.trim('\t').let { if (Symbols.isSymbolFont(written.second.font)) Symbols.bullet(it, written.second.font) else it } else counted ?: return null
        if (text.isBlank()) return null
        val css = written?.second?.copy(font = null)?.css().orEmpty()
        return Marker(text, maxOf(-first, MIN_MARKER), css)
    }

    private fun cell(depth: Int) {
        paragraph(depth)
        story.flow.endCell(depth)
    }

    private fun row(depth: Int) {
        if (!story.text.isEmpty) paragraph(depth)
        story.flow.endRow(depth, if (depth > 1) formats.nestedRow else formats.row)
    }

    private fun section() {
        val read = body.flow.finish()
        if (read.isEmpty() && notes.isEmpty() && document.pages.isNotEmpty()) return
        val format = formats.section.copy()
        pages.add(format, read, notes.toList()) { first ->
            fun edge(name: String) = (if (first) edges["${name}f"] else edges["${name}r"] ?: edges[name]).orEmpty()
            edge("header") to edge("footer")
        }
        notes.clear()
        // la prossima parte da questa, se non ne dice di sue
        formats.section = format.copy(start = null, continuous = false)
        sectionStarts = true
    }

    // dove finisce una pagina il file non lo dice: dopo un po' di paragrafi le posizioni prese dal foglio non valgono più
    private fun pageArea(): Area {
        enterSection()
        return formats.section.area(!pastFirstPage && sectionBlocks < FlowPages.FIRST_PAGE)
    }

    // se una sezione continua la pagina lo si sa solo dopo le sue parole
    private fun enterSection() {
        if (sectionStarts && !formats.section.continuous) {
            sectionBlocks = 0
            pastFirstPage = false
        }
        sectionStarts = false
    }

    private companion object {
        const val MAX_DEPTH = 1000
        const val MAX_SHAPES = 50
        const val MAX_TEXT = 1 shl 20
        const val MAX_BYTES = 1 shl 16
        const val MIN_MARKER = 24.0
        val CHARACTERS = mapOf(
            "emdash" to "—", "endash" to "–", "bullet" to "•", "lquote" to "‘", "rquote" to "’", "ldblquote" to "“", "rdblquote" to "”", "emspace" to "\u2003", "enspace" to "\u2002", "qmspace" to "\u2005",
            "~" to "\u00A0", "-" to "\u00AD", "_" to "\u2011", "zwj" to "\u200D", "zwnj" to "\u200C", "ltrmark" to "\u200E", "rtlmark" to "\u200F",
        )
    }
}
