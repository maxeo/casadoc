package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import java.io.File

/** Da un'email scritta come viaggia (eml) a [Mail]: sceglie fra le sue parti il corpo e gli allegati. */
class MimeMail private constructor(private val file: Source, private val unescape: Boolean) {
    private val body = ArrayList<BodyPart>()
    private val files = ArrayList<MailFile>()

    private fun collect(part: MimePart) {
        val children = part.parts
        when {
            children.isEmpty() -> leaf(part)
            part.type == "multipart/alternative" -> {
                // lo stesso testo in più modi: vince la pagina web, poi il testo; un invito o altro resta come allegato
                val chosen = children.lastOrNull { it.offers("text/html") } ?: children.firstOrNull { it.offers("text/plain") }
                for (child in children) if (child === chosen || !child.type.startsWith("text/") && !child.type.startsWith("multipart/") || child.type == "text/calendar") collect(child)
            }
            part.type == "multipart/related" -> {
                val start = part.params["start"].orEmpty().trim('<', '>')
                val main = children.firstOrNull { start.isNotEmpty() && it.id == start } ?: children.first()
                collect(main)
                for (child in children) if (child !== main) collect(child)
            }
            else -> children.forEach(::collect)
        }
    }

    private fun MimePart.offers(wanted: String): Boolean = if (parts.isEmpty()) type == wanted && disposition.value != "attachment" else parts.any { it.offers(wanted) }

    private fun leaf(part: MimePart) {
        val name = part.disposition.params["filename"] ?: part.params["name"] ?: ""
        val content = part.content(file)
        val html = part.type == "text/html"
        if ((html || part.type == "text/plain") && part.disposition.value != "attachment" && (name.isEmpty() || body.isEmpty())) {
            // una parte vuota non è un corpo: capita quando c'è solo l'allegato
            if (part.end > part.start) body += BodyPart(html, part.params["format"].equals("flowed", ignoreCase = true)) { read(content, part, html) }
        } else if (part.end > part.start || name.isNotEmpty()) files += MailFile(name.ifBlank { defaultName(part) }, part.type, part.id, content)
    }

    private fun read(content: Content, part: MimePart, html: Boolean): BodyPart.Text {
        val bytes = content.head(Mail.MAX_BODY + 1)
        val charset = MailCharsets.find(part.params["charset"].orEmpty()) ?: if (html) MailHtml.charset(bytes) else null
        val text = MailCharsets.decode(bytes, charset)
        // negli archivi mbox una riga che comincia con «From » ha davanti un segno in più
        return BodyPart.Text(if (unescape) text.replace(ESCAPED, "$1") else text, bytes.size > Mail.MAX_BODY)
    }

    private fun defaultName(part: MimePart): String = when (part.type) {
        "message/rfc822" -> {
            // l'email allegata si chiama come il suo oggetto
            val lines = ArrayList<ByteArray>()
            LineScanner(file, part.start, part.end).use { while (lines.size < 500 && it.read() && !it.isBlank) lines += it.bytes }
            MimeHeaders.of(lines).text("Subject").ifEmpty { tr(R.string.mail_file_email) }.take(80) + ".eml"
        }
        "text/calendar" -> tr(R.string.mail_file_invitation) + ".ics"
        "message/delivery-status" -> tr(R.string.mail_file_delivery) + ".txt"
        "text/rfc822-headers" -> tr(R.string.mail_file_headers) + ".txt"
        else -> MailReader.nameFor(tr(R.string.mail_file_attachment), part.type)
    }

    companion object {
        private val ESCAPED = Regex("(?m)^>(>*From )")
        private val KNOWN = listOf("From", "To", "Subject", "Date", "Received", "Content-Type", "MIME-Version", "Message-ID", "Return-Path")

        /** L'email che sta fra [start] e [end]; null se lì non c'è un'email. */
        fun read(file: File, start: Long, end: Long, mbox: Boolean = false): Mail? = read(file.content(), start, end, mbox)

        fun read(file: Source, start: Long, end: Long, mbox: Boolean = false): Mail? {
            val root = MimeParser.parse(file, start, end)
            val headers = root.headers
            if (KNOWN.none(headers::has)) return null
            val found = MimeMail(file, mbox).apply { collect(root) }
            return Mail(headers.text("Subject"), headers.addresses("From").ifEmpty { headers.addresses("Sender") }, headers.addresses("To"), headers.addresses("Cc"), headers.addresses("Bcc"), headers.date(), found.body, found.files)
        }
    }
}
