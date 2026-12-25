package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.powerpoint.Bullets
import net.maxeo.casadoc.view.powerpoint.TextStyle
import net.maxeo.casadoc.view.powerpoint.css
import net.maxeo.casadoc.view.powerpoint.model.Anchor
import net.maxeo.casadoc.view.powerpoint.model.Insets
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Paragraph
import net.maxeo.casadoc.view.powerpoint.model.TextBody
import net.maxeo.casadoc.view.powerpoint.model.TextRun
import net.maxeo.casadoc.view.powerpoint.model.TextTurn

/** Il testo delle forme di una pagina: una lista di caratteri, con accanto gli stili dei paragrafi e dei pezzi e i campi da riempire. */
internal class PptText(private val context: PptContext, private val sheet: PptSheet) {
    private class Span(val end: Int, val style: PptStyle, val level: Int = 0)

    private class Marked(val start: Int, val end: Int, val link: Link)

    /** Il testo di [shape]; null se non ne ha. Di un segnaposto del mastro si vedono solo i campi, con quello che dice la slide. */
    fun body(shape: PptShape): TextBody? {
        if (shape.type in PptGeometry.WORD_ART) wordArt(shape)?.let { return it }
        val records = shape.textbox?.children ?: return null
        val reference = records.firstOrNull { it.type == PptRecord.OUTLINE_REF }?.i32(0)
        val all = if (reference == null) records else context.outline(reference) + records
        val numbers = if (reference == null) numbering(shape) else context.outlineNumbers(reference)
        val paragraphs = paragraphs(all, numbers)
        val inset = { id: Int, normal: Double -> (shape[id]?.div(PptColors.EMU) ?: normal).coerceIn(0.0, 2000.0) }
        return TextBody(
            paragraphs,
            when (shape[0x87] ?: 0) {
                1, 4 -> Anchor.CENTER
                2, 5, 7, 9 -> Anchor.BOTTOM
                else -> Anchor.TOP
            },
            Insets(inset(0x81, 9.6), inset(0x82, 4.8), inset(0x83, 9.6), inset(0x84, 4.8)),
            wrap = shape[0x85] != 2,
            turn = when (shape[0x88]) {
                1, 3, 5 -> TextTurn.RIGHT
                2 -> TextTurn.LEFT
                else -> TextTurn.NONE
            },
        )
    }

    private fun numbering(shape: PptShape): List<Pair<Int, Int>?> = shape.client?.children(PptRecord.TAGS).orEmpty().flatMap(::tagged).firstOrNull { it.type == PptRecord.TEXT_STYLE_9 }?.let(::numbers).orEmpty()

    private fun paragraphs(records: List<PptRecord>, numbers: List<Pair<Int, Int>?>): List<Paragraph> {
        val text = plain(records)
        if (text.isEmpty()) return emptyList()
        val type = records.firstOrNull { it.type == PptRecord.TEXT_HEADER }?.i32(0) ?: OTHER
        val (blocks, spans) = styles(records.firstOrNull { it.type == PptRecord.TEXT_STYLE }, text.length)
        val ruler = records.firstOrNull { it.type == PptRecord.TEXT_RULER }?.let(::ruler).orEmpty()
        val levels = Array(LEVELS) { level(type, it, ruler) }
        val fields = records.filter { it.type in FIELDS }.associate { it.i32(0) to field(it) }
        val links = links(records)
        val counters = arrayOfNulls<Triple<Int, Int, Int>>(LEVELS)
        val out = ArrayList<Paragraph>()
        var block = 0
        var span = 0
        // la voce di «numbers» che vale adesso: i pezzi ne dicono solo le ultime quattro cifre binarie
        var extra = 0
        var start = 0
        for (line in text.split('\r')) {
            while (block < blocks.lastIndex && blocks[block].end <= start) block++
            val level = blocks.getOrNull(block)?.level ?: 0
            val base = blocks.getOrNull(block)?.style?.over(levels[level]) ?: levels[level]
            val runs = ArrayList<TextRun>()
            var at = start
            val end = start + line.length
            var mark = base
            while (true) {
                while (span < spans.lastIndex && spans[span].end <= at) span++
                val own = spans.getOrNull(span)?.style
                val style = own?.over(base) ?: base
                if (at == start) {
                    mark = style
                    val wanted = own?.extension ?: 0
                    while (extra % 16 != wanted) extra++
                }
                if (at >= end) break
                val until = minOf(end, spans.getOrNull(span)?.end?.takeIf { it > at } ?: end)
                pieces(text, at, until, style, fields, links, runs)
                at = until
            }
            val hasText = runs.any { it.text.isNotEmpty() }
            val number = numbers.getOrNull(extra)
            counters.fill(null, level + 1)
            val bullet = if (!hasText) null else if (number == null || base.hasBullet == false) {
                counters[level] = null
                if (base.hasBullet == true) base.bullet?.let { Bullets.symbol(it.toString(), if (base.ownBulletFont == false) null else context.font(base.bulletFont)) } else null
            } else {
                val (scheme, first) = number
                val n = counters[level]?.takeIf { it.first == scheme && it.second == first }?.let { it.third + 1 } ?: first
                counters[level] = Triple(scheme, first, n)
                TextStyle.formatNumber(SCHEMES.getOrElse(scheme) { "arabicPeriod" }, n) + "\u00A0"
            }
            out += paragraph(base, runs, bullet, runs.maxOfOrNull { it.sizePt } ?: size(mark))
            start = end + 1
            if (!context.room(out.size < MAX_PARAGRAPHS)) break
        }
        return out
    }

