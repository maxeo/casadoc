package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Tab

/** Il formato del testo di Word: quello che serve alla pagina, e quello che dice che cos'è un carattere speciale. */
internal class DocRun(val format: RunFormat = RunFormat()) {
    /** Il carattere non è testo ma il segno di un'immagine, di una nota… */
    var special = false
    var picture = -1
    var deleted = false

    /** Un carattere preso da un font di simboli: il font e il numero. */
    var symbol: Pair<Int, Int>? = null

    fun copy() = DocRun(format.copy()).also {
        it.special = special
        it.picture = picture
        it.deleted = deleted
        it.symbol = symbol
    }
}

/** Il formato di un paragrafo, con quello che dice delle tabelle e degli elenchi. */
internal class DocParagraph(val format: ParagraphFormat = ParagraphFormat()) {
    var style = 0
    var inTable = false
    var depth = 0
    var rowEnd = false
    var innerCell = false
    var innerRowEnd = false
    var list = 0
    var level = 0

    val tables: Int get() = if (depth > 0) depth else if (inTable) 1 else 0

    fun copy() = DocParagraph(format.copy()).also {
        it.style = style
        it.inTable = inTable
        it.depth = depth
        it.list = list
        it.level = level
    }
}

/** Gli stili (STSH) e i caratteri del documento, e come si applicano le modifiche di formato. */
internal class DocStyles(file: DocFile) {
    private class Style(val kind: Int, val base: Int, val code: Int, val paragraph: ByteArray?, val run: ByteArray?)

    private val fonts = file.part(FONTS)?.let(::fonts).orEmpty()
    private val styles: List<Style?>
    private var usualFont: Int? = null
    private val runs = HashMap<Int, RunFormat>()
    private val paragraphs = HashMap<Int, DocParagraph>()

    init {
        styles = file.part(STYLES)?.let(::styles).orEmpty()
    }

    // ---------------------------------------------------------------- lettura

    private fun fonts(data: ByteArray): List<String> {
        val out = ArrayList<String>()
        if (data.size < 4) return out
        var at = 4
        repeat(data.u16(0).coerceAtMost(5000)) {
            if (at >= data.size) return out
            val length = data.u8(at) + 1
            out += text(data, at + 40, minOf(at + length, data.size))
            at += length
        }
        return out
    }

    // un testo a due byte che finisce con uno zero
    private fun text(data: ByteArray, from: Int, to: Int): String {
        val out = StringBuilder()
        var at = from
        while (at + 1 < to && data.u16(at) != 0) {
            out.append(data.u16(at).toChar())
            at += 2
        }
        return out.toString()
    }

    private fun styles(data: ByteArray): List<Style?> {
        val out = ArrayList<Style?>()
        if (data.size < 20) return out
        val header = data.u16(0)
        val fixed = data.u16(4)
        usualFont = data.u16(14)
        var at = 2 + header
        repeat(data.u16(2).coerceAtMost(4095)) {
            if (at + 2 > data.size) return out
            val length = data.u16(at)
            val start = at + 2
            out += if (length < 10 || start + length > data.size) null else style(data, start, start + length, fixed)
            at = start + length
        }
        return out
    }

    private fun style(data: ByteArray, start: Int, end: Int, fixed: Int): Style? {
        val kind = data.u16(start + 2) and 0xF
        val base = data.u16(start + 2) shr 4
        val count = data.u16(start + 4) and 0xF
        var at = start + fixed
        if (at + 2 > end) return null
        at += 2 + data.u16(at) * 2 + 2
        val parts = ArrayList<ByteArray>()
        repeat(count) {
            // ogni parte comincia a un numero pari di byte
            if ((at - start) % 2 != 0) at++
            if (at + 2 > end) return@repeat
            val length = data.u16(at)
            parts += data.copyOfRange(at + 2, minOf(end, at + 2 + length))
            at += 2 + length
        }
        // la parte del paragrafo comincia col numero dello stile stesso
        fun paragraph(i: Int) = parts.getOrNull(i)?.takeIf { it.size > 2 }?.let { it.copyOfRange(2, it.size) }
        return when (kind) {
            1 -> Style(kind, base, data.u16(start) and 0xFFF, paragraph(0), parts.getOrNull(1))
            2 -> Style(kind, base, 0, null, parts.getOrNull(0))
            3 -> Style(kind, base, 0, paragraph(1), parts.getOrNull(2))
            else -> null
        }
    }

