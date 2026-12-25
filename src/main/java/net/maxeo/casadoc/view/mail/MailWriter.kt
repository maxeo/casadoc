package net.maxeo.casadoc.view.mail

import java.io.InputStream
import java.io.SequenceInputStream
import java.time.ZoneOffset
import java.util.Base64
import java.util.Enumeration

/** Riscrive un'email come eml, un pezzo alla volta: serve ai messaggi di Outlook dentro altri messaggi, che da soli non sono un file. */
object MailWriter {
    private const val BOUNDARY = "=_casadoc_"
    private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun stream(mail: Mail): InputStream {
        val pieces = ArrayList<() -> InputStream>()
        fun text(s: String) = pieces.add { s.toByteArray().inputStream() }
        text(buildString {
            append("MIME-Version: 1.0\r\n")
            field("Subject", word(mail.subject))
            for ((name, people) in listOf("From" to mail.from, "To" to mail.to, "Cc" to mail.cc, "Bcc" to mail.bcc)) field(name, people.joinToString(",\r\n ") { "${word(it.name)} <${line(it.address)}>".trim() })
            mail.date?.atOffset(ZoneOffset.UTC)?.let { d -> field("Date", "${DAYS[d.dayOfWeek.value - 1]}, ${d.dayOfMonth} ${MONTHS[d.monthValue - 1]} ${d.year} ${two(d.hour)}:${two(d.minute)}:${two(d.second)} +0000") }
            append("Content-Type: multipart/mixed; boundary=\"$BOUNDARY\"\r\n\r\n")
        })
        for (part in mail.body) {
            text("--$BOUNDARY\r\nContent-Type: text/${if (part.html) "html" else "plain"}; charset=utf-8\r\nContent-Transfer-Encoding: base64\r\n\r\n")
            pieces.add { Base64Encoder(part.read().text.toByteArray().inputStream()) }
        }
        for (file in mail.images + mail.attachments) {
            text(buildString {
                append("--$BOUNDARY\r\n")
                field("Content-Type", line(file.type).takeIf { '/' in it } ?: "application/octet-stream")
                field("Content-Disposition", (if (file.id.isEmpty()) "attachment" else "inline") + "; filename=\"${word(file.name)}\"")
                if (file.id.isNotEmpty()) field("Content-ID", "<${line(file.id)}>")
                // anche le email allegate, che hanno dentro lo stesso confine
                field("Content-Transfer-Encoding", "base64")
                append("\r\n")
            })
            pieces.add { Base64Encoder(file.content.open()) }
        }
        text("--$BOUNDARY--\r\n")
        // ogni pezzo si apre solo quando tocca a lui
        val turn = pieces.iterator()
        return SequenceInputStream(object : Enumeration<InputStream> {
            override fun hasMoreElements() = turn.hasNext()

            override fun nextElement() = turn.next()()
        })
    }

    private fun StringBuilder.field(name: String, value: String) {
        if (value.isNotEmpty()) append(name).append(": ").append(value).append("\r\n")
    }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun line(s: String) = s.filter { it >= ' ' }

    private fun word(s: String): String {
        val bytes = s.toByteArray()
        return (bytes.indices step 45).joinToString("\r\n ") { "=?utf-8?B?${Base64.getEncoder().encodeToString(bytes.copyOfRange(it, minOf(it + 45, bytes.size)))}?=" }
    }
}

/** Base64 in righe da 76 caratteri. */
private class Base64Encoder(source: InputStream) : Decoder(source) {
    private val row = ByteArray(57)

    override fun fill() {
        var n = 0
        while (n < row.size) {
            val read = source.read(row, n, row.size - n)
            if (read < 0) break
            n += read
        }
        if (n == 0) return
        Base64.getEncoder().encode(row.copyOf(n)).forEach { put(it.toInt()) }
        put('\r'.code)
        put('\n'.code)
    }
}
