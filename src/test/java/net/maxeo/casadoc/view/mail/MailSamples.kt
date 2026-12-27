package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.view.cfb.CompoundBuilder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Email inventate per le prove. */
object MailSamples {
    val PNG: ByteArray = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
    val FILE = ByteArray(5000) { (it * 7).toByte() }

    fun base64(b: ByteArray): String = Base64.getMimeEncoder().encodeToString(b)

    fun crlf(s: String) = s.replace("\r\n", "\n").replace("\n", "\r\n").toByteArray()

    const val HTML = """<html><head><base href="http://esempio.invalid/"><title>Titolo</title><style>p{color:#333;background:url(http://esempio.invalid/x.png)}</style></head>
<body bgcolor="#ffffff" onload="male()"><p>Buongiorno, ecco la <b>brochure</b> con la perch&eacute; ed il <a href="https://esempio.invalid/a?b=1&amp;c=2" target="_blank">collegamento</a>.</p>
<script>document.title='male'</script><p><img src="cid:logo%40prova" width="120" height="60" alt="Logo"> <img src="http://esempio.invalid/foto.jpg" alt="Foto lontana"></p>
<p><a href="javascript:male()">no</a> <a href="#fondo">in fondo</a></p><p id="fondo">Saluti</p></body></html>"""

    fun full(html: String = HTML) = crlf("""Received: da qualche parte
Subject: =?utf-8?Q?Preventivo_per_la_citt=C3?= =?utf-8?Q?=A0_e_il_pi=C3=B9?=
From: "Rossi, Anna" <anna@esempio.invalid>
To: Bruno <bruno@esempio.invalid>, "Carla
 Verdi" <carla@esempio.invalid>
Cc: dario@esempio.invalid (Dario)
Date: Thu, 24 Dec 2026 09:05:00 +0100
MIME-Version: 1.0
Content-Type: multipart/mixed; boundary="fuori"

Parte per chi non capisce.
--fuori
Content-Type: multipart/alternative;
	boundary=dentro

--dentro
Content-Type: text/plain; charset=iso-8859-1
Content-Transfer-Encoding: quoted-printable

Perch=E9 no
--dentro
Content-Type: multipart/related; boundary="fuori-2"

--fuori-2
Content-Type: text/html; charset="utf-8"
Content-Transfer-Encoding: base64

""" + base64(html.toByteArray()) + """
--fuori-2
Content-Type: image/png; name=logo.png
Content-ID: <logo@prova>
Content-Transfer-Encoding: base64

""" + base64(PNG) + """
--fuori-2
Content-Type: image/png; name=persa.png
Content-ID: <persa@prova>
Content-Transfer-Encoding: base64

""" + base64(PNG) + """
--fuori-2--
--dentro--
--fuori
Content-Type: application/pdf
Content-Disposition: attachment; filename*0*=utf-8''Preventivo%20citt%C3; filename*1*=%A0; filename*2=" finale.pdf"
Content-Transfer-Encoding: base64

""" + base64(FILE) + """
--fuori
Content-Type: message/rfc822

Subject: Messaggio allegato
From: x@esempio.invalid

Testo di dentro
--fuori--
coda
""")

    const val PLAIN = """Subject: Risposta
From: "banca@esempio.invalid" <ladro@altrove.invalid>
To: bruno@esempio.invalid
Date: Fri, 25 Dec 2026 18:30:00 GMT
Content-Type: text/plain; charset=utf-8

Ciao, guarda www.esempio.invalid/pagina. Oppure (https://esempio.invalid/a_(b)) e scrivi a info@esempio.invalid.
<script>alert(1)</script>

Il giorno 24 Anna ha scritto:
> Ti andrebbe bene domani?
>> Prima domanda
> Grazie
"""

    fun mbox(count: Int) = crlf((1..count).joinToString("") { "From anna@esempio.invalid Thu Dec 24 09:05:00 2026\nSubject: Messaggio $it\nFrom: Anna <anna@esempio.invalid>\nDate: Thu, 24 Dec 2026 09:05:00 +0100\n\nPrima riga $it\n\nFrom qui non comincia niente\n\n>From Roma con affetto\n\n" })

    // ---------------------------------------------------------------- Outlook

    private fun bytes(size: Int = 1 shl 16, write: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).run { write(); array().copyOf(position()) }

    const val FILETIME = 134110371000000000L // 24/12/2025, 08:05 UTC

    private fun props(header: Int, vararg values: Pair<Int, Long>) = bytes { position(header); for ((id, v) in values) putShort((if (v > Int.MAX_VALUE) 0x40 else 3).toShort()).putShort(id.toShort()).putInt(6).putLong(v) }

    private fun text(id: String, s: String) = "__substg1.0_${id}001F" to s.toByteArray(Charsets.UTF_16LE)

    /** Compresso senza comprimere: tutti i segni scritti per intero. */
    fun rtf(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        s.toByteArray(Charsets.ISO_8859_1).toList().chunked(8).forEach { out.write(0); out.write(it.toByteArray()) }
        val data = out.toByteArray()
        return bytes(data.size + 16) { putInt(data.size + 12).putInt(s.length).putInt(0x75465a4c).putInt(0).put(data) }
    }

    const val WRAPPED = """{\rtf1\ansi\ansicpg1252\fromhtml1 \deff0{\fonttbl{\f0\fswiss\fcharset0 Arial;}{\f1\fnil\fcharset204 Arial;}}{\colortbl\red0;}
{\*\htmltag64 <html><body>}\htmlrtf {\htmlrtf0 {\*\htmltag84 <b>}\htmlrtf \b\htmlrtf0 Perch\'e9 {\f1 \'e4\'e0} \u8364?{\*\htmltag92 </b>}\htmlrtf\par}\htmlrtf0 {\*\htmltag84 <img src="cid:logo@prova">}{\*\htmltag58 </body></html>}}"""

