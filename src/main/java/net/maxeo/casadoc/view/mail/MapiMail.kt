package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import java.nio.charset.Charset
import java.time.Instant

/** Una proprietà lunga di un messaggio di Outlook: [type] è quello di MAPI ([TEXT], [OLD_TEXT], [BINARY]…). */
class MapiValue(val type: Int, val content: Content) {
    companion object {
        const val OLD_TEXT = 0x1e
        const val TEXT = 0x1f
        const val BINARY = 0x102
        const val OBJECT = 0x0d
    }
}

/** Le proprietà di un messaggio, di un destinatario o di un allegato, per numero: quelle corte in [fixed], le altre in [values]. */
class MapiProps(private val fixed: Map<Int, Long>, private val values: Map<Int, MapiValue>) {
    /** La codifica dei testi vecchi, che non sono Unicode. */
    var charset: Charset? = MailCharsets.ofCodePage((fixed[0x3ffd] ?: fixed[0x3fde] ?: 0).toInt())

    fun int(id: Int): Int? = fixed[id]?.toInt()

    /** Un istante, che Windows conta in decimi di microsecondo dal 1601. */
    fun time(id: Int): Instant? = fixed[id]?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it / 10_000_000 - 11_644_473_600, it % 10_000_000 * 100) }

    fun value(id: Int): MapiValue? = values[id]

    fun binary(id: Int): Content? = values[id]?.takeIf { it.type == MapiValue.BINARY }?.content

    fun text(id: Int): String = values[id]?.let { read(it, 1 shl 20).text.replace(SPACES, " ").trim() }.orEmpty()

    fun read(value: MapiValue, limit: Int, charset: Charset? = this.charset): BodyPart.Text {
        val bytes = value.content.head(limit + 1)
        return BodyPart.Text(MailCharsets.decode(bytes, if (value.type == MapiValue.TEXT) Charsets.UTF_16LE else charset).trimEnd('\u0000'), bytes.size > limit)
    }

    private companion object {
        val SPACES = Regex("[\\s\\u0000]+")
    }
}

/** Da un messaggio di Outlook a [Mail], che venga da un msg o da un winmail.dat. */
object MapiMail {
    private const val BODY = 0x1000
    private const val RTF = 0x1009
    private const val HTML = 0x1013
    private const val MAX_RTF = 16 shl 20

    fun build(props: MapiProps, recipients: List<MapiProps>, files: List<MailFile>): Mail {
        val headers = props.value(0x007d)?.let { value -> MimeHeaders.of(props.read(value, 1 shl 20).text.lines().map { it.toByteArray() }) }
        val name = props.text(0x0042).ifEmpty { props.text(0x0c1a) }
        // dentro un'azienda l'indirizzo può essere un nome interno di Exchange, che non serve a nessuno
        val address = listOf(0x5d02, 0x5d01, 0x0065, 0x0c1f).map(props::text).firstOrNull { '@' in it }
        val from = when {
            address != null -> listOf(Address(name, address))
            else -> headers?.addresses("From")?.ifEmpty { null } ?: if (name.isEmpty()) emptyList() else listOf(Address(name, ""))
        }
        val people = recipients.groupBy({ (it.int(0x0c15) ?: 1) and 0xf }) { Address(it.text(0x3001), listOf(0x39fe, 0x3003).map(it::text).firstOrNull { a -> '@' in a }.orEmpty()) }
        fun to(type: Int, shown: Int) = people[type]?.filter { it.name.isNotEmpty() || it.address.isNotEmpty() } ?: props.text(shown).split(';').filter { it.isNotBlank() }.map { Address(it.trim(), "") }
        return Mail(props.text(0x0037), from, to(1, 0x0e04), to(2, 0x0e03), to(3, 0x0e02), props.time(0x0039) ?: props.time(0x0e06) ?: headers?.date() ?: props.time(0x3007), listOfNotNull(body(props)), files)
    }

    private fun body(props: MapiProps): BodyPart? {
        props.value(HTML)?.takeIf { it.content.size > 0 }?.let { value ->
            return BodyPart(true) { props.read(value, Mail.MAX_BODY, MailCharsets.ofCodePage(props.int(0x3fde) ?: 0) ?: MailHtml.charset(value.content.head(4096)) ?: props.charset) }
        }
        val plain = props.value(BODY)?.takeIf { it.content.size > 0 }?.let { value -> BodyPart(false) { props.read(value, Mail.MAX_BODY) } }
        val rtf = props.binary(RTF)?.let { RtfBody.read(CompressedRtf.expand(it.head(MAX_RTF), MAX_RTF)) } ?: return plain
        return if (rtf.html || plain == null && rtf.text.isNotBlank()) BodyPart(rtf.html) { BodyPart.Text(rtf.text) } else plain
    }

    /** Un allegato dalle sue proprietà; [content] sono i suoi byte. */
    fun file(props: MapiProps, content: Content, fallback: String = ""): MailFile {
        val name = listOf(0x3707, 0x3704, 0x3001).map(props::text).firstOrNull { it.isNotEmpty() } ?: fallback
        val type = props.text(0x370e).lowercase()
        return MailFile(name.ifEmpty { MailReader.nameFor(tr(R.string.mail_file_attachment), type) }, type.ifEmpty { FileTypes.mimeOf(name).orEmpty() }, props.text(0x3712).trim('<', '>'), content)
    }
}
