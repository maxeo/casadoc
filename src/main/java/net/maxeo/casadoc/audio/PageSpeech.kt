package net.maxeo.casadoc.audio

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.book.Markup
import net.maxeo.casadoc.view.book.Tag

/**
 * Da una parte di pagina, l'HTML scritto dai lettori (view/), ai paragrafi da ascoltare. Quello che non si dice in mezzo al discorso
 * (note, testo citato di un'email) va in fondo, muto; quello che non si vede, i pulsanti e gli avvisi dell'app si saltano.
 *
 * [frame] dà il contenuto di una cornice, come il corpo di un'email; [foreign] se questo è già il contenuto di una. Con [whole] il testo
 * serve a cercarci: restano anche indirizzi e destinatari delle email, e le intestazioni delle pagine.
 */
class PageSpeech private constructor(html: String, private val page: Int, private val foreign: Boolean, private val whole: Boolean, private val frame: (String) -> String?) : Markup.Handler {
    private class Open(val name: String) {
        var skip = false
        var aside = false
        var silent = false

        /** Gli a capo del testo contano. */
        var lines = false
        var linked = false

        /** Un blocco di righe di un testo, e una sua riga: ogni blocco continua quello prima. */
        var code = false
        var row = false
        var sender = false

        /** Le celle della riga: ognuna i suoi paragrafi. */
        var cells: ArrayList<ArrayList<Paragraph>>? = null

        /** Da che punto di [text] comincia, se alla chiusura va guardato; -1 altrimenti. */
        var from = -1
        var mark = false

        /** Il numero della prossima voce; [letters] se sono lettere. */
        var next = 0
        var letters = false
    }

    private val out = ArrayList<Paragraph>()
    private val asides = ArrayList<Paragraph>()
    private val stack = arrayListOf(Open(""))
    private val text = StringBuilder()

    // il numero di una voce d'elenco, che aspetta il suo testo
    private var marker = ""
    private var language: String? = null

    // un'email di Outlook non chiude il testo citato in un elemento suo: comincia, e va fino in fondo
    private var quoted = false

    // un numerino in alto è il richiamo di una nota solo se ci sono delle note
    private val notes = "sky-docx-notes" in html

    init {
        Markup.read(html, this)
        while (stack.size > 1) pop()
        flush()
    }

    // ---------------------------------------------------------------- elementi

    override fun open(tag: Tag) {
        val name = tag.name
        when (name) {
            "br" -> return breakLine()
            "hr" -> return flush()
            "iframe" -> return framed(tag)
            "p" -> if (stack.last().name == "p") pop()
            "li" -> closeInside(ITEM, LISTS)
            "dt", "dd" -> closeInside(TERMS, LISTS)
            "td", "th" -> closeInside(CELLS, ROWS)
            "tr" -> closeInside(ROW, TABLE)
            "body" -> closeInside(HEAD, NOTHING)
        }
        val block = name in BLOCKS
        val classes = tag["class"].orEmpty().split(' ', '\n', '\t')
        val code = !foreign && name == "pre" && "code" in classes
        if (block && !code) flush()
        if (language == null && text.isBlank() && out.isEmpty()) language = tag["lang"]?.takeIf { it.isNotBlank() }
        if (tag.empty || name in VOID || stack.size >= MAX_DEPTH) return
        val above = stack.last()
        val e = Open(name)
        e.skip = above.skip && !(name == "b" && above.name == "summary" && !foreign) || name in SKIPPED || hidden(tag) || (if (foreign) "casadoc-note" in classes else classes.any { it in OWN && !(whole && it in EDGES) })
        e.silent = above.silent || !foreign && "box" in classes
        e.lines = above.lines || name == "pre" || foreign && "text" in classes
        e.linked = above.linked || name == "a"
        e.code = code
        e.row = above.code && name == "span"
        e.sender = !foreign && "who" in classes
        // chi ha scritto l'email ripiega gli altri destinatari, il testo citato, e per un archivio ogni email
        if (name == "summary" && (!foreign || above.aside)) e.skip = true
        e.aside = above.aside || quoted || aside(tag, classes, above)
        if (e.aside && !above.aside) introduction()
        when {
            name == "tr" -> e.cells = ArrayList()
            name in CELLS -> stack.lastOrNull { it.cells != null }?.cells?.add(ArrayList())
            name == "ol" -> {
                e.next = tag["start"]?.trim()?.toIntOrNull() ?: 1
                e.letters = tag["type"].equals("a", true)
            }
            name == "li" && !e.skip -> marker = number(above, tag)
            "sky-docx-marker" in classes || "sky-pptx-bullet" in classes -> {
                e.from = text.length
                e.mark = true
            }
            name == "sup" || name == "a" || "vertical-align:super" in tag["style"].orEmpty() -> e.from = text.length
            "sky-docx-tab" in classes -> text.append(' ')
            "sky-docx-pagebreak" in classes || "sky-docx-colbreak" in classes -> flush()
        }
        stack += e
    }

