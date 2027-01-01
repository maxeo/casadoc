package net.maxeo.casadoc.soundedit

import android.content.Context
import net.maxeo.casadoc.convert.media.SoundReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.abs

/**
 * Quello che si sa di un audio dopo averlo letto tutto: quanto dura davvero, i picchi dell'onda ([PEAKS] al secondo, da 0 a 255), e ogni tanto un segno, che è un
 * attimo di suono col suo posto. Spostandosi in un MP3 o in un AAC non si sa mai dove si è di preciso: ritrovando un segno sì.
 */
class SoundMap(
    val rate: Int, val channels: Int, val frames: Long, val peaks: ByteArray, val marks: List<Mark>,
    /** Quanto è forte ogni [SoundLevels.STEP], come lo sente un orecchio, e quanta voce c'è: valori di [SoundLevels]. */
    val loud: ByteArray = ByteArray(0), val voice: ByteArray = ByteArray(0),
) {
    class Mark(val frame: Long, val sound: ShortArray)

    val length get() = frames * 1_000_000 / rate

    /** Il guadagno del volume uniforme, coi tempi del file. */
    val leveling by lazy { SoundLevels.even(loud) }

    fun write(to: OutputStream) = DataOutputStream(to).run {
        writeInt(VERSION)
        writeInt(rate)
        writeInt(channels)
        writeLong(frames)
        writeInt(peaks.size)
        write(peaks)
        for (b in listOf(loud, voice)) {
            writeInt(b.size)
            write(b)
        }
        writeInt(marks.size)
        for (m in marks) {
            writeLong(m.frame)
            m.sound.forEach { writeShort(it.toInt()) }
        }
        flush()
    }

    /** Raccoglie una [SoundMap] dai campioni, uno dopo l'altro. */
    class Maker(private val rate: Int, private val channels: Int) {
        private var frames = 0L
        private var peaks = ByteArray(6000)
        private var count = 0
        private var top = 0
        private val marks = ArrayList<Mark>()
        private val levels = SoundLevels.Meter(rate, channels)

        fun add(b: ShortArray, size: Int) {
            val n = size / channels
            levels.add(b, n)
            if (n >= MARK && frames >= (marks.lastOrNull()?.frame ?: 0) + EVERY * rate) {
                val m = ShortArray(MARK) { b[it * channels] }
                // nel silenzio un posto vale l'altro
                if (m.max() - m.min() > LOUD) marks += Mark(frames, m)
            }
            for (i in 0 until n) {
                // dove finisce il picco: così non si accumulano errori di arrotondamento
                if (frames >= (count + 1L) * rate / PEAKS) close()
                for (c in i * channels until (i + 1) * channels) top = maxOf(top, abs(b[c].toInt()))
                frames++
            }
        }

        private fun close() {
            if (count == peaks.size) peaks = peaks.copyOf(count * 2)
            peaks[count++] = (top shr 7).coerceAtMost(255).toByte()
            top = 0
        }

        fun end(): SoundMap {
            close()
            return SoundMap(rate, channels, frames, peaks.copyOf(count), marks, levels.loud(), levels.voice())
        }
    }

    companion object {
        const val PEAKS = 100
        internal const val MARK = 128
        private const val EVERY = 10L
        private const val LOUD = 200
        private const val VERSION = 2

        /** Lancia se non è una mappa scritta da [write]. */
        fun read(from: InputStream): SoundMap = DataInputStream(from).run {
            require(readInt() == VERSION)
            val (rate, channels) = readInt() to readInt()
            val frames = readLong()
            fun bytes() = ByteArray(readInt().also { require(it in 0..100_000_000) }).also(::readFully)
            val (peaks, loud, voice) = List(3) { bytes() }
            SoundMap(rate, channels, frames, peaks, List(readInt()) { Mark(readLong(), ShortArray(MARK) { readShort() }) }, loud, voice)
        }

        /** Legge tutto [file]; [step] ha a che punto è, da 0 a 1, e può lanciare per smettere. Bloccante, e lungo. */
        fun scan(context: Context, file: File, step: (Float) -> Unit): SoundMap = SoundReader(context, file).use { r ->
            var maker: Maker? = null
            var (done, rate) = 0L to 1
            r.stream(0, { f, c, _ -> maker = Maker(f, c); rate = f * c }) { b, n ->
                maker!!.add(b, n)
                done += n
                step(if (r.duration > 0) (done * 1e6f / rate / r.duration).coerceAtMost(1f) else 0f)
                true
            }
            maker!!.end()
        }

        /**
         * Dove sta [mark] in [b], che ha [n] fotogrammi, o -1 se non c'è o potrebbe stare in più di un posto: chi decodifica da un altro punto dà gli stessi campioni,
         * a meno di qualche unità.
         */
        internal fun find(mark: ShortArray, b: ShortArray, n: Int, channels: Int): Int {
            val bound = mark.sumOf { abs(it.toInt()) } / 50 + MARK * 3
            var (best, second, at) = Triple(Int.MAX_VALUE, Int.MAX_VALUE, -1)
            for (i in 0..n - MARK) {
                var cost = 0
                var j = 0
                while (j < MARK && cost <= bound) {
                    cost += abs(mark[j] - b[(i + j) * channels])
                    j++
                }
                if (cost > bound) continue
                if (cost < best) {
                    second = best
                    best = cost
                    at = i
                } else if (cost < second) second = cost
            }
            return if (at >= 0 && second / 2 > best + 16) at else -1
        }
    }
}

