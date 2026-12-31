package net.maxeo.casadoc.photoedit

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.stream.IntStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * I punti di un livello, o di una maschera, in un file che non cambia più: a riquadri compressi, alla misura vera ([level] 0) e poi sempre
 * dimezzata, così di una foto di 50 megapixel si legge solo quello che serve. Un colore è un Int con rosso, verde, blu e trasparenza dal byte
 * più basso, non moltiplicati (come in [net.maxeo.casadoc.retouch.LookTable]); in una maschera ([channels] 1) c'è solo il primo.
 *
 * Un file fatto cambiandone un altro contiene solo i riquadri nuovi, e per gli altri dice in quale file stanno.
 */
class PixelFile private constructor(val width: Int, val height: Int, val channels: Int, private val levels: List<Array<Tile>>, internal val files: List<String>) {
    /** Dove sta un riquadro: il file, da quale byte e quanti; con [size] 0 è tutto di un colore, scritto in [at]. */
    internal class Tile(val file: Int, val at: Long, val size: Int)

    val levelCount get() = levels.size
    fun widthAt(level: Int) = half(width, level)
    fun heightAt(level: Int) = half(height, level)

    /** Le colonne e le righe di riquadri fuori dalle quali è tutto trasparente; null se lo è dappertutto. */
    internal fun drawn(): Pair<IntRange, IntRange>? {
        val across = tiles(width)
        val full = levels[0].indices.filter { i -> levels[0][i].let { it.size != 0 || it.at != 0L } }
        if (full.isEmpty()) return null
        return full.minOf { it % across }..full.maxOf { it % across } to full.first() / across..full.last() / across
    }

    internal fun tile(level: Int, x: Int, y: Int) = levels[level][y * tiles(widthAt(level)) + x]