    // ---------------------------------------------------------------- uso

    fun font(index: Int): String? = fonts.getOrNull(index)?.takeIf { it.isNotBlank() }

    private fun chain(id: Int): List<Style> {
        val out = LinkedHashSet<Style>()
        var at = styles.getOrNull(id)
        while (at != null && out.size < MAX_CHAIN && out.add(at)) at = styles.getOrNull(at.base)
        return out.toList().asReversed()
    }

    /** Il testo di uno stile di paragrafo. */
    fun run(style: Int): RunFormat = runs.getOrPut(style) {
        val run = DocRun(RunFormat(size = 10.0, font = usualFont?.let(::font)))
        for (s in chain(style)) s.run?.let { apply(run, it, 0, it.size, run.format.copy()) }
        run.format
    }

    fun paragraph(style: Int): DocParagraph = paragraphs.getOrPut(style) {
        DocParagraph().also { p ->
            for (s in chain(style)) s.paragraph?.let { apply(p, it, 0, it.size) }
            p.style = style
        }
    }

    /** Il livello di titolo di uno stile; 0 se non lo è. */
    fun level(style: Int, outline: Int?): Int {
        for (s in chain(style).asReversed()) when (s.code) {
            in 1..9 -> return s.code
            TITLE -> return 1
        }
        return if (outline != null && outline in 0..8) outline + 1 else 0
    }

    /** Applica a [run] le modifiche di testo; [base] è il formato dello stile, da cui partono grassetto e simili. Con [inside] sono quelle di uno stile di carattere, che non ne richiama altri. */
    fun apply(run: DocRun, data: ByteArray, from: Int, to: Int, base: RunFormat, inside: Boolean = false) {
        val f = run.format
        fun toggle(s: DocSprm, usual: Boolean?): Boolean? = when (s.byte) {
            0 -> false
            1 -> true
            128 -> usual
            129 -> usual != true
            else -> usual
        }
        DocSprm.each(data, from, to) { s ->
            when (s.code) {
                0x4A30 -> if (!inside) styles.getOrNull(s.word)?.takeIf { it.kind == 2 }?.let { for (c in chain(s.word)) c.run?.let { r -> apply(run, r, 0, r.size, base, true) } }
                0x2A32, 0x2A33 -> {
                    val kept = base.copy()
                    f.bold = kept.bold
                    f.italic = kept.italic
                    f.underline = kept.underline
                    f.strike = kept.strike
                    f.color = kept.color
                    f.size = kept.size
                    f.font = kept.font
                    f.script = kept.script
                }
                0x0835 -> f.bold = toggle(s, base.bold)
                0x0836 -> f.italic = toggle(s, base.italic)
                0x0837, 0x2A53 -> f.strike = toggle(s, base.strike)
                0x083A -> f.smallCaps = toggle(s, base.smallCaps)
                0x083B -> f.caps = toggle(s, base.caps)
                0x083C, 0x0818 -> f.hidden = toggle(s, base.hidden)
                0x0800 -> run.deleted = s.on
                0x2A3E -> f.underline = when (s.byte) {
                    0, 5 -> "none"
                    3 -> "double"
                    4, 20 -> "dotted"
                    7, 9, 10, 23, 25, 26, 39, 55 -> "dashed"
                    11, 27, 43 -> "wavy"
                    else -> "solid"
                }
                0x2A42 -> f.color = DocLook.color(s.byte) ?: RunFormat.NO_COLOR
                0x6870 -> f.color = DocLook.rgb(s.int) ?: RunFormat.NO_COLOR
                0x2A0C -> f.highlight = DocLook.color(s.byte) ?: RunFormat.NO_COLOR
                0x4866 -> f.shade = DocLook.oldShade(s.word) ?: RunFormat.NO_COLOR
                0xCA71 -> f.shade = shade(s) ?: RunFormat.NO_COLOR
                0x4A43 -> s.word.takeIf { it in 2..3276 }?.let { f.size = it / 2.0 }
                0x4A4F -> font(s.word)?.let { f.font = it }
                0x2A48 -> f.script = when (s.byte) {
                    1 -> RunFormat.Script.SUPER
                    2 -> RunFormat.Script.SUB
                    else -> RunFormat.Script.NONE
                }
                0x0855 -> run.special = s.on
                0x6A03 -> {
                    run.special = true
                    run.picture = s.int
                }
                0x6A09 -> {
                    run.special = true
                    run.symbol = s.u16(0) to s.u16(2)
                }
            }
        }
    }