/**
 * I campioni di un file, da qualunque punto. Con la sua [map] si comincia da lì vicino e ci si mette a posto su un segno; dove non si riesce si legge dall'inizio, o
 * se non serve essere [exact] ci si fida dei tempi del file.
 */
class FileSource(private val context: Context, private val file: File, override val map: SoundMap?, private val exact: Boolean) : SoundSource {
    override val rate: Int
    override val channels: Int

    init {
        if (map != null) {
            rate = map.rate
            channels = map.channels
        } else {
            // quelli veri li dice solo chi decodifica
            var found = 0 to 0
            SoundReader(context, file).use { r -> r.stream(0, { f, c, _ -> found = f to c }) { _, _ -> false } }
            rate = found.first
            channels = found.second
        }
    }

    private var lost = false

    override fun read(from: Long, take: (ShortArray, Int) -> Boolean) {
        if (from > NEAR * rate && !(exact && lost)) {
            if (jump(from, take)) return
            lost = true
        }
        stream(0, from, { 0 }, take)
    }

    private fun jump(from: Long, take: (ShortArray, Int) -> Boolean): Boolean {
        val mark = map?.marks?.lastOrNull { it.frame <= from }
        if (mark == null) {
            if (exact) return false
            return stream((from * 1_000_000 / rate - BEFORE).coerceAtLeast(0), from, { it * rate / 1_000_000 }, take)
        }
        val window = (if (file.extension.lowercase() in LOOSE) WIDE else NARROW) * rate / 1000
        val seek = ((mark.frame - window) * 1_000_000 / rate - BEFORE).coerceAtLeast(0)
        var guess = 0L
        var (held, seen) = ShortArray((2 * window.toInt() + SoundMap.MARK) * channels) to 0L
        var size = 0
        var base: Long? = null
        var found = true
        fun pass(b: ShortArray, offset: Int, frames: Int, at: Long) = pass(b, offset, frames, at, from, take)
        SoundReader(context, file).use { r ->
            r.stream(seek, { _, _, time -> guess = time * rate / 1_000_000 }) { b, count ->
                val n = count / channels
                base?.let { start -> return@stream pass(b, 0, n, start + seen).also { seen += n } }
                // si tiene solo quello che sta intorno a dove dovrebbe essere il segno
                val skip = (mark.frame - window - guess - seen).coerceIn(0, n.toLong()).toInt()
                val kept = minOf(n - skip, held.size / channels - size)
                System.arraycopy(b, skip * channels, held, size * channels, kept * channels)
                size += kept
                seen += n
                if (size < held.size / channels) return@stream true
                val first = seen - n + skip + kept - size
                val at = SoundMap.find(mark.sound, held, size, channels)
                if (at < 0 && exact) {
                    found = false
                    return@stream false
                }
                val start = if (at < 0) guess else mark.frame - first - at
                base = start
                pass(held, 0, size, start + first) && pass(b, (skip + kept) * channels, n - skip - kept, start + seen - n + skip + kept)
            }
        }
        if (base == null && found) {
            // il file è finito prima: il segno è vicino alla fine
            val at = SoundMap.find(mark.sound, held, size, channels)
            if (at < 0 && exact) return false
            val first = seen - size
            pass(held, 0, size, if (at < 0) guess + first else mark.frame - at)
        }
        return found
    }

    private fun stream(seek: Long, from: Long, first: (Long) -> Long, take: (ShortArray, Int) -> Boolean): Boolean {
        var at = 0L
        SoundReader(context, file).use { r ->
            r.stream(seek, { _, _, time -> at = first(time) }) { b, count -> pass(b, 0, count / channels, at, from, take).also { at += count / channels } }
        }
        return true
    }

    // da [at] in poi, solo quello che viene dopo [from]
    private fun pass(b: ShortArray, offset: Int, frames: Int, at: Long, from: Long, take: (ShortArray, Int) -> Boolean): Boolean {
        val skip = (from - at).coerceIn(0, frames.toLong()).toInt()
        if (skip == frames) return true
        if (offset + skip > 0) System.arraycopy(b, offset + skip * channels, b, 0, (frames - skip) * channels)
        return take(b, (frames - skip) * channels)
    }

    private companion object {
        /** Fin qui, in secondi, si legge dall'inizio. */
        const val NEAR = 12L

        /** Quanto prima si comincia, perché il decodificatore entri a regime. */
        const val BEFORE = 500_000L

        /** Di quanto può sbagliare il tempo che dice il file, in millisecondi: negli MP3 è una stima. */
        const val NARROW = 300L
        const val WIDE = 3_000L
        val LOOSE = setOf("mp3", "mp2", "aac", "amr", "adts")
    }
}
