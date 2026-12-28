package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Attachment
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

/** File con firma digitale (p7m): chi ha firmato, se la firma torna, e il documento che c'è dentro. */
object SignedReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = SignedPage(file, name, ZoneId.systemDefault())

    internal fun open(file: File, name: String, home: ZoneId): PageSource = open(file.content(), name, home)

    internal fun open(file: Content, name: String, home: ZoneId): PageSource = SignedPage(file, name, home)
}

private class SignedPage(file: Content, name: String, private val home: ZoneId) : PageSource() {
    // le buste, dalla più esterna; quelle dentro un'altra o in base64 si scrivono in un file di passaggio, o si tengono in memoria se sul disco non ci devono andare
    private val onDisk = file.leavesTraces
    private val open = ArrayList<SourceBytes>()
    private val temporary = ArrayList<File>()
    private val content: Envelope
    private val invoice: PageSource?
    private val page: CardPage

    init {
        try {
            if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
            val envelopes = arrayListOf(envelope(file))
            while (envelopes.size < MAX_NESTED && isEnvelope(envelopes.last().head(HEAD))) {
                val inner = aside(envelopes.last()::extract)
                envelopes += try {
                    envelope(inner)
                } catch (e: UnreadableException) {
                    // non era una busta: si dà com'è
                    break
                }
            }
            content = envelopes.last()
            val inner = innerName(name)
            invoice = invoice(inner)
            page = write(envelopes, inner)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override val info get() = page.info

    override fun html(part: Int) = page.html(part)

    override fun extract(index: Int, target: File) = if (index == 0 && content.hasContent) content.extract(target) else (invoice ?: throw UnreadableException(tr(R.string.common_attachment_unavailable))).extract(index - 1, target)

    override fun close() {
        open.forEach { it.close() }
        temporary.forEach { it.delete() }
    }

    private fun aside(write: (OutputStream) -> Unit): Content {
        if (onDisk) return WorkFiles.file("signed", "tmp").also(temporary::add).also { it.outputStream().buffered().use(write) }.content()
        val out = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) = if (size() + len > MAX_ASIDE) throw UnreadableException(tr(R.string.common_file_too_large_here)) else super.write(b, off, len)
        }
        out.buffered().use(write)
        return BytesContent("", out.toByteArray())
    }

    private fun envelope(file: Content): Envelope {
        val head = file.head(HEAD)
        val binary = if (head.isNotEmpty() && head[0] == 0x30.toByte() && !looksBase64(head)) file else aside { decode(file, it) }
        return Envelope(SourceBytes(binary).also(open::add))
    }

    // un file che comincia per «0» può essere tutt'e due: in base64 però ci sono solo certi caratteri
    private fun looksBase64(b: ByteArray) = b.isNotEmpty() && b.all { val c = it.toInt().toChar(); c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "+/=\r\n\t -" }

    private fun isEnvelope(b: ByteArray) = b.size > 20 && (b[0] == 0x30.toByte() && (2..12).any { shift -> shift + 11 < b.size && (0 until 11).all { b[shift + it] == SIGNED_OID[it] } } || looksBase64(b) && String(b, Charsets.ISO_8859_1).trimStart().let { it.startsWith("MI") || it.startsWith("-----BEGIN") })

    private fun decode(file: Content, target: OutputStream) = try {
        file.stream().buffered().use { input ->
            // le righe «-----BEGIN…» si saltano, il resto si decodifica man mano
            val source = object : java.io.InputStream() {
                private var skipping = false
                private var newLine = true
                override fun read(): Int {
                    while (true) {
                        val c = input.read()
                        if (c < 0) return c
                        if (newLine && c == '-'.code) skipping = true
                        newLine = c == '\n'.code || c == '\r'.code
                        if (newLine) skipping = false else if (!skipping) return c
                    }
                }
            }
            Base64.getMimeDecoder().wrap(source).copyTo(target)
        }
    } catch (e: IOException) {
        throw UnreadableException(tr(R.string.card_not_a_signature), e)
    }

    /** Il nome senza «.p7m», anche ripetuto; se poi non resta un'estensione la si capisce dal contenuto. */
    private fun innerName(name: String): String {
        var out = name
        while (out.endsWith(".p7m", true)) out = out.dropLast(4)
        out = out.ifBlank { tr(R.string.viewer_document) }
        if (EXTENSION.containsMatchIn(out)) return out
        val head = content.head(HEAD)
        return out + when {
            CasadocFormat.isPdf(head) -> ".pdf"
            CasadocFormat.sniffImage(head) != null -> "." + CasadocFormat.sniffImage(head)
            String(head, Charsets.ISO_8859_1).trimStart('\u00ef', '\u00bb', '\u00bf', ' ', '\r', '\n').startsWith("<?xml") -> ".xml"
            head.size > 1 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() -> ".zip"
            else -> ""
        }
    }

