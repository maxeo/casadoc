package net.maxeo.casadoc.hide

import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrWord

/** Che cosa si è trovato in una foto; [DRAWN] è un riquadro fatto a mano. */
enum class DataKind { PHONE, EMAIL, IBAN, CARD, TAX_CODE, FACE, DRAWN }

/** Un dato fra le scritte: le parole in cui sta, riga per riga. */
class DataWords(val kind: DataKind, val rows: List<List<OcrWord>>)

/**
 * Cerca telefoni, email, IBAN, carte e codici fiscali fra le scritte di una foto. Solo in memoria: quello che si legge non esce da qui, escono
 * i posti delle parole. Un dato può stare su più parole, e i più lunghi anche su più righe. IBAN, carte e codici fiscali valgono solo se torna
 * la loro cifra di controllo.
 */
object PersonalData {
    /** [rows] sono le righe dall'alto, già ricomposte ([net.maxeo.casadoc.ocr.OcrLayout.ordered]). */
    fun find(rows: List<OcrLine>): List<DataWords> {
        val lines = rows.map(::Row)
        val out = ArrayList<DataWords>()
        lines.forEach { emails(it, out) }
        // prima i più sicuri: le loro cifre non diventano un numero di telefono
        for (i in lines.indices) {
            spread(lines, i, 3, DataKind.IBAN, ::iban, out)
            spread(lines, i, 1, DataKind.TAX_CODE, ::taxCode, out)
            spread(lines, i, 4, DataKind.CARD, ::card, out)
        }
        lines.forEach { phones(it, out) }
        return out
    }

    /** Una riga come testo, con la parola da cui viene ogni lettera. */
    private class Row(line: OcrLine) {
        val text = StringBuilder()
        val from = ArrayList<OcrWord?>()
        val used = HashSet<Int>()

        init {
            line.words.forEachIndexed { i, w ->
                if (i > 0) {
                    text.append(' ')
                    from += null
                }
                for (c in w.text) {
                    text.append(plain(c))
                    from += w
                }
            }
        }

        fun words(range: IntRange) = range.mapNotNull { from[it] }.distinct()

        fun take(range: IntRange) {
            used += range
        }

        fun free(range: IntRange) = range.none { it in used }
    }

    /** Le cifre e i segni a larghezza piena, e i trattini tipografici, come quelli della tastiera. */
    private fun plain(c: Char): Char = when {
        c in '\uff01'..'\uff5e' -> c - 0xfee0
        c in "‐‑‒–—−" -> '-'
        c.isWhitespace() -> ' '
        c !in '0'..'9' && c.isDigit() -> '0' + Character.getNumericValue(c)
        else -> c
    }

    // ---------------------------------------------------------------- email

    // il riconoscimento lascia spesso uno spazio intorno alla chiocciola e al punto
    private val EMAIL = Regex("[\\p{L}\\p{N}_%+'-]+(?:\\. ?[\\p{L}\\p{N}_%+'-]+)*(?: ?@ ?|©)[\\p{L}\\p{N}][\\p{L}\\p{N}-]*(?:\\.[\\p{L}\\p{N}-]+| ?\\. ?[a-z]{2,}(?![\\p{L}\\p{N}]))+", RegexOption.IGNORE_CASE)

    // uno spezzato da uno spazio, o a cui manca la fine: la chiocciola fra due lettere basta
    private val BROKEN_EMAIL = Regex("[^ ]*[\\p{L}\\p{N}]@[\\p{L}\\p{N}](?:[^ ]*(?: [^ ]+){0,3}?(?: ?\\. ?[a-z]{2,}(?![\\p{L}\\p{N}]))+|[^ ]*)", RegexOption.IGNORE_CASE)
    // la chiocciola letta come uno zero o una maiuscola, in un indirizzo minuscolo
    private val HIDDEN_AT = Regex("(?<![^ :;,(<])[a-z][a-z0-9_%+-]*(?:\\.[a-z0-9_%+-]+)*(?:0(?=[a-z])|[OQ®])[a-z][a-z0-9-]*(?: [a-z0-9-]+)?(?:\\.[a-z0-9-]+)*(?:\\.| \\. )[a-z]{2,}(?![\\p{L}\\p{N}])")

    private fun emails(row: Row, out: MutableList<DataWords>) {
        for (look in listOf(EMAIL, BROKEN_EMAIL, HIDDEN_AT)) for (m in look.findAll(row.text)) {
            if (!row.free(m.range)) continue
            row.take(m.range)
            out += DataWords(DataKind.EMAIL, listOf(row.words(m.range)))
        }
    }

