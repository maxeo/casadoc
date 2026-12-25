package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.word.flow.CellFormat
import net.maxeo.casadoc.view.word.flow.RowFormat
import net.maxeo.casadoc.view.word.flow.SIDES
import net.maxeo.casadoc.view.word.flow.SectionFormat
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.RunFormat

/** Le parole che cambiano i formati: del testo, dei paragrafi, delle righe di tabella e delle sezioni. */
internal class RtfFormats(private val fonts: RtfFonts) {
    val colors = RtfColors()

    /** Le misure del documento, da cui parte ogni sezione, e quelle della sezione che si sta leggendo. */
    val document = SectionFormat()
    var section = SectionFormat()

    /** La riga che si sta descrivendo, e quella di una tabella dentro una cella. */
    var row = RowFormat()
    var nestedRow = RowFormat()
    private var cell = CellFormat(0.0)

    // il bordo di cui si sta parlando: come è fatto e a chi va
    private var border: ((String) -> Unit)? = null
    private var borderStyle: String? = null
    private var borderWidth = 1.0
    private var borderColor = "#000000"

    private fun px(twips: Int?) = (twips ?: 0) / 15.0

    private fun color(number: Int?): String? = colors[number ?: 0]

    /** Vero se la parola era una di queste. */
    fun word(word: String, number: Int?, state: RtfState): Boolean = text(word, number, state) || paragraph(word, number, state) || borders(word, number, state) || table(word, number, state) || section(word, number)

    fun plain(state: RtfState) {
        state.font = null
        state.run = RunFormat(size = 12.0, font = fonts.name(fonts.first))
    }

    private fun text(word: String, number: Int?, state: RtfState): Boolean {
        val run = state.run
        val on = number != 0
        when (word) {
            "b" -> run.bold = on
            "i" -> run.italic = on
            "ul" -> run.underline = if (on) "solid" else "none"
            "ulnone" -> run.underline = "none"
            "uldb" -> run.underline = "double"
            "uld", "ulthd" -> run.underline = "dotted"
            "uldash", "uldashd", "uldashdd", "ulldash", "ulthdash" -> run.underline = "dashed"
            "ulwave", "ulhwave", "ululdbwave" -> run.underline = "wavy"
            "ulw", "ulth" -> run.underline = "solid"
            "strike", "striked" -> run.strike = on
            "caps" -> run.caps = on
            "scaps" -> run.smallCaps = on
            "v" -> run.hidden = on
            "deleted" -> state.deleted = on
            "super" -> run.script = if (on) RunFormat.Script.SUPER else RunFormat.Script.NONE
            "sub" -> run.script = if (on) RunFormat.Script.SUB else RunFormat.Script.NONE
            "nosupersub" -> run.script = RunFormat.Script.NONE
            "up" -> run.script = if ((number ?: 6) > 0) RunFormat.Script.SUPER else RunFormat.Script.NONE
            "dn" -> run.script = if ((number ?: 6) > 0) RunFormat.Script.SUB else RunFormat.Script.NONE
            "fs" -> run.size = ((number ?: 24) / 2.0).coerceIn(0.5, 2000.0)
            "cf" -> run.color = color(number) ?: RunFormat.NO_COLOR
            "highlight" -> run.highlight = color(number) ?: RunFormat.NO_COLOR
            "chcbpat", "cb" -> run.shade = color(number) ?: RunFormat.NO_COLOR
            "f" -> {
                state.font = number ?: 0
                run.font = fonts.name(number ?: 0)
            }
            "plain" -> plain(state)
            else -> return false
        }
        return true
    }

    private fun paragraph(word: String, number: Int?, state: RtfState): Boolean {
        val p = state.paragraph
        val f = p.format
        when (word) {
            "pard" -> state.paragraph = RtfParagraph()
            "ql" -> f.align = "left"
            "qr" -> f.align = "right"
            "qc" -> f.align = "center"
            "qj", "qd" -> f.align = "justify"
            "li", "lin" -> f.left = px(number)
            "ri", "rin" -> f.right = px(number)
            "fi" -> f.first = px(number)
            "sb" -> f.before = px(number)
            "sa" -> f.after = px(number)
            "sl" -> p.line = number ?: 0
            "slmult" -> p.lineMultiple = number == 1
            "pagebb" -> f.pageBreak = number != 0
            "outlinelevel" -> f.outline = number?.takeIf { it in 0..8 }
            "s" -> p.style = number ?: 0
            "ls" -> p.list = number ?: 0
            "ilvl" -> p.listLevel = (number ?: 0).coerceIn(0, 8)
            "intbl" -> p.inTable = number != 0
            "itap" -> {
                p.depth = number ?: 1
                p.inTable = p.depth > 0
            }
            "cbpat" -> f.shade = color(number)
            "tqr" -> p.tabAlign = "right"
            "tqc" -> p.tabAlign = "center"
            "tqdec" -> p.tabAlign = "decimal"
            "tldot" -> p.tabLeader = "dot"
            "tlmdot" -> p.tabLeader = "middleDot"
            "tlhyph" -> p.tabLeader = "hyphen"
            "tlul" -> p.tabLeader = "underscore"
            "tlth" -> p.tabLeader = "heavy"
            "tx" -> if (f.tabs.size < MAX_TABS) p.addTab(px(number))
            "dropcapli" -> f.frame = "float:left;"
            else -> return false
        }
        return true
    }