    companion object {
        const val SIDE = 512
        private const val MAGIC = 0x43445058
        private const val MOST = 300_000
        private const val MOST_FILES = 100_000

        internal fun half(size: Int, level: Int): Int {
            var s = size
            repeat(level) { s = (s + 1) / 2 }
            return s
        }

        internal fun tiles(size: Int) = (size + SIDE - 1) / SIDE

        internal fun levelsOf(width: Int, height: Int): Int {
            var n = 1
            while (maxOf(half(width, n - 1), half(height, n - 1)) > SIDE) n++
            return n
        }

        /** Senza riquadri né riduzioni: i punti li ha chi la chiede. */
        internal fun loose(width: Int, height: Int, name: String, channels: Int = 1) = PixelFile(width, height, channels, listOf(emptyArray()), listOf(name))

        internal fun read(file: File): PixelFile = RandomAccessFile(file, "r").use { f ->
            if (f.length() < 12) throw IOException("file dei punti")
            f.seek(f.length() - 12)
            val at = f.readLong()
            if (f.readInt() != MAGIC || at !in 0..f.length() - 12) throw IOException("file dei punti")
            f.seek(at)
            val bytes = ByteArray((f.length() - 12 - at).toInt()).also(f::readFully)
            DataInputStream(bytes.inputStream()).use { d ->
                val (width, height, channels) = List(3) { d.readInt() }
                // il file può arrivare da fuori: le misure devono stare in quello che c'è
                if (width !in 1..MOST || height !in 1..MOST || channels != 1 && channels != 4 || tiles(width).toLong() * tiles(height) * 16 > bytes.size) throw IOException("file dei punti")
                val files = d.readInt().let { n -> if (n !in 1..MOST_FILES) throw IOException("file dei punti") else List(n) { d.readUTF() } }
                PixelFile(width, height, channels, List(levelsOf(width, height)) { l ->
                    Array(tiles(half(width, l)) * tiles(half(height, l))) {
                        val t = Tile(d.readInt(), d.readLong(), d.readInt())
                        // con misura zero la posizione è un colore; di quelli negli altri file si sa solo quando si leggono
                        if (t.file !in files.indices || t.size < 0 || t.size > SIDE * SIDE * 5 + 1000 || t.size > 0 && (t.at < 0 || files[t.file].isEmpty() && t.at + t.size > at)) throw IOException("file dei punti")
                        t
                    }
                }, files.map { it.ifEmpty { file.name } })
            }
        }

        internal fun finish(out: RandomAccessFile, width: Int, height: Int, channels: Int, levels: List<Array<Tile?>>, others: List<String>) {
            val index = ByteArrayOutputStream()
            DataOutputStream(index).run {
                writeInt(width)
                writeInt(height)
                writeInt(channels)
                writeInt(others.size + 1)
                writeUTF("")
                others.forEach(::writeUTF)
                for (l in levels) for (t in l) {
                    writeInt(t!!.file)
                    writeLong(t.at)
                    writeInt(t.size)
                }
            }
            val at = out.length()
            out.seek(at)
            out.write(index.toByteArray())
            out.writeLong(at)
            out.writeInt(MAGIC)
        }

        /** Un riquadro di [w] × [h] compresso; null se è tutto del colore del primo punto. */
        internal fun pack(pixels: IntArray, w: Int, h: Int, channels: Int): ByteArray? {
            val count = w * h
            var i = 1
            while (i < count && pixels[i] == pixels[0]) i++
            if (i == count) return null
            val raw = ByteArray(count * channels)
            var n = 0
            // la differenza dal punto a sinistra si comprime molto meglio
            for (y in 0 until h) {
                var before = 0
                for (x in 0 until w) {
                    val p = pixels[y * w + x]
                    for (c in 0 until channels) raw[n++] = ((p ushr c * 8) - (before ushr c * 8)).toByte()
                    before = p
                }
            }
            val deflater = Deflater(Deflater.BEST_SPEED)
            try {
                deflater.setInput(raw)
                deflater.finish()
                val out = ByteArrayOutputStream(raw.size / 2)
                val part = ByteArray(1 shl 16)
                while (!deflater.finished()) out.write(part, 0, deflater.deflate(part))
                return out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        internal fun unpack(data: ByteArray, w: Int, h: Int, channels: Int): IntArray {
            val raw = ByteArray(w * h * channels)
            val inflater = Inflater()
            try {
                inflater.setInput(data)
                var n = 0
                while (n < raw.size) n += inflater.inflate(raw, n, raw.size - n).also { if (it == 0) throw IOException("riquadro rovinato") }
            } finally {
                inflater.end()
            }
            val out = IntArray(w * h)
            var n = 0
            for (y in 0 until h) {
                var before = 0
                for (x in 0 until w) {
                    var p = 0
                    for (c in 0 until channels) p = p or (((before ushr c * 8) + raw[n++] and 255) shl c * 8)
                    out[y * w + x] = p
                    before = p
                }
            }
            return out
        }

        /** Quattro punti in uno: i colori contano per quanto si vedono. */
        internal fun middle(a: Int, b: Int, c: Int, d: Int, channels: Int): Int {
            if (a == b && a == c && a == d) return a
            if (channels == 1) return (a + b + c + d + 2) / 4
            val (wa, wb, wc, wd) = listOf4(a ushr 24, b ushr 24, c ushr 24, d ushr 24)
            val sum = wa + wb + wc + wd
            if (sum == 0) return 0
            if (sum == 1020) return part(a, b, c, d, 0) or part(a, b, c, d, 8) or part(a, b, c, d, 16) or (255 shl 24)
            var out = (sum + 2) / 4 shl 24
            for (s in 0..16 step 8) out = out or (((a ushr s and 255) * wa + (b ushr s and 255) * wb + (c ushr s and 255) * wc + (d ushr s and 255) * wd + sum / 2) / sum shl s)
            return out
        }

        private class Four(val a: Int, val b: Int, val c: Int, val d: Int) {
            operator fun component1() = a
            operator fun component2() = b
            operator fun component3() = c
            operator fun component4() = d
        }

        private fun listOf4(a: Int, b: Int, c: Int, d: Int) = Four(a, b, c, d)
        private fun part(a: Int, b: Int, c: Int, d: Int, s: Int) = ((a ushr s and 255) + (b ushr s and 255) + (c ushr s and 255) + (d ushr s and 255) + 2) / 4 shl s
    }
}

/** I punti di un'immagine che sta solo in memoria. */
internal class LoosePixels(val file: PixelFile, val data: IntArray)

/** La cartella coi punti di un'immagine aperta. Si può usare da più thread. */
class PixelStore(val folder: File) : Closeable {
    private val open = ConcurrentHashMap<String, PixelFile>()
    private val channels = ConcurrentHashMap<String, FileChannel>()

    // gli ultimi riquadri letti: a strisce, gli stessi servono più volte
    private val recent = object : LinkedHashMap<String, IntArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntArray>) = size > RECENT
    }