    // ---------------------------------------------------------------- codici con la cifra di controllo

    /** Un pezzo di lettere e cifre attaccate, nella riga [row]. */
    private class Token(val row: Int, val range: IntRange, val text: String)

    private fun tokens(row: Row, index: Int): List<Token> = Regex("[\\p{L}\\p{N}]+").findAll(row.text).map { Token(index, it.range, it.value.uppercase()) }.toList()

    /** Cerca un codice che comincia nella riga [at] e continua al più per [rows] righe: i pezzi si attaccano finché [test] non dice di sì. */
    private fun spread(lines: List<Row>, at: Int, rows: Int, kind: DataKind, test: (String) -> Boolean, out: MutableList<DataWords>) {
        val own = tokens(lines[at], at)
        val all = own + (at + 1 until minOf(lines.size, at + rows)).flatMap { tokens(lines[it], it) }
        var i = 0
        while (i < own.size) {
            val text = StringBuilder()
            var end = -1
            for (j in i until all.size) {
                if (!lines[all[j].row].free(all[j].range)) break
                text.append(all[j].text)
                if (text.length > LONGEST) break
                if (test(text.toString()) && grouped(all.subList(i, j + 1), kind)) end = j
            }
            if (end < 0) {
                i++
                continue
            }
            val parts = all.subList(i, end + 1).groupBy { it.row }
            out += DataWords(kind, parts.map { (row, t) ->
                val range = t.first().range.first..t.last().range.last
                lines[row].take(range)
                lines[row].words(range)
            })
            i = end + 1
        }
    }

    /** I numeri di una carta stanno a gruppi: orari e date in fila non ne fanno una, e quattro numeri qualunque di una tabella nemmeno. */
    private fun grouped(parts: List<Token>, kind: DataKind) = when {
        kind != DataKind.CARD -> true
        parts.first().row != parts.last().row -> parts.all { it.text.length == 4 }
        // una cifra per casella, come nei moduli
        else -> parts.any { it.text.length >= 4 } || parts.all { it.text.length == 1 }
    }

    private const val LONGEST = 34

    /** Le lettere che il riconoscimento scambia per cifre, e al contrario. */
    private fun digit(c: Char) = when (c) { 'O', 'Q', 'D' -> '0'; 'I', 'L' -> '1'; 'Z' -> '2'; 'S' -> '5'; 'G' -> '6'; 'B' -> '8'; else -> c }
    private fun letter(c: Char) = when (c) { '0' -> 'O'; '1' -> 'I'; '2' -> 'Z'; '5' -> 'S'; '6' -> 'G'; '8' -> 'B'; else -> c }

    /** Com'è, o con le cifre e le lettere scambiate rimesse a posto. */
    internal fun iban(text: String): Boolean {
        if (text.length !in 15..34) return false
        val country = text.substring(0, 2).map(::letter).joinToString("")
        if (IBAN_LENGTHS[country] != text.length) return false
        val head = country + text.substring(2, 4).map(::digit).joinToString("")
        val rest = text.substring(4)
        // in quasi tutta Europa dopo il controllo ci sono solo cifre; in Italia e a San Marino prima una lettera
        val digits = rest.map(::digit).joinToString("")
        val italian = if (rest.isEmpty()) rest else letter(rest[0]) + digits.substring(1)
        return listOf(rest, digits, italian).any { remainder(it + head) == 1 }
    }

    private fun remainder(text: String): Int = text.fold(0) { r, c ->
        when (c) {
            in '0'..'9' -> (r * 10 + (c - '0')) % 97
            in 'A'..'Z' -> (r * 100 + (c - 'A' + 10)) % 97
            else -> return -1
        }
    }

    internal fun taxCode(text: String): Boolean {
        if (text.length != 16) return false
        // sei lettere, due cifre, una lettera, due cifre, una lettera, tre cifre, una lettera; per gli omonimi una cifra può essere una lettera
        val fixed = CharArray(16) { i -> if (i in TAX_LETTERS) letter(text[i]) else if (text[i] in SAME_NAME) text[i] else digit(text[i]) }
        fun right(c: CharArray) = c.withIndex().all { (i, x) -> if (i in TAX_LETTERS) x in 'A'..'Z' else x in '0'..'9' || x in SAME_NAME } && c[8] in MONTHS &&
            alike(c[15], 'A' + (0..14).sumOf { i -> (c[i].let { if (it in 'A'..'Z') it - 'A' else it - '0' }).let { if (i % 2 == 0) ODD[it] else it } } % 26)
        if (right(fixed)) return true
        // S e L sono sia lettere degli omonimi sia cifre lette male
        return right(CharArray(16) { i -> if (i in TAX_LETTERS) letter(text[i]) else digit(text[i]) })
    }