    fun msg(body: Pair<String, ByteArray> = "__substg1.0_10090102" to rtf(WRAPPED)): ByteArray {
        val at = "__attach_version1.0_#0000000"
        val to = "__recip_version1.0_#0000000"
        return CompoundBuilder.build(
            "__properties_version1.0" to props(32, 0x0039 to FILETIME, 0x3fde to 65001L), text("0037", "Riunione di città"), text("0042", "Anna Rossi"), text("5D02", "anna@esempio.invalid"), text("0065", "/O=AZIENDA/CN=ANNA"), body,
            "${to}0/__properties_version1.0" to props(8, 0x0c15 to 1L), text("3001", "Bruno").let { "${to}0/${it.first}" to it.second }, text("39FE", "bruno@esempio.invalid").let { "${to}0/${it.first}" to it.second },
            "${to}1/__properties_version1.0" to props(8, 0x0c15 to 2L), text("3001", "Carla").let { "${to}1/${it.first}" to it.second },
            "${at}0/__properties_version1.0" to props(8, 0x3705 to 1L), text("3707", "Relazione più lunga.docx").let { "${at}0/${it.first}" to it.second }, "${at}0/__substg1.0_37010102" to FILE,
            "${at}1/__properties_version1.0" to props(8, 0x3705 to 1L), text("3707", "logo.png").let { "${at}1/${it.first}" to it.second }, text("3712", "logo@prova").let { "${at}1/${it.first}" to it.second }, "${at}1/__substg1.0_37010102" to PNG,
            "${at}2/__properties_version1.0" to props(8, 0x3705 to 5L), "${at}2/__substg1.0_3701000D/__properties_version1.0" to props(24, 0x0039 to FILETIME),
            text("0037", "Il messaggio di prima 😀, con un oggetto abbastanza lungo da andare a capo").let { "${at}2/__substg1.0_3701000D/${it.first}" to it.second },
            text("1000", "Testo di dentro è qui").let { "${at}2/__substg1.0_3701000D/${it.first}" to it.second },
            text("5D02", "carla@esempio.invalid").let { "${at}2/__substg1.0_3701000D/${it.first}" to it.second },
            "${at}2/__substg1.0_3701000D/${at}0/__properties_version1.0" to props(8, 0x3705 to 1L), text("3707", "dentro.bin").let { "${at}2/__substg1.0_3701000D/${at}0/${it.first}" to it.second }, "${at}2/__substg1.0_3701000D/${at}0/__substg1.0_37010102" to FILE,
        )
    }

    /** Un messaggio dentro l'altro per [depth] volte, ognuno col suo allegato di 5000 byte. */
    fun nested(depth: Int): ByteArray {
        val streams = ArrayList<Pair<String, ByteArray>>()
        var path = ""
        for (i in 0..depth) {
            streams += "${path}__properties_version1.0" to props(if (i == 0) 32 else 24, 0x0039 to FILETIME)
            text("0037", "Messaggio $i").let { streams += path + it.first to it.second }
            streams += "${path}__attach_version1.0_#00000000/__properties_version1.0" to props(8, 0x3705 to 1L)
            streams += "${path}__attach_version1.0_#00000000/__substg1.0_37010102" to FILE
            if (i == depth) break
            path += "__attach_version1.0_#00000001/"
            streams += "${path}__properties_version1.0" to props(8, 0x3705 to 5L)
            path += "__substg1.0_3701000D/"
        }
        return CompoundBuilder.build(*streams.toTypedArray())
    }

    private fun ByteBuffer.value(id: Int, type: Int, data: ByteArray) {
        putShort(type.toShort()).putShort(id.toShort())
        if (id >= 0x8000) put(ByteArray(16)).putInt(1).putInt(6).put("abc".toByteArray(Charsets.UTF_16LE)).putShort(0)
        putInt(1).putInt(data.size).put(data).put(ByteArray((4 - data.size % 4) % 4))
    }

    private fun ByteBuffer.attribute(level: Int, id: Int, data: ByteArray) {
        put(level.toByte()).putInt(id).putInt(data.size).put(data).putShort(data.sumOf { it.toInt() and 0xff }.toShort())
    }

    fun tnef(inner: ByteArray? = null): ByteArray = bytes {
        putInt(0x223e9f78).putShort(1)
        attribute(1, 0x00069007, bytes { putInt(1252).putInt(0) })
        attribute(1, 0x00018004, "Verifica di giovedì\u0000".toByteArray(Charsets.ISO_8859_1))
        attribute(1, 0x00069003, bytes {
            putInt(4)
            value(0x8001, 0x1f, "con nome".toByteArray(Charsets.UTF_16LE))
            putShort(0x40).putShort(0x39).putLong(FILETIME)
            putShort(0x1003).putShort(0x1234).putInt(3).putInt(1).putInt(2).putInt(3)
            value(0x1013, 0x102, "<p>Buongiorno dal <b>winmail</b></p>".toByteArray())
        })
        attribute(2, 0x00069002, ByteArray(14))
        attribute(2, 0x00018010, "CORTO~1.PDF\u0000".toByteArray())
        attribute(2, 0x0006800f, FILE)
        attribute(2, 0x00069005, bytes { putInt(1); value(0x3707, 0x1f, "Nome lungo è questo.pdf\u0000".toByteArray(Charsets.UTF_16LE)) })
        if (inner != null) {
            attribute(2, 0x00069002, ByteArray(14))
            attribute(2, 0x00018010, "Inoltrata\u0000".toByteArray())
            attribute(2, 0x00069005, bytes { putInt(1); value(0x3701, 0x0d, ByteArray(16) + inner) })
        }
    }
}
