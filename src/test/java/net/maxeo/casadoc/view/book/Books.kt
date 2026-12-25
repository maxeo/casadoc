package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.view.PageSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** I libri delle prove, composti da codice. */
object Books {
    val PNG: ByteArray = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")

    fun file(bytes: ByteArray, extension: String): File = File.createTempFile("book", ".$extension").apply {
        deleteOnExit()
        writeBytes(bytes)
    }

    fun zip(vararg entries: Pair<String, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, content) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(content as? ByteArray ?: content.toString().toByteArray())
            }
        }
        return out.toByteArray()
    }

    fun json(page: PageSource) = String(page.resource("book.json")!!.bytes)

    // ---------------------------------------------------------------- Palm e Kindle

    class Bytes {
        private val out = ByteArrayOutputStream()
        val size get() = out.size()

        fun u8(vararg v: Int) = apply { v.forEach(out::write) }
        fun u16(vararg v: Int) = apply { v.forEach { u8(it shr 8 and 255, it and 255) } }
        fun u32(vararg v: Long) = apply { v.forEach { u16((it shr 16).toInt() and 0xFFFF, it.toInt() and 0xFFFF) } }
        fun text(s: String) = apply { out.write(s.toByteArray()) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun zeros(until: Int) = apply { while (size < until) u8(0) }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    fun palm(kind: String, records: List<ByteArray>): ByteArray {
        val b = Bytes().text("Prova").zeros(60).text(kind).zeros(76).u16(records.size)
        var at = 78 + records.size * 8 + 2
        for (r in records) {
            b.u32(at.toLong(), 0)
            at += r.size
        }
        b.u16(0)
        records.forEach(b::bytes)
        return b.toByteArray()
    }

    private const val NONE = 0xFFFFFFFFL

    /** Il blocco zero; [fields] sono i numeri a 32 bit alle posizioni della specifica, contate dall'inizio del blocco. */
    fun header(text: ByteArray, compression: Int, version: Int, fields: Map<Int, Long> = emptyMap(), encryption: Int = 0, exth: Map<Int, ByteArray> = emptyMap(), records: Int = 1): ByteArray {
        val h = Bytes().u16(compression, 0).u32(text.size.toLong()).u16(records, 4096, encryption, 0).text("MOBI").u32(264, 2, 65001, 77, version.toLong()).zeros(280).toByteArray()
        fun put(at: Int, v: Long) = Bytes().u32(v).toByteArray().copyInto(h, at)
        for (at in listOf(108, 112, 192, 244, 248, 252)) put(at, NONE)
        fields.forEach(::put)
        put(128, 0x40)
        val body = Bytes()
        for ((type, data) in exth) body.u32(type.toLong(), data.size + 8L).bytes(data)
        val out = Bytes().bytes(h).text("EXTH").u32(12L + body.size, exth.size.toLong()).bytes(body.toByteArray())
        val name = "Titolo intero".toByteArray()
        put(84, out.size.toLong())
        put(88, name.size.toLong())
        return h + out.toByteArray().drop(h.size) + name
    }

    fun mobi6(html: ByteArray, fields: Map<Int, Long> = emptyMap(), encryption: Int = 0, extra: List<ByteArray> = emptyList()): ByteArray =
        palm("BOOKMOBI", listOf(header(html, 1, 6, mapOf(108 to 2L) + fields, encryption, mapOf(100 to "Autrice Prova".toByteArray(), 201 to byteArrayOf(0, 0, 0, 90))), html, PNG) + extra)

    /** Una tabella: per ogni voce il nome e, in ordine di [labels] (etichetta e quanti valori), i suoi numeri. */
    fun index(labels: List<Pair<Int, Int>>, entries: List<Pair<String, List<Int>>>, texts: ByteArray = ByteArray(0)): List<ByteArray> {
        val schema = Bytes().text("TAGX").u32(12L + (labels.size + 1) * 4, 1)
        labels.forEachIndexed { i, (label, count) -> schema.u8(label, count, 1 shl i, 0) }
        schema.u8(0, 0, 0, 1)
        val main = Bytes().text("INDX").u32(192, 0, 0, 0, 0, 1).zeros(192).bytes(schema.toByteArray()).toByteArray()
        val data = Bytes().zeros(192)
        val offsets = ArrayList<Int>()
        for ((name, values) in entries) {
            offsets += data.size
            data.u8(name.length).text(name).u8((1 shl labels.size) - 1)
            values.forEach { data.bytes(number(it)) }
        }
        val table = data.size
        data.text("IDXT")
        offsets.forEach { data.u16(it) }
        val b = data.toByteArray()
        Bytes().text("INDX").u32(192, 0, 0, 0, table.toLong(), entries.size.toLong()).toByteArray().copyInto(b)
        return listOf(main, b, texts)
    }

    fun number(n: Int): ByteArray {
        val out = ArrayList<Byte>()
        var left = n
        do {
            out.add(0, (left and 127).toByte())
            left = left shr 7
        } while (left > 0)
        out[out.size - 1] = (out.last().toInt() or 128).toByte()
        return out.toByteArray()
    }

    /** Un azw3 di due capitoli: scheletri, pezzi da infilare, indice, foglio di stile, un collegamento e un disegno. */
    fun kf8(): ByteArray {
        val one = "<html><head><link rel=\"stylesheet\" href=\"kindle:flow:0001?mime=text/css\"/></head><body></body></html>"
        val onePiece = "<h1>Primo</h1><p class=\"k\">Perché no? Non sembra una copertina. <a href=\"kindle:pos:fid:0001:off:000000000C\">vai</a></p><img src=\"kindle:embed:0001?mime=image/png\"/>"
        val two = "<html><body></body></html>"
        val twoPiece = "<h1>Due</h1><p id=\"qui\">Eccolo</p><script>x()</script><img src=\"kindle:flow:0002?mime=image/svg+xml\"/>"
        val css = ".k{font-style:italic}"
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect width=\"9\" height=\"9\"/></svg>"
        fun size(s: String) = s.toByteArray().size
        val flow = one + onePiece + two + twoPiece
        val text = (flow + css + svg).toByteArray()
        val second = size(one) + size(onePiece)
        val names = Bytes().bytes(number(5)).text("Primo").bytes(number(3)).text("Due").toByteArray()
        val fdst = Bytes().text("FDST").u32(12, 3, 0, size(flow).toLong(), size(flow).toLong(), size(flow + css).toLong(), size(flow + css).toLong(), text.size.toLong()).toByteArray()
        val skeletons = index(listOf(1 to 1, 6 to 2), listOf("SKEL0" to listOf(1, 0, size(one)), "SKEL1" to listOf(1, second, size(two))))
        val fragments = index(listOf(6 to 2), listOf("%010d".format(one.indexOf("</body>")) to listOf(0, size(onePiece)), "%010d".format(second + two.indexOf("</body>")) to listOf(0, size(twoPiece))))
        val contents = index(listOf(3 to 1, 4 to 1, 6 to 2), listOf("0" to listOf(0, 0, 0, 0), "1" to listOf(6, 1, 1, 0)), names)
        val fields = mapOf(108 to 2L, 192 to 3L, 252 to 4L, 248 to 7L, 244 to 10L)
        return palm("BOOKMOBI", listOf(header(text, 1, 8, fields, exth = mapOf(503 to "Libro KF8".toByteArray(), 524 to "it".toByteArray())), text, PNG, fdst) + skeletons + fragments + contents)
    }
}