    /** L'ultima lettera è quella giusta, o una che le somiglia: una U si legge spesso come uno zero. Il resto del codice ha già la forma giusta. */
    private fun alike(read: Char, right: Char) = read == right || LOOK_ALIKE.any { read in it && right in it }

    private val LOOK_ALIKE = listOf("OQDUC", "ILTJ", "UVY", "BSR", "GCQ", "ZE", "MNHW")
    private val TAX_LETTERS = setOf(0, 1, 2, 3, 4, 5, 8, 11, 15)
    private const val SAME_NAME = "LMNPQRSTUV"
    private const val MONTHS = "ABCDEHLMPRST"
    private val ODD = intArrayOf(1, 0, 5, 7, 9, 13, 15, 17, 19, 21, 2, 4, 18, 20, 11, 3, 6, 8, 12, 14, 16, 10, 22, 25, 24, 23)

    internal fun card(text: String): Boolean {
        if (text.length !in 14..19 || text.count { it in '0'..'9' } < text.length - 3) return false
        val n = text.map(::digit).joinToString("")
        if (n.any { it !in '0'..'9' } || n.toSet().size < 2) return false
        val (two, four) = n.take(2).toInt() to n.take(4).toInt()
        val known = when (n.length) {
            14 -> two == 36 || two == 38 || two == 39 || four in 3000..3059
            15 -> two == 34 || two == 37
            16 -> n[0] == '4' || two in 50..59 || four in 2221..2720 || four in 3528..3589 || two in 60..69
            else -> n[0] == '4' && n.length == 19 || two in 60..69
        }
        return known && n.reversed().withIndex().sumOf { (i, c) -> (c - '0').let { if (i % 2 == 0) it else if (it > 4) it * 2 - 9 else it * 2 } } % 10 == 0
    }

    // ---------------------------------------------------------------- telefoni

