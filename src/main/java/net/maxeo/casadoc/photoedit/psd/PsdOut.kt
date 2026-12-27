package net.maxeo.casadoc.photoedit.psd

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.stream.IntStream

/** Un file da scrivere in ordine, coi numeri dal byte più alto; le lunghezze che si sanno dopo si correggono con [patch]. */
internal class PsdOut(file: File) : Closeable {
    private val raw = java.io.RandomAccessFile(file, "rw").apply { setLength(0) }
    private val stream = BufferedOutputStream(object : OutputStream() {
        override fun write(b: Int) = raw.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = raw.write(b, off, len)
    }, 1 shl 16)
    var at = 0L
        private set

    fun u8(v: Int) {
        stream.write(v)
        at++
    }

    fun u16(v: Int) {
        u8(v shr 8)
        u8(v)
    }

    fun u32(v: Int) {
        u16(v shr 16)
        u16(v)
    }

    fun u64(v: Long) {
        u32((v shr 32).toInt())
        u32(v.toInt())
    }

    fun text(s: String) = bytes(s.toByteArray(Charsets.ISO_8859_1))

    fun bytes(b: ByteArray, count: Int = b.size) {
        stream.write(b, 0, count)
        at += count
    }

    fun file(f: File) = f.inputStream().use { input ->
        val part = ByteArray(1 shl 16)
        while (true) bytes(part, input.read(part).also { if (it < 0) return@use })
    }

    /** Mette [v] nei quattro byte da [from]. */
    fun patch(from: Long, v: Int) {
        stream.flush()
        raw.seek(from)
        raw.writeInt(v)
        raw.seek(at)
    }

    /** Lo stesso con otto byte. */
    fun patch(from: Long, v: Long) {
        stream.flush()
        raw.seek(from)
        raw.writeLong(v)
        raw.seek(at)
    }

    /** Quattro byte di lunghezza ([long]: otto), poi [block]; alla fine ci scrive quanto è venuto lungo, arrotondato a multipli di [even]. */
    inline fun sized(even: Int = 1, long: Boolean = false, block: () -> Unit) {
        if (long) u64(0) else u32(0)
        val from = at
        block()
        while ((at - from) % even != 0L) u8(0)
        if (long) patch(from - 8, at - from) else patch(from - 4, (at - from).toInt())
    }

    /** Riscrive [data] in un punto già passato. */
    fun note(from: Long, data: ByteArray) {
        stream.flush()
        raw.seek(from)
        raw.write(data)
        raw.seek(at)
    }

    /** La somma di controllo di quello che c'è fra due punti. */
    fun sum(from: Long, end: Long): Long {
        stream.flush()
        return PsdNotes.sum(raw, from, end).also { raw.seek(at) }
    }

    fun sync() {
        stream.flush()
        raw.fd.sync()
    }

    override fun close() {
        stream.flush()
        raw.close()
    }
}

/** Il contrario di [net.maxeo.casadoc.photo.decode.unpack]: comprime [count] byte da [from] in [to] e dice quanti ne ha scritti. */
internal fun packBits(row: ByteArray, from: Int, count: Int, to: ByteArray, at: Int = 0): Int {
    var n = at
    var i = from
    val end = from + count
    while (i < end) {
        var run = 1
        while (run < 128 && i + run < end && row[i + run] == row[i]) run++
        if (run > 2) {
            to[n++] = (1 - run).toByte()
            to[n++] = row[i]
            i += run
            continue
        }
        // i byte diversi, fino a tre uguali di seguito
        val start = i
        while (i < end && i - start < 128 && !(i + 2 < end && row[i] == row[i + 1] && row[i] == row[i + 2])) i++
        to[n++] = (i - start - 1).toByte()
        System.arraycopy(row, start, to, n, i - start)
        n += i - start
    }
    return n - at
}

/** I canali di un'immagine, che nei PSD stanno uno dopo l'altro: si comprimono insieme, ognuno in un file di passaggio in [folder]. [long]: per un PSB. */
internal class Planes(folder: File, private val width: Int, private val height: Int, private val count: Int, private val long: Boolean = false) : Closeable {
    private val files = List(count) { File.createTempFile("plane", ".tmp", folder) }
    private val outs = files.map { BufferedOutputStream(FileOutputStream(it), 1 shl 16) }
    private val lengths = List(count) { IntArray(height) }
    private var row = 0

    /** Le prossime [rows] righe: [shifts] dice, per ogni canale, da quale bit del punto comincia. */
    fun rows(pixels: IntArray, rows: Int, shifts: IntArray) {
        IntStream.range(0, count).parallel().forEach { c ->
            val shift = shifts[c]
            val line = ByteArray(width)
            val packed = ByteArray(width * 2 + 16)
            for (y in 0 until rows) {
                val at = y * width
                for (x in 0 until width) line[x] = (pixels[at + x] ushr shift).toByte()
                val n = packBits(line, 0, width, packed)
                outs[c].write(packed, 0, n)
                lengths[c][row + y] = n
            }
        }
        row += rows
    }

    /** Quanti byte prende un canale, col tipo di compressione. */
    fun size(c: Int) = 2 + height * (if (long) 4L else 2L) + files[c].length()

    fun finish() = outs.forEach { it.close() }

    /** Un canale di un livello. */
    fun write(c: Int, out: PsdOut) {
        out.u16(1)
        table(c, out)
        data(c, out)
    }

    fun table(c: Int, out: PsdOut) = lengths[c].forEach(if (long) out::u32 else out::u16)
    fun data(c: Int, out: PsdOut) = out.file(files[c])

    override fun close() {
        outs.forEach { runCatching { it.close() } }
        files.forEach { it.delete() }
    }
}
