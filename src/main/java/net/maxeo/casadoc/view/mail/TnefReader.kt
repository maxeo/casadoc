package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.i64
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u32
import java.io.File
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Un winmail.dat (TNEF, MS-OXTNEF): il corpo e gli allegati come li impacchetta Exchange per chi ha Outlook. */
class TnefReader private constructor(private val file: Source, private val input: ContentInput) {
    /** Un allegato man mano che si trovano i suoi pezzi. */
    private class Part {
        var title = ""
        var data: Content? = null
        var props: MapiProps? = null
    }

    private val parts = ArrayList<Part>()
    private var codePage = 0
    private var props: MapiProps? = null
    private var recipients = emptyList<MapiProps>()
    private var subject = ""
    private var body: Content? = null
    private var date: Instant? = null

    private val end = input.length()
    private var at = 0L
    private var damaged = false

    private fun take(n: Int): ByteArray {
        if (n < 0 || at + n > end) throw IOException("fine del file")
        input.seek(at)
        at += n
        return ByteArray(n).also(input::readFully)
    }

    private fun content(from: Long, size: Long) = Content(size) { slice(file, from, from + size) }

    private fun read() {
        at = 6
        try {
            while (at + 9 <= end) {
                val head = take(9)
                val id = head.i32(1)
                val size = head.u32(5)
                val start = at
                if (start + size > end) throw IOException("fine del file")
                attribute(id, start, size)
                // in fondo c'è una somma di controllo
                at = start + size + 2
            }
        } catch (_: IOException) {
            damaged = true
        }
    }

    private fun attribute(id: Int, start: Long, size: Long) {
        when (id) {
            0x00069007 -> if (size >= 4) codePage = take(4).i32(0)
            0x00018004 -> subject = text(content(start, size))
            0x0002800c -> body = content(start, size)
            0x00038005 -> if (size >= 12) date = date(take(12))
            0x00069003 -> props = props(start + size)
            0x00069004 -> recipients = List(take(4).i32(0).coerceIn(0, MAX_ITEMS)) { props(start + size) }
            0x00069002 -> if (parts.size < MAX_ITEMS) parts += Part()
            0x00018010 -> parts.lastOrNull()?.title = text(content(start, size))
            0x0006800f -> parts.lastOrNull()?.data = content(start, size)
            0x00069005 -> parts.lastOrNull()?.props = props(start + size)
        }
    }

    private fun text(content: Content) = MailCharsets.decode(content.head(4096), MailCharsets.ofCodePage(codePage)).substringBefore('\u0000').trim()

    private fun date(b: ByteArray): Instant? = try {
        LocalDateTime.of(b.u16(0), b.u16(2), b.u16(4), b.u16(6), b.u16(8), b.u16(10)).atZone(ZoneId.systemDefault()).toInstant()
    } catch (_: DateTimeException) {
        null
    }

    /** Un elenco di proprietà MAPI, che finisce al più tardi in [stop]. */
    private fun props(stop: Long): MapiProps {
        val fixed = HashMap<Int, Long>()
        val values = HashMap<Int, MapiValue>()
        val count = take(4).u32(0)
        var done = 0L
        while (done++ < count && at < stop) {
            val tag = take(4)
            val type = tag.u16(0)
            val id = tag.u16(2)
            if (id >= 0x8000) {
                // una proprietà col nome: qui non ne serve nessuna, ma va scavalcata
                val kind = take(20).i32(16)
                if (kind == 0) at += 4 else skip(take(4).u32(0))
            }
            val many = type and 0x1000 != 0
            val base = type and 0xfff
            val long = base == MapiValue.OLD_TEXT || base == MapiValue.TEXT || base == MapiValue.OBJECT || type and 0x0fff == MapiValue.BINARY
            // i valori lunghi hanno sempre davanti quanti sono, quelli corti solo se possono essere più d'uno
            val items = if (many || long) take(4).u32(0) else 1
            var i = 0L
            while (i++ < items && at < stop) {
                if (long) {
                    val size = take(4).u32(0)
                    if (at + size > stop) throw IOException("misura falsa")
                    if (i == 1L && !many) values[id] = MapiValue(base, content(at, size))
                    skip(size)
                } else {
                    val bytes = when (base) {
                        5, 6, 7, 0x14, 0x40 -> 8
                        0x48 -> 16
                        else -> 4
                    }
                    val data = take(bytes)
                    if (i == 1L) fixed[id] = if (bytes >= 8) data.i64(0) else if (base == 2) data.u16(0).toLong() else data.i32(0).toLong()
                }
            }
        }
        return MapiProps(fixed, values)
    }

    private fun skip(size: Long) {
        at += (size + 3) / 4 * 4
    }

    private fun mail(): Mail {
        val charset = MailCharsets.ofCodePage(codePage)
        fun MapiProps.old() = apply { if (this.charset == null) this.charset = charset }
        val files = parts.mapNotNull { part ->
            val props = (part.props ?: MapiProps(emptyMap(), emptyMap())).old()
            val value = props.value(DATA)
            when {
                // un'email dentro l'email: dopo i 16 byte che dicono che cos'è c'è un altro TNEF
                value?.type == MapiValue.OBJECT && value.content.size > 20 && value.content.head(20).u32(16) == SIGNATURE -> {
                    val name = part.title.ifEmpty { props.text(0x3001) }.ifEmpty { tr(R.string.mail_file_email) }
                    MailFile("$name.tnef", "application/ms-tnef", "", Content(value.content.size - 16) { value.content.open().also { s -> repeat(16) { s.read() } } })
                }
                else -> (part.data?.takeIf { it.size > 0 } ?: value?.content)?.let { MapiMail.file(props, it, part.title) }
            }
        }
        val mail = MapiMail.build((props ?: MapiProps(emptyMap(), emptyMap())).old(), recipients.map { it.old() }, files)
        val text = body?.takeIf { mail.body.isEmpty() && it.size > 1 }?.let { BodyPart(false) { BodyPart.Text(MailCharsets.decode(it.head(Mail.MAX_BODY), charset).trimEnd('\u0000'), it.size > Mail.MAX_BODY) } }
        return Mail(mail.subject.ifEmpty { subject }, mail.from, mail.to, mail.cc, mail.bcc, mail.date ?: date, mail.body + listOfNotNull(text), files)
    }

    companion object {
        const val SIGNATURE = 0x223e9f78L
        private const val DATA = 0x3701
        private const val MAX_ITEMS = 2000

        fun open(file: File): PageSource = open(file.content())

        fun open(file: Source): PageSource = file.input().use { input ->
            val reader = TnefReader(file, input).apply { read() }
            val mail = reader.mail()
            if (mail.body.isEmpty() && mail.attachments.isEmpty() && mail.subject.isEmpty()) throw MailReader.notMail()
            MailPage(listOf(mail), if (reader.damaged) listOf(tr(R.string.mail_partly_damaged)) else emptyList())
        }
    }
}