    private val RUN = Regex("(?:\\+ ?|\\()?[0-9][0-9OoIl|]*(?:[ ().\\-/·]{1,4}[0-9][0-9OoIl|]*)*")
    // un numero francese scritto coi punti comincia come una data: vale solo se finisce lì
    private val DATE = Regex("(?<![0-9])(?<![0-9][./-])(?:[0-3]?[0-9]([./-])[01]?[0-9]\\1(?:[0-9]{4}|[0-9]{2})|[12][0-9]{3}([./-])[01]?[0-9]\\2[0-3]?[0-9])(?![./-]?[0-9])")
    private val HOURS = Regex("(?<![0-9.])[0-2]?[0-9]\\.[0-5][0-9] ?[-/ ] ?[0-2]?[0-9]\\.[0-5][0-9](?!\\.?[0-9])|[0-9]{1,2}(?::[0-9]{2})+")
    // il numero di un libro: dentro ci sono pezzi che da soli sembrano un telefono
    private val BOOK = Regex("(?<![0-9])97[89](?:[ -]?[0-9]){10}(?![0-9])")
    private val NOT_PHONE = Regex("(?<!\\p{L})(?:iva|p\\. ?i\\.|vat|partita|c\\. ?f\\.|fiscale|isbn|ean|protocollo|prot\\.?|ordine|order|fattura|invoice|matricola|cap|€|eur|\\$|£)[ .:nN°#]*$", RegexOption.IGNORE_CASE)
    private val PHONE_WORD = Regex("(?<!\\p{L})(?:t|ph|tel|tél|telefono|telefon|teléfono|telefone|téléphone|cell|cellulare|cel|mob|mobile|móvil|celular|handy|portable|phone|fax|whatsapp|call|sms|電話|电话|手机|전화|携帯)[ .:°nN]*$", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("^(?:,[0-9]| ?(?:€|eur|\\$|£|%|kg|km|mm|cm))", RegexOption.IGNORE_CASE)

    private class Part(val range: IntRange, val digits: String)

    private fun phones(row: Row, out: MutableList<DataWords>) {
        val text = row.text.toString()
        val moments = (DATE.findAll(text) + HOURS.findAll(text) + BOOK.findAll(text)).map { it.range }.toList()
        for (m in RUN.findAll(text)) {
            val from = m.range.first
            val parts = Regex("[0-9OoIl|]+").findAll(m.value).map { p -> Part(from + p.range.first..from + p.range.last, p.value.map { if (it in "Oo") '0' else if (it in "Il|") '1' else it }.joinToString("")) }.toList()
            // un numero non passa sopra una data, un orario o un libro; e un pezzo attaccato a una parola fa parte di un codice
            val apart = parts.map { p -> moments.any { it.first <= p.range.last && p.range.first <= it.last } || text.getOrNull(p.range.first - 1).glued(",_#") || text.getOrNull(p.range.last + 1).glued("_") }
            var i = 0
            while (i < parts.size) {
                val last = (i..parts.lastIndex).firstOrNull { apart[it] } ?: parts.size
                val end = (last - 1 downTo i).firstOrNull { j -> phone(row, text, parts.subList(i, j + 1)) }
                if (end == null) {
                    i++
                    continue
                }
                // col più o la parentesi davanti
                var start = parts[i].range.first
                while (start > from && text[start - 1] in "+( ") start--
                val range = start..parts[end].range.last
                row.take(range)
                out += DataWords(DataKind.PHONE, listOf(row.words(range)))
                i = end + 1
            }
        }
    }

    private fun Char?.glued(more: String) = this != null && (isLetterOrDigit() || this in more)

    private fun phone(row: Row, text: String, parts: List<Part>): Boolean {
        val range = parts.first().range.first..parts.last().range.last
        if (!row.free(range)) return false
        val n = parts.joinToString("") { it.digits }
        val written = text.substring(range)
        val before = text.substring(0, range.first).trimEnd('+', '(', ' ')
        val plus = text.substring(before.length, range.first).contains('+') && !(before.lastOrNull()?.isDigit() ?: false)
        if (n.length !in 6..15 || n.toSet().size == 1) return false
        if (plus) return n.length >= 8
        if (PHONE_WORD.containsMatchIn(before)) return true
        if (NOT_PHONE.containsMatchIn(before) || AMOUNT.containsMatchIn(text.substring(range.last + 1))) return false
        val sizes = parts.map { it.digits.length }
        // 350.000.000 è una cifra tonda
        if ('.' in written && sizes.all { it == 3 } && n.endsWith("000")) return false
        return when {
            n.startsWith("00") -> n.length in 10..15
            // fissi italiani e quasi tutti i numeri europei e asiatici scritti col loro zero
            n[0] == '0' -> n.length in 8..11
            // cellulari italiani
            n[0] == '3' && n.length in 9..10 && parts[0].digits.length >= 3 -> true
            n.startsWith("800") && n.length in 8..9 -> true
            // cellulari cinesi
            n[0] == '1' && n[1] in '3'..'9' && n.length == 11 -> parts.size == 1 || sizes == listOf(3, 4, 4)
            // Stati Uniti e Canada, Brasile, Spagna e Portogallo: solo scritti a gruppi, se no è un numero qualunque
            sizes == listOf(3, 3, 4) -> n[0] in '2'..'9' && n[3] in '2'..'9'
            sizes == listOf(1, 3, 3, 4) -> n[0] == '1' && n[1] in '2'..'9'
            sizes == listOf(2, 5, 4) || sizes == listOf(2, 4, 4) -> text.getOrNull(range.first - 1) == '('
            sizes == listOf(3, 2, 2, 2) || sizes == listOf(3, 3, 3) -> n[0] in "6789"
            else -> false
        }
    }

    /** Quanto è lungo un IBAN in ogni paese. */
    private val IBAN_LENGTHS = ("AD24 AE23 AL28 AT20 AZ28 BA20 BE16 BG22 BH22 BI27 BR29 BY28 CH21 CR22 CY28 CZ24 DE22 DJ27 DK18 DO28 EE20 EG29 ES24 FI18 FK18 FO18 FR27 GB22 GE22 GI23 GL18 GR27 GT28 HR21 " +
        "HU28 IE22 IL23 IQ23 IS26 IT27 JO30 KW30 KZ20 LB28 LC32 LI21 LT20 LU20 LV21 LY25 MC27 MD24 ME22 MK19 MN20 MR27 MT31 MU30 NI28 NL18 NO15 OM23 PK24 PL28 PS29 PT25 QA29 RO24 RS22 RU33 SA24 SC31 SD18 SE24 " +
        "SI19 SK24 SM27 SO23 ST25 SV28 TL23 TN24 TR26 UA29 VA22 VG24 XK20 YE30").split(' ').associate { it.take(2) to it.drop(2).toInt() }
}