    // le maschere delle pennellate in corso: vivono un momento, solo in memoria
    private val loose = HashMap<String, WeakReference<LoosePixels>>()
    private var made = 0

    /** Una maschera piccola, o un'immagine, che resta in memoria, finché c'è chi usa il suo [PixelRef]. */
    fun loose(width: Int, height: Int, data: IntArray, channels: Int = 1): PixelRef = synchronized(loose) {
        val name = "loose-${made++}"
        loose.values.removeIf { it.get() == null }
        val points = LoosePixels(PixelFile.loose(width, height, name, channels), data)
        loose[name] = WeakReference(points)
        PixelRef(name, width, height).also { it.held = points }
    }

    private fun loose(name: String) = if (name.startsWith("loose-")) synchronized(loose) { loose[name]?.get() ?: throw IOException("maschera passata") } else null

    fun file(ref: PixelRef): PixelFile = ref.held?.file ?: file(ref.name)

    fun file(name: String): PixelFile = loose(name)?.file ?: open.getOrPut(name) { PixelFile.read(where(name)) }

    private fun channel(name: String) = channels.getOrPut(name) { RandomAccessFile(where(name), "r").channel }

    @Volatile private var guest: File? = null
    private fun where(name: String) = File(folder, name).let { f -> guest?.takeIf { !f.isFile }?.let { File(it, name) } ?: f }

    /** Finché dura [block] si disegnano anche i livelli coi punti nella cartella di passaggio [other]. */
    internal fun <T> lending(other: PixelStore, block: () -> T): T {
        guest = other.folder
        try {
            return block()
        } finally {
            guest = null
            for (name in open.keys + channels.keys) if (!File(folder, name).isFile) {
                open.remove(name)
                channels.remove(name)?.close()
            }
        }
    }

    private fun tile(p: PixelFile, level: Int, x: Int, y: Int, w: Int, h: Int): IntArray {
        val t = p.tile(level, x, y)
        if (t.size == 0) return IntArray(w * h).also { if (t.at != 0L) it.fill(t.at.toInt()) }
        val key = "${p.files[t.file]}:${t.at}"
        synchronized(recent) { recent[key] }?.let { return it }
        if (t.size !in 1..w * h * 5 + 1000) throw IOException("riquadro rovinato")
        val data = ByteBuffer.allocate(t.size)
        val channel = channel(p.files[t.file])
        while (data.hasRemaining()) if (channel.read(data, t.at + data.position()) < 0) throw IOException("fine dei punti")
        return PixelFile.unpack(data.array(), w, h, p.channels).also { synchronized(recent) { recent[key] = it } }
    }