    fun apply(p: DocParagraph, data: ByteArray, from: Int, to: Int) {
        val f = p.format
        DocSprm.each(data, from, to) { s ->
            when (s.code) {
                0x2403, 0x2461 -> f.align = when (s.byte) {
                    1 -> "center"
                    2 -> "right"
                    0 -> "left"
                    else -> "justify"
                }
                0x840F, 0x845E -> f.left = s.short / TWIPS
                0x840E, 0x845D -> f.right = s.short / TWIPS
                0x8411, 0x8460 -> f.first = s.short / TWIPS
                0xA413 -> f.before = s.word / TWIPS
                0xA414 -> f.after = s.word / TWIPS
                0x6412 -> if (s.i16(0) != 0) {
                    f.lineFixed = s.i16(2) != 1
                    f.line = if (f.lineFixed) Math.abs(s.i16(0)) / TWIPS else s.i16(0) / 240.0
                }
                0x2407 -> f.pageBreak = s.on
                0x2640 -> f.outline = s.byte.takeIf { it in 0..8 }
                0x460B -> p.list = s.short
                0x260A -> p.level = s.byte.coerceIn(0, 8)
                0x2416 -> p.inTable = s.on
                0x2417 -> p.rowEnd = s.on
                0x6649 -> p.depth = s.int.coerceIn(0, 20)
                0x664A -> p.depth = (p.depth + s.int).coerceIn(0, 20)
                0x244B -> p.innerCell = s.on
                0x244C -> p.innerRowEnd = s.on
                0x442D -> f.shade = DocLook.oldShade(s.word)
                0xC64D -> f.shade = shade(s)
                0xC60D -> tabs(f, s, false)
                0xC615 -> tabs(f, s, true)
                0x6424 -> f.borderTop = border(s, false) ?: f.borderTop
                0x6425 -> f.borderLeft = border(s, false) ?: f.borderLeft
                0x6426 -> f.borderBottom = border(s, false) ?: f.borderBottom
                0x6427 -> f.borderRight = border(s, false) ?: f.borderRight
                0xC64E -> f.borderTop = border(s, true) ?: f.borderTop
                0xC64F -> f.borderLeft = border(s, true) ?: f.borderLeft
                0xC650 -> f.borderBottom = border(s, true) ?: f.borderBottom
                0xC651 -> f.borderRight = border(s, true) ?: f.borderRight
                // una cornice al centro o a destra, come quella del numero di pagina
                0x8418 -> f.frame = when (s.short) {
                    -4 -> "position:absolute;left:0;right:0;text-align:center;pointer-events:none;"
                    -8, -16 -> "position:absolute;left:0;right:0;text-align:right;pointer-events:none;"
                    else -> null
                }
            }
        }
    }

    private fun bytes(s: DocSprm) = ByteArray(s.size) { s.u8(it).toByte() }

    private fun shade(s: DocSprm) = DocLook.shade(bytes(s), 0)

    private fun border(s: DocSprm, wide: Boolean) = bytes(s).let { if (wide) DocLook.wideBorder(it, 0) else DocLook.border(it, 0) }

    // quelle da togliere, quelle da aggiungere e, di queste, allineamento e riempitivo
    private fun tabs(f: ParagraphFormat, s: DocSprm, tolerant: Boolean) {
        val removed = s.u8(0)
        val gone = (0 until removed).map { s.i16(1 + it * 2) }
        val at = 1 + removed * if (tolerant) 4 else 2
        val added = s.u8(at)
        val tabs = f.tabs.filterKeys { x -> gone.none { Math.abs(it / TWIPS - x) < 1.7 } }.toMutableMap()
        for (i in 0 until minOf(added, 64)) {
            val x = s.i16(at + 1 + i * 2) / TWIPS
            val look = s.u8(at + 1 + added * 2 + i)
            tabs[x] = Tab(x, listOf("left", "center", "right", "decimal").getOrElse(look and 7) { "left" }, listOf("none", "dot", "hyphen", "underscore", "heavy", "middleDot").getOrElse(look shr 3 and 7) { "none" })
        }
        f.tabs = tabs
    }

    companion object {
        const val TWIPS = 15.0
        private const val STYLES = 1
        private const val FONTS = 15
        private const val TITLE = 62
        private const val MAX_CHAIN = 12
    }
}
