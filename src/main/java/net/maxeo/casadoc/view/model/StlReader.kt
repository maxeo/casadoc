package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** STL, di testo e binari; dei binari anche i colori delle facce, scritti alla maniera di VisCAM o di Magics. */
object StlReader {
    private const val HEADER = 84
    private const val RECORD = 50

    fun read(file: File, limit: Int = MeshBuilder.LIMIT): Model = read(file.content(), limit)

    fun read(file: Content, limit: Int = MeshBuilder.LIMIT): Model {
        val head = ByteArray(1024)
        val got = file.stream().use { it.fill(head) }
        val declared = if (got < HEADER) 0L else ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(80).toLong() and 0xffffffffL
        val start = String(head, 0, got, Charsets.ISO_8859_1)
        // molti programmi scrivono «solid» anche in testa ai binari: decide prima la misura del file
        val binary = got >= HEADER && (HEADER + declared * RECORD == file.size || !(start.trimStart().startsWith("solid", true) && ("facet" in start || "endsolid" in start)))
        val builder = MeshBuilder(limit)
        val warnings = ArrayList<String>()
        if (binary) {
            val there = (file.size - HEADER) / RECORD
            if (declared > there) warnings += tr(R.string.model_cut)
            file.stream().buffered(1 shl 16).use { binary(it, minOf(declared, there).let { n -> if (n == 0L) there else n }, builder) }
        } else if (start.trimStart().startsWith("solid", true)) LineScanner(file.stream()).use { text(it, builder) }
        else throw UnreadableException(tr(R.string.model_damaged, "STL"))
        return Model(builder.build(), warnings = warnings + builder.warnings())
    }

    private fun binary(input: InputStream, count: Long, builder: MeshBuilder) {
        val header = ByteArray(HEADER)
        input.fill(header)
        val mark = String(header, 0, 80, Charsets.ISO_8859_1).indexOf("COLOR=")
        val magics = mark in 0..70
        val base = if (magics) Rgba.of(header[mark + 6].toInt() and 255, header[mark + 7].toInt() and 255, header[mark + 8].toInt() and 255) else 0
        builder.group("", base)
        val bytes = ByteArray(RECORD * 1000)
        val record = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val v = DoubleArray(9)
        var left = count
        while (left > 0) {
            val n = input.fill(bytes, minOf(left, 1000L).toInt() * RECORD) / RECORD
            if (n == 0) return
            for (i in 0 until n) {
                val at = i * RECORD
                for (k in 0..8) v[k] = record.getFloat(at + 12 + 4 * k).toDouble()
                val c = record.getShort(at + 48).toInt()
                val own = c and 0x8000 != 0
                builder.color = when {
                    magics && !own -> Rgba.of(five(c), five(c shr 5), five(c shr 10))
                    !magics && own -> Rgba.of(five(c shr 10), five(c shr 5), five(c))
                    else -> 0
                }
                builder.triangle(v)
            }
            left -= n
        }
    }

    private fun five(c: Int) = (c and 31) * 255 / 31

    private fun text(s: LineScanner, builder: MeshBuilder) {
        val v = DoubleArray(9)
        var n = 0
        while (s.next()) when (s.peek() or 32) {
            'v'.code -> if (s.word().equals("vertex", true)) {
                if (n < 9) for (k in 0..2) v[n++] = s.number()
            }
            'e'.code -> if (s.word().equals("endfacet", true)) {
                if (n == 9) builder.triangle(v)
                n = 0
            }
            's'.code -> if (s.word().equals("solid", true)) {
                builder.separate()
                builder.group(s.rest().take(80))
            }
        }
    }
}

/** Riempie [into] finché il file ne ha; dice quanti byte ha letto. */
internal fun InputStream.fill(into: ByteArray, size: Int = into.size): Int {
    var at = 0
    while (at < size) {
        val n = read(into, at, size - at)
        if (n <= 0) break
        at += n
    }
    return at
}