    /** I punti di [ref] ridotti [level] volte a metà, da ([left], [top]) per [w] × [h]; fuori dall'immagine c'è [outside]. */
    fun read(ref: PixelRef, level: Int, left: Int, top: Int, w: Int, h: Int, into: IntArray = IntArray(w * h), outside: Int = 0): IntArray {
        val p = file(ref)
        val (pw, ph) = p.widthAt(level) to p.heightAt(level)
        val (l, t, r, b) = listOf(maxOf(0, left), maxOf(0, top), minOf(pw, left + w), minOf(ph, top + h))
        if (l > left || t > top || r < left + w || b < top + h) into.fill(outside, 0, w * h)
        if (l >= r || t >= b) return into
        (ref.held ?: loose(ref.name))?.data?.let { data ->
            for (row in t until b) System.arraycopy(data, row * pw + l, into, (row - top) * w + l - left, r - l)
            return into
        }
        val s = PixelFile.SIDE
        val places = (t / s..(b - 1) / s).flatMap { y -> (l / s..(r - 1) / s).map { it to y } }
        val work = { i: Int ->
            val (x, y) = places[i]
            val tw = minOf(s, pw - x * s)
            val from = maxOf(l, x * s)
            val to = minOf(r, x * s + tw)
            val rows = maxOf(t, y * s) until minOf(b, y * s + s)
            val whole = p.tile(level, x, y)
            // un riquadro di un colore solo non serve costruirlo: nelle maschere lo sono quasi tutti
            if (whole.size == 0) for (row in rows) ((row - top) * w - left).let { into.fill(whole.at.toInt(), it + from, it + to) }
            else tile(p, level, x, y, tw, minOf(s, ph - y * s)).let { pixels -> for (row in rows) System.arraycopy(pixels, (row - y * s) * tw + from - x * s, into, (row - top) * w + from - left, to - from) }
        }
        if (places.size == 1) work(0) else IntStream.range(0, places.size).parallel().forEach(work)
        return into
    }

    /** Un file nuovo di [width] × [height] punti, da riempire dall'alto. */
    fun create(width: Int, height: Int, channels: Int = 4) = PixelWriter(this, width, height, channels)

    /** Come [of], con [data] punti già in memoria. */
    fun create(width: Int, height: Int, data: IntArray, channels: Int = 4): PixelRef = create(width, height, channels).use {
        it.rows(data, height)
        it.finish()
    }

    /** Un'immagine tutta trasparente, che non occupa quasi niente. */
    fun blank(width: Int, height: Int): PixelRef {
        val name = newName()
        RandomAccessFile(File(folder, name), "rw").use { out ->
            PixelFile.finish(out, width, height, 4, List(PixelFile.levelsOf(width, height)) { l -> Array(PixelFile.tiles(PixelFile.half(width, l)) * PixelFile.tiles(PixelFile.half(height, l))) { PixelFile.Tile(0, 0, 0) } }, emptyList())
        }
        return PixelRef(name, width, height)
    }