    private fun borders(word: String, number: Int?, state: RtfState): Boolean {
        val f = state.paragraph.format
        when (word) {
            "brdrt" -> target { f.borderTop = it }
            "brdrr" -> target { f.borderRight = it }
            "brdrb" -> target { f.borderBottom = it }
            "brdrl" -> target { f.borderLeft = it }
            "box" -> target {
                f.borderTop = it
                f.borderRight = it
                f.borderBottom = it
                f.borderLeft = it
            }
            "clbrdrt", "clbrdrr", "clbrdrb", "clbrdrl" -> cell.borders.let { b -> target { b[side(word)] = it } }
            "trbrdrt", "trbrdrr", "trbrdrb", "trbrdrl" -> current(state).borders.let { b -> target { b[side(word)] = it } }
            "trbrdrh" -> current(state).borders.let { b -> target { b["insideH"] = it } }
            "trbrdrv" -> current(state).borders.let { b -> target { b["insideV"] = it } }
            "chbrdr", "brdrbtw", "brdrbar" -> target { }
            "brdrnone", "brdrnil" -> border?.invoke("none")
            "brdrs", "brdrth", "brdrsh", "brdrtnthsg", "brdrthtnsg", "brdrhair", "brdremboss", "brdrengrave", "brdroutset", "brdrinset" -> style("solid")
            "brdrdb", "brdrtriple" -> style("double")
            "brdrdot" -> style("dotted")
            "brdrdash", "brdrdashsm", "brdrdashd", "brdrdashdd" -> style("dashed")
            "brdrw" -> {
                borderWidth = px(number)
                style(borderStyle)
            }
            "brdrcf" -> {
                borderColor = color(number) ?: "#000000"
                style(borderStyle)
            }
            else -> return false
        }
        return true
    }

    private fun side(word: String) = SIDES.first { it[0] == word.last() }

    private fun target(set: (String) -> Unit) {
        border = set
        borderStyle = null
        borderWidth = 1.0
        borderColor = "#000000"
    }

    // le parole arrivano una alla volta: il bordo si riscrive ogni volta che se ne sa di più
    private fun style(style: String?) {
        borderStyle = style ?: return
        border?.invoke(Css.border(borderWidth, style, borderColor))
    }

    private fun current(state: RtfState) = if (state.nestedRow) nestedRow else row

    private fun table(word: String, number: Int?, state: RtfState): Boolean {
        val row = current(state)
        when (word) {
            "trowd" -> {
                if (state.nestedRow) nestedRow = RowFormat() else this.row = RowFormat()
                cell = CellFormat(0.0)
            }
            "trleft" -> row.left = px(number)
            "trgaph" -> {
                row.margins["left"] = px(number)
                row.margins["right"] = px(number)
            }
            "trpaddl" -> row.margins["left"] = px(number)
            "trpaddr" -> row.margins["right"] = px(number)
            "trpaddt" -> row.margins["top"] = px(number)
            "trpaddb" -> row.margins["bottom"] = px(number)
            "trrh" -> row.height = Math.abs(px(number))
            "trql" -> row.align = "left"
            "trqc" -> row.align = "center"
            "trqr" -> row.align = "right"
            "clmgf" -> cell.across = CellFormat.Merge.FIRST
            "clmrg" -> cell.across = CellFormat.Merge.NEXT
            "clvmgf" -> cell.down = CellFormat.Merge.FIRST
            "clvmrg" -> cell.down = CellFormat.Merge.NEXT
            "clvertalt" -> cell.align = "top"
            "clvertalc" -> cell.align = "middle"
            "clvertalb" -> cell.align = "bottom"
            "clcbpat" -> cell.shade = color(number)
            "cellx" -> {
                cell.right = px(number)
                if (row.cells.size < MAX_CELLS) row.cells += cell
                cell = CellFormat(0.0)
            }
            else -> return false
        }
        return true
    }

    private fun section(word: String, number: Int?): Boolean {
        // le misure del documento valgono anche per la sezione già cominciata
        fun both(set: SectionFormat.() -> Unit) {
            document.set()
            section.set()
        }
        when (word) {
            "paperw" -> both { width = px(number) }
            "paperh" -> both { height = px(number) }
            "margl" -> both { left = px(number) }
            "margr" -> both { right = px(number) }
            "margt" -> both { top = px(number) }
            "margb" -> both { bottom = px(number) }
            "sectd" -> section = document.copy()
            "pgwsxn" -> section.width = px(number)
            "pghsxn" -> section.height = px(number)
            "marglsxn" -> section.left = px(number)
            "margrsxn" -> section.right = px(number)
            "margtsxn" -> section.top = px(number)
            "margbsxn" -> section.bottom = px(number)
            "headery" -> section.header = px(number)
            "footery" -> section.footer = px(number)
            "cols" -> section.columns = number ?: 1
            "colsx" -> section.gap = px(number)
            "linebetcol" -> section.line = true
            "sbknone" -> section.continuous = true
            "sbkpage", "sbkcol", "sbkeven", "sbkodd" -> section.continuous = false
            "titlepg" -> section.titlePage = true
            "pgnstarts" -> section.start = number
            "pgnrestart" -> section.start = section.start ?: 1
            "pgncont" -> section.start = null
            "pgndec" -> section.numbers = "decimal"
            "pgnucrm" -> section.numbers = "upperRoman"
            "pgnlcrm" -> section.numbers = "lowerRoman"
            "pgnucltr" -> section.numbers = "upperLetter"
            "pgnlcltr" -> section.numbers = "lowerLetter"
            else -> return false
        }
        return true
    }

    private companion object {
        const val MAX_TABS = 100
        const val MAX_CELLS = 200
    }
}