    private fun paragraph(style: PptStyle, runs: List<TextRun>, bullet: String?, size: Double): Paragraph {
        // zero o più sono percento di una riga, meno di zero sono misure
        fun space(v: Int?) = if (v == null) 0.0 else if (v >= 0) v / 100.0 * size * LINE else -v / UNITS_PER_POINT
        val left = (style.left ?: 0) / UNITS_PER_PIXEL
        return Paragraph(
            runs,
            when (style.align) {
                1 -> "center"
                2 -> "right"
                3, 4, 5, 6 -> "justify"
                else -> "left"
            },
            left,
            (style.indent ?: 0) / UNITS_PER_PIXEL - left,
            space(style.before),
            space(style.after),
            style.line?.takeIf { it != 100 && it != 0 }?.let { if (it > 0) Html.number(it / 100.0 * LINE) else "${css(-it / UNITS_PER_POINT)}pt" },
            bullet,
            if (bullet != null && style.ownBulletColor == true) sheet.colors.text(style.bulletColor) else null,
            size,
        )
    }

    private fun pieces(text: String, from: Int, until: Int, style: PptStyle, fields: Map<Int, String>, links: List<Marked>, out: MutableList<TextRun>) {
        var at = from
        var begin = from
        var link = links.firstOrNull { from in it.start until it.end }?.link
        fun flush() {
            if (at > begin) out += run(text.substring(begin, at), style, link)
            begin = at
        }
        while (at < until) {
            val here = links.firstOrNull { at in it.start until it.end }?.link
            if (here !== link) {
                flush()
                link = here
            }
            val field = fields[at]
            if (field != null || text[at] == BREAK) {
                flush()
                if (field == null) out += run("", style, link) else if (field.isNotEmpty()) out += run(field, style, link)
                at++
                begin = at
            } else at++
        }
        flush()
    }

    private fun size(style: PptStyle) = (style.size ?: DEFAULT_SIZE).coerceIn(1, 4000).toDouble()

    private fun run(text: String, s: PptStyle, link: Link?) = TextRun(
        text,
        lineBreak = text.isEmpty(),
        sizePt = size(s),
        bold = s.bold ?: false,
        italic = s.italic ?: false,
        underline = link != null || s.underline ?: false,
        color = if (link != null) sheet.colors.link else sheet.colors.text(s.color) ?: sheet.colors.text,
        font = context.font(s.font),
        baseline = (s.position ?: 0).toDouble(),
        link = link,
    )

    /** Lo stile di partenza di un livello: quello del suo tipo di testo, poi quello del corpo di cui è una variante, poi quello di tutti, che nelle forme comanda. */
    private fun level(type: Int, level: Int, ruler: List<Pair<Int?, Int?>>): PptStyle {
        val base = when (type) {
            5, 7, 8 -> 1
            6 -> 0
            else -> type
        }
        val styles = if (type == OTHER) listOfNotNull(context.commonStyles, sheet.style(type)) else listOfNotNull(sheet.style(type), if (base != type) sheet.style(base) else null, context.commonStyles)
        val normal = styles.foldRight(context.commonStyle) { s, under -> (s.getOrNull(level) ?: s.lastOrNull())?.over(under) ?: under }
        val (left, indent) = ruler.getOrNull(level) ?: return normal
        return PptStyle(left = left, indent = indent).over(normal)
    }

    /** I rientri dei livelli scritti accanto al testo. */
    private fun ruler(r: PptRecord): List<Pair<Int?, Int?>> {
        val input = PptInput(r)
        val mask = input.i32()
        fun has(bit: Int) = mask ushr bit and 1 == 1
        if (has(1)) input.u16()
        if (has(0)) input.u16()
        if (has(2)) input.skip(input.u16() * 4)
        return List(LEVELS) { i -> (if (has(3 + i)) input.u16().toShort().toInt() else null) to if (has(8 + i)) input.u16().toShort().toInt() else null }
    }

