package net.maxeo.casadoc.retouch

/**
 * I dati EXIF di una foto, da cambiare sul posto: quello che non si tocca resta com'era byte per byte, note della fotocamera comprese (contengono
 * posizioni che riscrivendo tutto si romperebbero).
 */
class ExifBlock private constructor(private var data: ByteArray) {
    private val little = data[0] == 'I'.code.toByte()
    private val cleared = ArrayList<IntRange>()

    val bytes: ByteArray get() = data
    val orientation: Int get() = find(first, ORIENTATION)?.let { short(it + 8) }?.takeIf { it in 1..8 } ?: 1

    /** C'è scritto dove è stata scattata. */
    val hasPlace: Boolean get() = folder(first, GPS)?.let { find(it, 2) } != null

    private val first get() = int(4)

    private fun byte(at: Int) = data.getOrElse(at) { 0 }.toInt() and 255
    private fun short(at: Int) = if (little) byte(at) or (byte(at + 1) shl 8) else byte(at) shl 8 or byte(at + 1)
    private fun int(at: Int) = if (little) short(at) or (short(at + 2) shl 16) else short(at) shl 16 or short(at + 2)

    private fun put(at: Int, value: Int, size: Int) {
        if (at < 0 || at + size > data.size) return
        for (i in 0 until size) data[at + i] = (value ushr 8 * (if (little) i else size - 1 - i)).toByte()
    }

    private fun entries(folder: Int): IntProgression {
        val room = if (folder < 8 || folder + 2 > data.size) 0 else (data.size - folder - 2) / 12
        return folder + 2 until folder + 2 + minOf(short(folder), room) * 12 step 12
    }

    private fun find(folder: Int, tag: Int) = entries(folder).firstOrNull { short(it) == tag }
    private fun folder(from: Int, tag: Int) = find(from, tag)?.let { int(it + 8) }
    private fun number(entry: Int) = if (short(entry + 2) == 3) short(entry + 8) else int(entry + 8)
    private fun nextAt(folder: Int) = folder + 2 + short(folder) * 12

    private fun sizeOf(entry: Int): Long = (TYPES.getOrElse(short(entry + 2)) { 1 }).toLong() * (int(entry + 4).toLong() and 0xffffffffL)

    private fun clear(from: Int, size: Long) {
        if (from < 8 || size <= 0 || from >= data.size) return
        val end = minOf(data.size.toLong(), from + size).toInt()
        data.fill(0, from, end)
        cleared += from until end
    }

    /** Toglie una cartella coi suoi valori. */
    private fun clearFolder(at: Int) {
        for (e in entries(at)) if (sizeOf(e) > 4) clear(int(e + 8), sizeOf(e))
        clear(at, 2L + entries(at).count() * 12 + 4)
    }

    fun orient(value: Int) {
        val at = find(first, ORIENTATION)
        if (at != null) {
            put(at + 2, 3, 2)
            put(at + 4, 1, 4)
            put(at + 8, 0, 4)
            put(at + 8, value, 2)
            return
        }
        if (value == 1) return
        // la voce non c'è: la prima cartella si riscrive in fondo, con lei al suo posto
        val old = entries(first).map { data.copyOfRange(it, it + 12) }
        val next = if (first >= 8) int(nextAt(first)) else 0
        val start = (data.size + 1) / 2 * 2
        data = data.copyOf(start + 2 + (old.size + 1) * 12 + 4)
        put(start, old.size + 1, 2)
        val place = entries(first).count { short(it) < ORIENTATION }
        for (i in 0..old.size) {
            val at2 = start + 2 + i * 12
            if (i == place) {
                put(at2, ORIENTATION, 2)
                put(at2 + 2, 3, 2)
                put(at2 + 4, 1, 4)
                put(at2 + 8, value, 2)
            } else old[if (i < place) i else i - 1].copyInto(data, at2)
        }
        put(start + 2 + (old.size + 1) * 12, next, 4)
        put(4, start, 4)
    }

    /** Le misure della copia, dove c'erano quelle della foto. */
    fun resize(width: Int, height: Int) {
        fun set(folder: Int, tag: Int, value: Int) = find(folder, tag)?.let {
            put(it + 8, 0, 4)
            put(it + 8, value, if (short(it + 2) == 3) 2 else 4)
        }
        set(first, 0x100, width)
        set(first, 0x101, height)
        val camera = folder(first, CAMERA) ?: return
        set(camera, 0xa002, width)
        set(camera, 0xa003, height)
    }