    private fun invoice(name: String): PageSource? {
        if (!content.hasContent || content.size > InvoiceReader.MAX_FILE || !InvoiceReader.matches(Cards.decode(content.head(InvoiceReader.HEAD)))) return null
        return try {
            InvoiceReader.open(aside(content::extract), name)
        } catch (e: UnreadableException) {
            null
        }
    }

    private fun write(envelopes: List<Envelope>, name: String): CardPage {
        val html = StringBuilder()
        html.append(if (content.hasContent) Cards.card(name, Formats.fineSize(content.size), Cards.open(0, name)) else Cards.card(name, "", "<p>${tr(R.string.card_only_signature)}</p>"))
        envelopes.forEachIndexed { i, e ->
            val signers = e.signers()
            if (envelopes.size > 1) html.append(Cards.heading(if (i == 0) tr(R.string.card_outer_signature) else if (i == envelopes.size - 1) tr(R.string.card_document_signature) else tr(R.string.card_signature_number, "${i + 1}"))) else html.append(Cards.heading(if (signers.size > 1) tr(R.string.card_signatures) else tr(R.string.card_signature)))
            for (s in signers) html.append(signer(s))
            if (signers.isEmpty()) html.append(Cards.card(tr(R.string.card_unsigned), tr(R.string.card_unsigned_detail), ""))
        }
        val attachments = if (content.hasContent) listOf(Attachment(name, content.size)) else emptyList()
        if (invoice == null) return CardPage(name, html.toString(), emptyList(), attachments)
        html.append(Cards.heading(tr(R.string.invoice_type_01))).append(shift(invoice.html(0)))
        return CardPage(name, html.toString(), invoice.info.warnings, attachments + invoice.info.attachments)
    }

    // gli allegati della fattura vengono dopo il documento firmato
    private fun shift(html: String) = html.replace(BUTTON) { "data-attachment=\"${it.groupValues[1].toInt() + 1}\"" }

    private fun signer(s: Signer): String {
        val badge = when (s.verdict) {
            Verdict.GOOD -> Cards.badge(tr(R.string.card_signature_good), "good")
            Verdict.CHANGED -> Cards.badge(tr(R.string.card_signature_changed), "bad")
            Verdict.BAD -> Cards.badge(tr(R.string.card_signature_bad), "bad")
            Verdict.UNKNOWN -> Cards.badge(tr(R.string.card_signature_unknown), "doubt")
        }
        val note = when (s.verdict) {
            Verdict.GOOD -> tr(R.string.card_signature_good_note)
            Verdict.CHANGED -> tr(R.string.card_signature_changed_note)
            Verdict.BAD -> tr(R.string.card_signature_bad_note)
            Verdict.UNKNOWN -> tr(R.string.card_signature_unknown_note)
        }
        // valido quando si è firmato, non oggi: un certificato dura pochi anni, la firma resta
        val moment = s.stamped ?: s.signed
        val outside = moment != null && s.from != null && s.to != null && (moment < s.from || moment > s.to)
        val rows = Cards.rows(
            tr(R.string.card_tax_code) to s.subject?.taxCode?.let(Html::text),
            tr(R.string.card_on_behalf_of) to s.subject?.organization?.takeIf { it != s.subject.name }?.let { Html.text(it + s.subject.company?.let { c -> " " + tr(R.string.card_company_vat, c) }.orEmpty()) },
            tr(R.string.card_certificate_by) to s.issuer?.let { i -> Html.text(listOf(i.organization, i.name).filter { it.isNotBlank() }.distinct().joinToString(" · ")) },
            tr(R.string.card_certificate_validity) to if (s.from == null || s.to == null) null else tr(R.string.card_from_to, Formats.writtenDate(local(s.from).toLocalDate()), Formats.writtenDate(local(s.to).toLocalDate())) + if (outside) "\n<b>${tr(R.string.card_signed_outside)}</b>" else "",
            tr(R.string.card_signed_on) to s.signed?.let { Formats.writtenMoment(local(it)) },
            tr(R.string.card_timestamp) to s.stamped?.let { Formats.writtenMoment(local(it)) },
        )
        return Cards.card(s.subject?.name?.ifBlank { null } ?: tr(R.string.card_signer_unknown), "", "$badge$rows<p class=\"subtitle\">$note</p>")
    }

    private fun local(t: Instant) = LocalDateTime.ofInstant(t, home)

    private companion object {
        const val HEAD = 64
        const val MAX_NESTED = 6
        const val MAX_ASIDE = 64 shl 20
        val EXTENSION = Regex("""\.[A-Za-z0-9]{1,5}$""")
        val BUTTON = Regex("data-attachment=\"(\\d+)\"")

        // l'identificatore di una busta firmata, com'è scritto nel file
        val SIGNED_OID = byteArrayOf(6, 9, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 1, 7, 2)
    }
}