    /** Gli stili dei paragrafi e quelli dei pezzi, uno in fila all'altro; il testo ne conta uno in più, la sua fine. */
    private fun styles(r: PptRecord?, length: Int): Pair<List<Span>, List<Span>> {
        val blocks = ArrayList<Span>()
        val spans = ArrayList<Span>()
        if (r == null) return blocks to spans
        val input = PptInput(r)
        // se il record è tagliato restano gli stili letti fin lì
        try {
            var at = 0
            while (at <= length && input.left >= 4) {
                at += maxOf(1, input.i32())
                val level = input.u16().coerceIn(0, LEVELS - 1)
                blocks += Span(at, input.paragraph(), level)
            }
            at = 0
            while (at <= length && input.left >= 4) {
                at += maxOf(1, input.i32())
                spans += Span(at, input.character())
            }
        } catch (e: IndexOutOfBoundsException) {
            // niente da aggiungere
        }
        return blocks to spans
    }

    private fun links(records: List<PptRecord>): List<Marked> {
        val out = ArrayList<Marked>()
        var link: Link? = null
        for (r in records) {
            if (r.type == PptRecord.INTERACTIVE) link = if (r.instance == 0) context.link(r) else null
            else if (r.type == PptRecord.TEXT_RANGE) {
                link?.let { out += Marked(r.i32(0), r.i32(4), it) }
                link = null
            }
            if (out.size >= MAX_LINKS) break
        }
        return out
    }

    private fun field(r: PptRecord): String = when (r.type) {
        PptRecord.SLIDE_NUMBER -> context.number.toString()
        PptRecord.FOOTER_CHAR -> context.headers.footer
        PptRecord.HEADER_CHAR -> context.headers.header
        PptRecord.GENERIC_DATE -> context.headers.date
        else -> PptHeaders.today()
    }

    private fun wordArt(shape: PptShape): TextBody? {
        val text = shape.data(0xC0)?.let { String(it, Charsets.UTF_16LE).substringBefore('\u0000') }?.takeIf { it.isNotBlank() } ?: return null
        val size = ((shape[0xC3] ?: (36 shl 16)) / 65536.0).coerceIn(1.0, 4000.0)
        val font = shape.data(0xC5)?.let { String(it, Charsets.UTF_16LE).substringBefore('\u0000') }
        val color = (shape[0x181]?.let { sheet.colors.drawing(it) })?.css() ?: sheet.colors.text
        val bold = shape.flag(0xFF, 0x20, false)
        val italic = shape.flag(0xFF, 0x10, false)
        return TextBody(text.split('\r', '\n').filter { it.isNotEmpty() }.take(MAX_PARAGRAPHS).map { Paragraph(listOf(TextRun(it, sizePt = size, bold = bold, italic = italic, color = color, font = font)), "center", sizePt = size) }, Anchor.CENTER, wrap = false)
    }

    companion object {
        private const val OTHER = 4
        private const val LEVELS = 5
        private const val LINE = 1.2
        private const val DEFAULT_SIZE = 18
        private const val UNITS_PER_PIXEL = 6.0
        private const val UNITS_PER_POINT = 8.0
        private const val MAX_PARAGRAPHS = 20_000
        private const val MAX_LINKS = 2_000
        private const val BREAK = '\u000B'
        private val FIELDS = setOf(PptRecord.SLIDE_NUMBER, PptRecord.DATE_TIME, PptRecord.GENERIC_DATE, PptRecord.HEADER_CHAR, PptRecord.FOOTER_CHAR, PptRecord.RTF_DATE)
        private val SCHEMES = listOf(
            "alphaLcPeriod", "alphaUcPeriod", "arabicParenR", "arabicPeriod", "romanLcParenBoth", "romanLcParenR", "romanLcPeriod", "romanUcPeriod", "alphaLcParenBoth", "alphaLcParenR",
            "alphaUcParenBoth", "alphaUcParenR", "arabicParenBoth", "arabicPlain", "romanUcParenBoth", "romanUcParenR",
        )

        /** I caratteri di un testo così come sono nel file: `\r` chiude un paragrafo. */
        fun plain(records: List<PptRecord>): String = records.firstNotNullOfOrNull {
            when (it.type) {
                PptRecord.TEXT_CHARS -> String(it.bytes(0, it.size and 1.inv()), Charsets.UTF_16LE)
                PptRecord.TEXT_BYTES -> String(it.bytes(), Charsets.ISO_8859_1)
                else -> null
            }
        }.orEmpty()

        /** I record dentro un'aggiunta «___PPT9» (`5000`): quelle delle altre versioni non servono. */
        fun tagged(tags: PptRecord): List<PptRecord> = tags.children(PptRecord.TAG).filter { it.child(PptRecord.STRING)?.text() == "___PPT9" }.flatMap { it.child(PptRecord.TAG_DATA)?.inside(0).orEmpty() }

        /** I numeri degli elenchi, scritti a parte da PowerPoint 2000 in poi; quello che si legge male si salta. */
        fun numbers(r: PptRecord): List<Pair<Int, Int>?> {
            val input = PptInput(r)
            val out = ArrayList<Pair<Int, Int>?>()
            try {
                while (input.left >= 12) out += input.numbering()
            } catch (e: IndexOutOfBoundsException) {
                // restano quelli già letti
            }
            return out
        }
    }
}