    override fun close(name: String, start: Int) {
        val at = stack.indexOfLast { it.name == name }
        if (at < 1) return
        while (stack.size > at) pop()
    }

    private fun pop() {
        val e = stack.last()
        if (e.from >= 0) closeMark(e)
        if (e.row) text.append('\n')
        if (e.name in BLOCKS && !e.code) flush()
        stack.removeAt(stack.lastIndex)
        e.cells?.let(::row)
    }

    private fun closeInside(names: Set<String>, barriers: Set<String>) {
        for (i in stack.indices.reversed()) {
            if (stack[i].name in names) {
                while (stack.size > i) pop()
                return
            }
            if (stack[i].name in barriers) return
        }
    }

    private fun hidden(tag: Tag) = tag["hidden"] != null || tag["aria-hidden"] == "true" || tag["style"]?.let(HIDDEN::containsMatchIn) == true

    private fun aside(tag: Tag, classes: List<String>, above: Open): Boolean {
        if (!foreign) return "sky-docx-notes" in classes || "note-text" in classes
        if (tag["id"] in REPLIES || tag.name == "div" && tag["style"]?.let(OUTLOOK::containsMatchIn) == true) quoted = true
        return quoted || classes.any(QUOTES::contains) || tag.name == "blockquote" && tag["type"] == "cite" || tag.name == "details" && above.lines
    }

    // «Il giorno… ha scritto:» presenta il testo citato, e va con lui
    private fun introduction() {
        flush()
        val last = out.lastOrNull() ?: return
        if (last.text.length < 300 && INTRODUCTION.containsMatchIn(last.text)) asides += Paragraph(page, out.removeAt(out.lastIndex).text, true)
    }

    private fun number(list: Open, tag: Tag): String {
        if (list.name != "ol") return ""
        val n = tag["value"]?.trim()?.toIntOrNull() ?: list.next
        list.next = n + 1
        return if (!list.letters) "$n. " else if (n in 1..26) "${'a' + n - 1}) " else ""
    }

    /** Un pallino non si dice, il numero di una voce sì; il richiamo di una nota no. */
    private fun closeMark(e: Open) {
        if (e.from > text.length) return
        val said = text.substring(e.from).trim()
        if (e.mark) {
            if (said.none(Char::isLetterOrDigit)) text.setLength(e.from) else text.append(' ')
            return
        }
        if (e.aside) return
        val note = if (e.name == "a") BRACKETED.matches(said)
        else REFERENCE.matches(said) && (e.linked || lastLink == e.from || notes && !UNIT.containsMatchIn(text.substring(maxOf(0, e.from - 4), e.from)))
        if (note) text.setLength(e.from)
        if (e.name == "a") lastLink = e.from
    }

    // dove cominciava l'ultimo collegamento: il richiamo può stare dentro o attorno al suo numerino
    private var lastLink = -1

    // ---------------------------------------------------------------- testo

    override fun text(s: String) {
        val e = stack.last()
        if (e.skip) return
        for (c in s) when {
            c in INVISIBLE -> Unit
            c == '\n' && e.lines -> text.append('\n')
            c.isWhitespace() || c == '\u00a0' -> if (text.isNotEmpty() && !text.last().isWhitespace()) text.append(' ')
            else -> text.append(c)
        }
    }

    private fun breakLine() {
        if (!stack.last().skip) text.append('\n')
    }

    private fun flush() {
        lastLink = -1
        if (text.isBlank()) return text.setLength(0)
        val e = stack.last()
        val whole = text.trim().toString()
        text.setLength(0)
        val paragraphs = if ('\n' in whole) SpokenText.lines(whole.split('\n')) else SpokenText.pieces(whole)
        for (p in paragraphs) add(marker + p, e).also { marker = "" }
    }

    private fun add(s: String, e: Open) {
        var said = s
        if (!whole && stack.any { it.sender }) {
            val from = FROM
            if (!said.startsWith(from)) return
            said = tr(R.string.audio_spoken_from, said.removePrefix(from).substringBefore('<').trim().ifEmpty { said.removePrefix(from).trim(' ', '<', '>') })
        }
        val paragraph = Paragraph(page, said, e.silent || e.aside || said.none(Char::isLetterOrDigit))
        if (e.aside) asides += paragraph else (stack.lastOrNull { it.cells != null }?.cells?.lastOrNull() ?: out) += paragraph
    }

