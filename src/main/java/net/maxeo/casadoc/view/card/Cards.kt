package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.readBytes
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Attachment
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDateTime
import java.time.Month

/** Una pagina di schede già scritta: [parts] sono titolo e HTML di ogni parte. */
internal open class CardPage(
    private val parts: List<Pair<String, String>>,
    warnings: List<String> = emptyList(),
    attachments: List<Attachment> = emptyList(),
) : PageSource() {
    constructor(title: String, html: String, warnings: List<String> = emptyList(), attachments: List<Attachment> = emptyList()) : this(listOf(title to html), warnings, attachments)

    override val info = PageInfo(Layout.FLOW, "card", parts.map { it.first }, warnings = warnings, attachments = attachments, script = true)

    override fun html(part: Int) = parts[part].second
}

/** I pezzi di HTML di cui sono fatte tutte le schede; l'aspetto è in card.css. I parametri `html` sono già HTML, gli altri testo. */
internal object Cards {
    /** Una scheda: titolo, sottotitolo e contenuto già in HTML. */
    fun card(title: String, subtitle: String, html: String, kind: String = ""): String = buildString {
        append("<article").append(if (kind.isEmpty()) "" else " class=\"$kind\"").append('>')
        if (title.isNotBlank()) append("<h2>").append(Html.text(title)).append("</h2>")
        if (subtitle.isNotBlank()) append("<p class=\"subtitle\">").append(Html.text(subtitle)).append("</p>")
        append(html).append("</article>")
    }

    /** Le righe «etichetta: valore»; quelle vuote si saltano. */
    fun rows(vararg rows: Pair<String, String?>): String = rows(rows.toList())

    fun rows(rows: List<Pair<String, String?>>): String {
        val full = rows.filter { !it.second.isNullOrBlank() }
        return if (full.isEmpty()) "" else full.joinToString("", "<dl>", "</dl>") { "<div><dt>${Html.text(it.first)}</dt><dd>${it.second}</dd></div>" }
    }

    /** Un testo lungo, coi suoi a capo e gli indirizzi web toccabili. */
    fun prose(s: String): String {
        val text = s.trim()
        val out = StringBuilder()
        var from = 0
        for (m in WEB.findAll(text)) {
            val address = m.value.trimEnd('.', ',', ';', ':', ')', ']', '!', '?', '\'')
            out.append(Html.text(text.substring(from, m.range.first))).append(link(address, address))
            from = m.range.first + address.length
        }
        return out.append(Html.text(text.substring(from))).toString()
    }

    fun long(s: String, max: Int = 20_000) = if (s.isBlank()) "" else "<div class=\"prose\">${prose(if (s.length > max) s.take(max) + "…" else s)}</div>"

    /** Un collegamento, o solo il testo se l'indirizzo non è di quelli che si aprono. */
    fun link(address: String, text: String): String = Html.link(address)?.let { "<a href=\"$it\">${Html.text(text)}</a>" } ?: Html.text(text)

    fun phone(number: String): String {
        val dial = number.filter { it.isDigit() && it.code < 128 || it == '+' || it == '*' || it == '#' }
        return if (dial.none { it.isDigit() }) Html.text(number) else link("tel:" + dial.replace("#", "%23"), number)
    }

    fun mail(address: String): String = if ('@' in address && address.none { it.isWhitespace() }) link("mailto:" + address.replace("%", "%25").replace("?", "%3F").replace("&", "%26"), address) else Html.text(address)

    fun map(query: String, text: String) = link(MAP + encode(query), text)

    fun map(latitude: Double, longitude: Double) = link("$MAP${degrees(latitude)},${degrees(longitude)}", tr(R.string.card_open_map))

    /** Una coordinata con sei decimali (una decina di centimetri), sempre col punto. */
    fun degrees(n: Double): String = BigDecimal(n).setScale(6, RoundingMode.HALF_UP).toPlainString()

    fun open(index: Int, name: String) = "<p><button data-attachment=\"$index\">${tr(R.string.card_open_named, Html.text(name))}</button></p>"

    fun badge(text: String, kind: String = "") = "<span class=\"badge $kind\">${Html.text(text)}</span>"

    /** Un titolo fra una scheda e l'altra. */
    fun heading(text: String) = "<h1>${Html.text(text)}</h1>"

    /** «martedì 3 marzo 2026, 10:30». */
    fun moment(t: LocalDateTime) = Formats.moment(Formats.fullDate(t.toLocalDate()), t)

    /** «3 marzo»; un giorno che in quel mese non c'è resta com'è scritto nel file. */
    fun day(day: Int, month: Int) = if (day <= Month.of(month).maxLength()) Formats.writtenDay(day, month) else "$day ${Formats.monthName(month)}"

    /** Un numero con [decimals] decimali; «—» se non ha senso mostrarlo. */
    fun number(n: Double, decimals: Int): String =
        if (n.isNaN() || n.isInfinite() || Math.abs(n) > 1e18) "—" else Formats.number(BigDecimal.valueOf(n).setScale(decimals, RoundingMode.HALF_UP))

    fun encode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    /** Il nome di un file senza l'estensione, per i titoli. */
    fun title(name: String) = name.substringBeforeLast('.').ifBlank { name }

    /** Il testo di un file che non dice in che caratteri è scritto: quelli del segno iniziale, UTF-8 o quelli di Windows. */
    fun decode(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xff.toByte() && b[1] == 0xfe.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 2 && b[0] == 0xfe.toByte() && b[1] == 0xff.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        else -> try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF")
        } catch (e: CharacterCodingException) {
            String(b, WINDOWS)
        }
    }

    fun charset(name: String?): Charset? = try {
        name?.trim()?.takeIf { it.isNotEmpty() }?.let(Charset::forName)
    } catch (e: IllegalArgumentException) {
        null
    }

    /** I byte di un file che si legge tutto insieme. */
    fun bytes(file: Content, max: Long): ByteArray {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        if (file.size > max) throw UnreadableException(tr(R.string.common_file_too_large_here))
        return file.readBytes()
    }

    /** Il testo dentro un pezzo di HTML, per le descrizioni scritte da altri programmi. */
    fun plain(s: String): String {
        if ('<' !in s && '&' !in s) return s.trim()
        val text = s.take(MAX_PLAIN).replace(HIDDEN, "").replace(BREAK, "\n").replace(TAG, "")
        return text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&").replace(BLANK, "\n\n").trim()
    }

    // più di quanto se ne mostra
    private const val MAX_PLAIN = 50_000
    private const val MAP = "https://www.google.com/maps/search/?api=1&query="
    private val WINDOWS = Charset.forName("windows-1252")
    private val WEB = Regex("""https?://[^\s<>"«»]+""", RegexOption.IGNORE_CASE)
    private val HIDDEN = Regex("""<(script|style)\b[^<>]*>.*?</\1\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BREAK = Regex("""<(br|/p|/div|/tr|/li|/h\d)\b[^<>]*>""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""<[^<>]*>""")
    private val BLANK = Regex("""\n\s*\n\s*""")
}
