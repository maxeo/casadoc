package net.maxeo.casadoc.view.mail

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Extraction
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Attachment
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * La pagina di una o più email: intestazione e allegati, col corpo in una cornice (`res/body-N.html`) che si legge quando serve.
 * [owner] è quello che va chiuso alla fine.
 */
class MailPage(private val mails: List<Mail>, warnings: List<String> = emptyList(), private val owner: Closeable? = null) : PageSource() {
    private val files = mails.flatMap { it.attachments }

    // il numero del primo allegato di ogni email
    private val firstFile = mails.runningFold(0) { n, mail -> n + mail.attachments.size }

    override val info = PageInfo(Layout.FLOW, "mail", mails.map(::title), warnings = warnings, attachments = files.map { Attachment(it.name, it.content.size) })

    override fun html(part: Int): String {
        val mail = mails[part]
        if (mails.size == 1) return header(mail, 0, title = true) + body(mail, 0)
        // un archivio: un elenco di email da aprire
        return "<details class=\"entry\"><summary><b>${Html.text(title(mail))}</b><span>${Html.text(mail.from.joinToString { it.name.ifEmpty { it.address } })}</span>" +
            "<span>${mail.date?.let(::dateText).orEmpty()}</span></summary>${header(mail, part, title = false)}${body(mail, part)}</details>"
    }

    private fun title(mail: Mail) = mail.subject.ifEmpty { tr(R.string.mail_no_subject) }

    private fun header(mail: Mail, index: Int, title: Boolean) = buildString {
        append("<header>")
        // un winmail.dat ha solo il corpo e gli allegati: il resto stava nell'email che lo portava
        if (title && (mail.subject.isNotEmpty() || mail.from.isNotEmpty())) append("<h1>").append(Html.text(title(mail))).append("</h1>")
        people(R.string.mail_from, mail.from)
        people(R.string.mail_to, mail.to)
        people(R.string.mail_cc, mail.cc)
        people(R.string.mail_bcc, mail.bcc)
        // nell'elenco di un archivio la data c'è già sopra
        if (title) mail.date?.let { append("<div class=\"who\">").append(dateText(it)).append("</div>") }
        for (x in mail.from) impostor(x)?.let {
            append("<p class=\"alert\">").append(tr(R.string.mail_impostor, Html.text(it), Html.text(x.address))).append("</p>")
        }
        mail.attachments.forEachIndexed { i, file ->
            append("<button data-attachment=\"").append(firstFile[index] + i).append("\"><span>").append(Html.text(file.name)).append("</span><small>").append(sizeText(file.content.size)).append("</small></button>")
        }
        append("</header>")
    }

    private fun StringBuilder.people(@StringRes label: Int, people: List<Address>) {
        if (people.isEmpty()) return
        val names = people.map { Html.text(it.toString()) }
        append("<div class=\"who\">")
        if (names.size <= MAX_PEOPLE + 1) append(tr(label)).append(' ').append(names.joinToString())
        else append("<details><summary>").append(tr(label)).append(' ').append(trCount(R.plurals.mail_more_people, names.size - MAX_PEOPLE, names.take(MAX_PEOPLE).joinToString(), names.size - MAX_PEOPLE)).append("</summary>").append(names.drop(MAX_PEOPLE).joinToString()).append("</details>")
        append("</div>")
    }

    private fun body(mail: Mail, index: Int) = when {
        mail.body.isEmpty() -> "<p class=\"note\">${if (mail.attachments.isEmpty()) tr(R.string.mail_empty) else tr(R.string.mail_only_attachments)}</p>"
        else -> "<iframe data-foreign loading=\"lazy\" title=\"${tr(R.string.mail_body)}\" sandbox=\"allow-same-origin allow-top-navigation-by-user-activation\" src=\"res/body-$index.html\"></iframe>"
    }

    override fun resource(name: String): PageResource? {
        val numbers = name.substringAfter('-').substringBefore('.').split('-').map { it.toIntOrNull() ?: return null }
        val mail = mails.getOrNull(numbers[0]) ?: return null
        if (name.startsWith("body-")) return PageResource("text/html", document(mail, numbers[0]).toByteArray())
        val image = mail.images.getOrNull(numbers.getOrNull(1) ?: return null) ?: return null
        return PageResource(image.type.takeIf { IMAGE.matches(it) } ?: "image/png", image.content.head(MAX_IMAGE))
    }

    private fun document(mail: Mail, index: Int): String {
        val notes = LinkedHashSet<String>()
        val body = StringBuilder()
        for (part in mail.body) try {
            val read = part.read()
            if (read.cut) notes += tr(R.string.mail_too_long)
            if (part.html) {
                val clean = MailHtml.clean(read.text) { id -> mail.images.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { "img-$index-$it" } }
                if (clean.blocked) notes += tr(R.string.mail_remote_images)
                body.append(clean.html)
            } else body.append(MailText.html(read.text, part.flowed))
        } catch (e: Exception) {
            if (e !is IOException && e !is UnreadableException && e !is IndexOutOfBoundsException) throw e
            notes += tr(R.string.mail_part_damaged)
        }
        return "<!doctype html><base href=\"body-$index.html\" target=\"_top\"><style>$STYLE</style>" + notes.joinToString("") { "<p class=\"casadoc-note\">${Html.text(it)}</p>" } + body
    }

    override fun extract(index: Int, target: File) {
        val file = files.getOrNull(index) ?: return super.extract(index, target)
        try {
            file.content.open().use { Extraction.write(it, target) }
        } catch (e: StorageException) {
            throw UnreadableException(e.message, e)
        } catch (e: IOException) {
            throw UnreadableException(tr(R.string.mail_attachment_failed), e)
        }
    }

    override fun close() {
        owner?.close()
    }

    companion object {
        private const val MAX_PEOPLE = 3
        private const val MAX_IMAGE = 32 shl 20
        private val IMAGE = Regex("image/[a-z0-9.+-]+")
        private val EMAIL = Regex("[\\w.+-]{1,64}@[\\w-]{1,63}(?:\\.[\\w-]{1,63}){1,8}")
        private const val STYLE = "body{margin:16px;font:15px/1.5 sans-serif;color:#202124;overflow-wrap:anywhere}img{max-width:100%;height:auto}pre{white-space:pre-wrap}" +
            ".text{white-space:pre-wrap}.text a{color:#0b57d0}details{white-space:normal;margin:6px 0}summary{color:#5f6368;padding:6px 0}details>div,.text blockquote{white-space:pre-wrap;margin:0;padding-left:10px;border-left:2px solid #c4c7c5;color:#5f6368}" +
            ".casadoc-note{margin:0 0 14px;color:#5f6368;font-size:13px}"

        /** «giovedì 24 dicembre 2026, 9:05»: l'ora senza lo zero davanti. */
        fun dateText(date: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
            val d = date.atZone(zone)
            val day = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(Formats.locale))
            return "$day, ${Formats.time(d.toLocalTime()).removePrefix("0")}"
        }

        fun sizeText(n: Long) = if (n < 1_000_000) tr(R.string.common_size_kb, "${maxOf(1, (n + 500) / 1000)}")
        else tr(R.string.common_size_mb, ((n + 50_000) / 100_000).let { Formats.measure(it / 10.0, if (it % 10 == 0L) 0 else 1) })

        /** L'indirizzo scritto nel nome di chi scrive, se non è quello vero: così si fingono le email di altri. */
        fun impostor(from: Address): String? = EMAIL.find(from.name)?.value?.takeIf { '@' in from.address && !it.equals(from.address, ignoreCase = true) }
    }
}