    /**
     * [ref] con dei riquadri diversi: per ognuno di [places] (colonna e riga) [change] riceve i punti che ci sono, larghi [PixelFile.SIDE] o meno sul
     * bordo, e li cambia sul posto. Gli altri riquadri restano dove sono.
     */
    fun patch(ref: PixelRef, places: Collection<Pair<Int, Int>>, change: (x: Int, y: Int, w: Int, h: Int, pixels: IntArray) -> Unit): PixelRef {
        val old = file(ref)
        val s = PixelFile.SIDE
        val name = newName()
        val target = File(folder, name)
        var clear = ref.clear
        try {
            RandomAccessFile(target, "rw").use { out ->
                // il file nuovo è il numero 0, quelli di prima vengono dopo
                val levels = List(old.levelCount) { l -> Array<PixelFile.Tile?>(PixelFile.tiles(old.widthAt(l)) * PixelFile.tiles(old.heightAt(l))) { i -> old.tile(l, i % PixelFile.tiles(old.widthAt(l)), i / PixelFile.tiles(old.widthAt(l))).let { PixelFile.Tile(it.file + 1, it.at, it.size) } } }
                var fresh = places.distinct().associateWith { (x, y) ->
                    val (w, h) = minOf(s, old.width - x * s) to minOf(s, old.height - y * s)
                    tile(old, 0, x, y, w, h).copyOf().also { change(x, y, w, h, it) }
                }
                if (old.channels == 4 && !clear) clear = fresh.values.any { t -> t.any { it ushr 24 != 255 } }
                for (l in levels.indices) {
                    val (pw, ph) = old.widthAt(l) to old.heightAt(l)
                    for ((at, pixels) in fresh) {
                        val packed = PixelFile.pack(pixels, minOf(s, pw - at.first * s), minOf(s, ph - at.second * s), old.channels)
                        levels[l][at.second * PixelFile.tiles(pw) + at.first] = if (packed == null) PixelFile.Tile(0, pixels[0].toLong(), 0) else PixelFile.Tile(0, out.length(), packed.size).also {
                            out.seek(it.at)
                            out.write(packed)
                        }
                    }
                    if (l == levels.lastIndex) break
                    // il livello dopo si rifà solo sopra i riquadri cambiati
                    val (nw, nh) = old.widthAt(l + 1) to old.heightAt(l + 1)
                    val below = fresh
                    fresh = below.keys.map { it.first / 2 to it.second / 2 }.distinct().associateWith { (x, y) ->
                        val (w, h) = minOf(s, nw - x * s) to minOf(s, nh - y * s)
                        val now = tile(old, l + 1, x, y, w, h).copyOf()
                        for (qy in 0..1) for (qx in 0..1) {
                            val from = below[x * 2 + qx to y * 2 + qy] ?: continue
                            val (fw, fh) = minOf(s, pw - (x * 2 + qx) * s) to minOf(s, ph - (y * 2 + qy) * s)
                            for (py in 0 until (fh + 1) / 2) for (px in 0 until (fw + 1) / 2) {
                                val (x1, y1) = minOf(px * 2 + 1, fw - 1) to minOf(py * 2 + 1, fh - 1)
                                now[(qy * s / 2 + py) * w + qx * s / 2 + px] = PixelFile.middle(from[py * 2 * fw + px * 2], from[py * 2 * fw + x1], from[y1 * fw + px * 2], from[y1 * fw + x1], old.channels)
                            }
                        }
                        now
                    }
                }
                PixelFile.finish(out, old.width, old.height, old.channels, levels, old.files)
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return PixelRef(name, ref.width, ref.height, clear)
    }

    /** Il file di [ref] che non ha bisogno di altri: lui stesso, o una copia in [folder]. */
    fun single(ref: PixelRef, folder: File): File {
        val p = file(ref.name)
        if (p.files.size == 1) return File(this.folder, ref.name)
        return PixelStore(folder).use { other ->
            other.create(p.width, p.height, p.channels).use { w ->
                for (top in 0 until p.height step PixelFile.SIDE) minOf(PixelFile.SIDE, p.height - top).let { n -> w.rows(read(ref, 0, 0, top, p.width, n), n) }
                File(folder, w.finish().name)
            }
        }
    }

    /** Fa suo un file di punti arrivato da fuori, che [write] scrive, dopo aver controllato che sia davvero [ref]. */
    fun adopt(ref: PixelRef, write: (File) -> Unit): PixelRef {
        val name = newName()
        val target = File(folder, name)
        try {
            write(target)
            val p = PixelFile.read(target)
            if (p.width != ref.width || p.height != ref.height || p.files != listOf(name)) throw IOException("punti di un altro")
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return ref.copy(name = name)
    }

    /** Tiene solo i file che servono a [names], e quelli a cui portano. */
    fun keep(names: Collection<String>) {
        val used = HashSet<String>()
        for (n in names) runCatching { used += n; used += file(n).files }
        for (f in folder.listFiles().orEmpty()) if (f.name.endsWith(EXTENSION) && f.name !in used) {
            open.remove(f.name)
            channels.remove(f.name)?.close()
            f.delete()
        }
    }

    internal fun newName(): String {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cartella dei punti")
        return UUID.randomUUID().toString() + EXTENSION
    }

    override fun close() {
        channels.values.forEach { it.close() }
        channels.clear()
        open.clear()
        synchronized(recent) { recent.clear() }
    }

    private companion object {
        const val RECENT = 24
        const val EXTENSION = ".px"
    }
}

/** Scrive un [PixelFile] a strisce dall'alto; se non si arriva a [finish] il file si butta. */
class PixelWriter internal constructor(private val store: PixelStore, val width: Int, val height: Int, private val channels: Int) : Closeable {
    private val name = store.newName()
    private val target = File(store.folder, name)
    private val out = RandomAccessFile(target, "rw")
    private var done = false
    private var clear = false
    private var at = 0L

    /** Un livello: raccoglie una fila di riquadri per volta, e passa le righe dimezzate a quello dopo. */
    private inner class Floor(private val level: Int) {
        val w = PixelFile.half(width, level)
        val h = PixelFile.half(height, level)
        val tiles = arrayOfNulls<PixelFile.Tile>(PixelFile.tiles(w) * PixelFile.tiles(h))
        private val band = IntArray(w * minOf(PixelFile.SIDE, h))
        private var row = 0
        private val next = if (level + 1 < PixelFile.levelsOf(width, height)) Floor(level + 1) else null

        fun all(): List<Array<PixelFile.Tile?>> = listOf(tiles) + next?.all().orEmpty()

        fun rows(pixels: IntArray, count: Int) {
            var y = 0
            while (y < count) {
                val inside = row % PixelFile.SIDE
                val n = minOf(count - y, PixelFile.SIDE - inside, h - row)
                if (n <= 0) return
                System.arraycopy(pixels, y * w, band, inside * w, n * w)
                row += n
                y += n
                if (row % PixelFile.SIDE == 0 || row == h) flush()
            }
        }

        private fun flush() {
            val s = PixelFile.SIDE
            val line = (row - 1) / s
            val rows = row - line * s
            val across = PixelFile.tiles(w)
            val packed = arrayOfNulls<ByteArray>(across)
            val first = IntArray(across)
            IntStream.range(0, across).parallel().forEach { x ->
                val tw = minOf(s, w - x * s)
                val t = IntArray(tw * rows)
                for (y in 0 until rows) System.arraycopy(band, y * w + x * s, t, y * tw, tw)
                first[x] = t[0]
                packed[x] = PixelFile.pack(t, tw, rows, channels)
            }
            for (x in 0 until across) {
                val p = packed[x]
                tiles[line * across + x] = if (p == null) PixelFile.Tile(0, first[x].toLong(), 0) else PixelFile.Tile(0, at, p.size).also {
                    out.write(p)
                    at += p.size
                }
            }
            val n = next ?: return
            val half = IntArray(n.w * ((rows + 1) / 2))
            IntStream.range(0, (rows + 1) / 2).parallel().forEach { y ->
                val a = y * 2 * w
                val b = minOf(y * 2 + 1, rows - 1) * w
                for (x in 0 until n.w) minOf(x * 2 + 1, w - 1).let { x1 -> half[y * n.w + x] = PixelFile.middle(band[a + x * 2], band[a + x1], band[b + x * 2], band[b + x1], channels) }
            }
            n.rows(half, (rows + 1) / 2)
        }

        val full get() = row == h
    }

    private val ground = Floor(0)

    fun rows(pixels: IntArray, count: Int) {
        if (channels == 4 && !clear) for (i in 0 until width * count) if (pixels[i] ushr 24 != 255) {
            clear = true
            break
        }
        ground.rows(pixels, count)
    }

    fun finish(): PixelRef {
        if (!ground.full) throw IOException("righe mancanti")
        PixelFile.finish(out, width, height, channels, ground.all(), emptyList())
        out.close()
        done = true
        return PixelRef(name, width, height, clear)
    }

    override fun close() {
        if (done) return
        out.close()
        target.delete()
    }
}