    /** Le celle corte di una riga si dicono insieme, con una pausa; quelle che impaginano un testo ognuna per conto suo. */
    private fun row(cells: List<List<Paragraph>>) {
        val into = stack.lastOrNull { it.cells != null }?.cells?.lastOrNull() ?: out
        val full = cells.filter { it.isNotEmpty() }
        if (full.any { it.size > 1 || it[0].text.length > SHORT || it[0].silent && it[0].text.any(Char::isLetterOrDigit) }) return full.forEach(into::addAll)
        val said = StringBuilder()
        for (cell in full) {
            if (said.isNotEmpty()) said.append(if (said.last() in ".,;:!?") " " else "; ")
            said.append(cell[0].text)
        }
        if (said.isNotEmpty()) SpokenText.pieces(said.toString()).mapTo(into) { Paragraph(page, it, it.none(Char::isLetterOrDigit)) }
    }

    private fun framed(tag: Tag) {
        flush()
        if (foreign || stack.last().skip) return
        val inside = PageSpeech(frame(tag["src"].orEmpty()) ?: return, page, true, whole, frame)
        // un'email inoltrata può essere tutta testo citato
        if (inside.out.all { it.silent }) out += inside.asides.map { Paragraph(page, it.text, it.text.none(Char::isLetterOrDigit)) } else {
            out += inside.out
            asides += inside.asides
        }
        if (language == null) language = inside.language
    }

    /** I paragrafi di una parte e la lingua che dichiara. */
    class Spoken(val paragraphs: List<Paragraph>, val language: String?)

    companion object {
        private const val MAX_DEPTH = 400
        private const val SHORT = 160

        // come lo scrive MailPage; lo spazio fisso del francese qui è già diventato uno spazio
        private val FROM get() = tr(R.string.mail_from).replace('\u00a0', ' ') + " "

        private fun words(s: String) = s.split(' ').toSet()
        private val NOTHING = emptySet<String>()
        private val BLOCKS = words("p div h1 h2 h3 h4 h5 h6 ul ol li dl dt dd table caption thead tbody tfoot tr td th blockquote pre section article main header footer figure figcaption aside address body form fieldset center details summary nav")
        private val VOID = words("img input meta link col area base embed source track wbr param")
        private val SKIPPED = words("script style head title svg button nav select textarea noscript template object audio video canvas rt rp colgroup")
        private val ITEM = setOf("li")
        private val TERMS = setOf("dt", "dd")
        private val LISTS = setOf("ul", "ol", "dl")
        private val CELLS = setOf("td", "th")
        private val ROW = setOf("tr")
        private val ROWS = setOf("tr", "table")
        private val TABLE = setOf("table")
        private val HEAD = setOf("head")

        /** Quello che le pagine dell'app aggiungono al testo, e che al file non appartiene o si ripete a ogni pagina. */
        private val OWN = words("note warning hidden missing media notes noteref sky-pptx-missing sky-pptx-chart sky-docx-header sky-docx-footer sky-docx-placeholder")

        private val EDGES = words("sky-docx-header sky-docx-footer")

        // come i programmi di posta segnano il testo a cui si risponde
        private val QUOTES = words("gmail_quote gmail_quote_container gmail_attr moz-cite-prefix yahoo_quoted")
        private val REPLIES = words("divRplyFwdMsg appendonsend")
        private val OUTLOOK = Regex("border:\\s*none;\\s*border-top:\\s*solid #(E1E1E1|B5C4DF) 1\\.0pt", RegexOption.IGNORE_CASE)
        private val INTRODUCTION = Regex("(ha scritto|wrote|a écrit|schrieb.{0,80}|escribió)\\s*:?$", RegexOption.IGNORE_CASE)

        private val HIDDEN = Regex("(display\\s*:\\s*none|visibility\\s*:\\s*hidden|mso-hide\\s*:\\s*all)", RegexOption.IGNORE_CASE)
        private val REFERENCE = Regex("[\\[(]?(\\d{1,3}|[ivxl]{1,6}|[*†‡§]+)[])]?")
        private val BRACKETED = Regex("\\[(\\d{1,3}|[*†‡§]+)]")

        // «25 m²» non richiama una nota
        private val UNIT = Regex("(^|[\\d\\s])([kcdm]?m|s|x)$")

        // riempitivi che alcune email mettono dopo l'oggetto, e trattini che si vedono solo a fine riga
        private const val INVISIBLE = "\u00ad\u034f\u200b\u200c\u200e\u200f\u2060\ufeff"

        fun read(html: String, page: Int = 0, whole: Boolean = false, frame: (String) -> String? = { null }): Spoken =
            PageSpeech(html, page, false, whole, frame).let { Spoken(it.out + it.asides, it.language) }
    }
}