    /** Toglie la miniatura e ogni anteprima, anche quelle dentro le note della fotocamera: mostrerebbero la foto di prima, col pezzo tagliato via. */
    fun dropThumbnail() {
        val link = nextAt(first)
        val thumb = int(link)
        if (thumb >= 8) {
            put(link, 0, 4)
            fun value(tag: Int) = find(thumb, tag)?.let(::number)
            value(0x201)?.let { clear(it, value(0x202)?.toLong() ?: 0) }
            // una miniatura non compressa può essere a strisce
            val strips = find(thumb, 0x111)
            val sizes = find(thumb, 0x117)
            if (strips != null && sizes != null) for (i in 0 until minOf(int(strips + 4), 4096)) clear(item(strips, i), item(sizes, i).toLong())
            clearFolder(thumb)
        }
        var i = 8
        while (i < data.size - 2) {
            if (byte(i) == 0xff && byte(i + 1) == 0xd8 && byte(i + 2) == 0xff) {
                val end = (i + 2 until data.size - 1).firstOrNull { byte(it) == 0xff && byte(it + 1) == 0xd9 } ?: (data.size - 2)
                clear(i, end + 2L - i)
                i = end
            }
            i++
        }
        // di solito stava in fondo: non se ne lascia nemmeno il posto
        while (true) {
            val last = cleared.firstOrNull { it.last == data.size - 1 } ?: break
            cleared.remove(last)
            data = data.copyOf(last.first)
        }
    }

    // il valore numero [i] di una voce che ne ha più d'uno
    private fun item(entry: Int, i: Int): Int {
        val size = if (short(entry + 2) == 3) 2 else 4
        val at = (if (sizeOf(entry) <= 4) entry + 8 else int(entry + 8)) + i * size
        return if (size == 2) short(at) else int(at)
    }

    /** La scritta della voce [tag] nella prima cartella, coi suoi byte; null se non c'è. */
    fun text(tag: Int): ByteArray? {
        val at = find(first, tag)?.takeIf { short(it + 2) == 2 } ?: return null
        val size = sizeOf(at)
        val from = if (size <= 4) at + 8 else int(at + 8)
        if (size <= 1 || size > data.size || from < 0 || from + size > data.size) return null
        return data.copyOfRange(from, from + size.toInt())
    }

    /** I punti per pollice, se la foto li aveva già scritti. */
    fun resolution(dpi: Int) {
        for (tag in intArrayOf(0x11a, 0x11b)) find(first, tag)?.let { at ->
            val from = int(at + 8)
            if (short(at + 2) == 5 && from >= 8 && from + 8 <= data.size) {
                put(from, dpi, 4)
                put(from + 4, 1, 4)
            }
        }
        find(first, 0x128)?.let { put(it + 8, 2, 2) }
    }

    fun dropPlace() {
        val at = find(first, GPS) ?: return
        clearFolder(int(at + 8))
        // le voci dopo, e il collegamento alla cartella seguente, vengono indietro di un posto
        val end = nextAt(first) + 4
        data.copyInto(data, at, at + 12, minOf(end, data.size))
        put(first, short(first) - 1, 2)
        data.fill(0, minOf(end, data.size) - 12, minOf(end, data.size))
    }

    companion object {
        private const val ORIENTATION = 0x112
        private const val CAMERA = 0x8769
        private const val GPS = 0x8825

        /** Quanti byte occupa un valore di ogni tipo. */
        private val TYPES = intArrayOf(1, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8)

        /** I dati che cominciano in [bytes], anche dopo la parola «Exif»; null se non si riconoscono. */
        fun of(bytes: ByteArray): ExifBlock? {
            val at = (0..minOf(16, bytes.size - 14)).firstOrNull { i ->
                val a = bytes[i].toInt()
                a == bytes[i + 1].toInt() && (a == 'I'.code && bytes[i + 2].toInt() == 42 && bytes[i + 3].toInt() == 0 || a == 'M'.code && bytes[i + 2].toInt() == 0 && bytes[i + 3].toInt() == 42)
            } ?: return null
            return ExifBlock(bytes.copyOfRange(at, bytes.size)).takeIf { it.first in 8..it.data.size - 6 && it.nextAt(it.first) + 4 <= it.data.size }
        }

        /** Dati nuovi, ancora senza niente. */
        fun empty() = ExifBlock(byteArrayOf('M'.code.toByte(), 'M'.code.toByte(), 0, 42, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0))

        /** L'orientamento [o] dopo aver girato la foto di [quarters] quarti in senso orario. */
        fun turned(o: Int, quarters: Int): Int {
            val round = if (o in intArrayOf(1, 6, 3, 8)) intArrayOf(1, 6, 3, 8) else intArrayOf(2, 7, 4, 5)
            return round[(round.indexOf(o).coerceAtLeast(0) + quarters) % 4]
        }
    }
}
