package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.video.sound.Biquad
import net.maxeo.casadoc.video.sound.DuckCurve
import net.maxeo.casadoc.video.sound.VoiceMeter
import java.io.File
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** Quanto è forte un audio, [STEP] microsecondi per volta: serve a uniformare il volume, a trovare le pause e a sapere quando qualcuno parla. Un valore è un byte: mezzi decibel da [LOW] in su. */
object SoundLevels {
    const val STEP = VoiceMeter.STEP
    const val LOW = VoiceMeter.SILENCE

    /** Il livello a cui si porta il volume uniforme, in LUFS: quello dei podcast. */
    const val TARGET = -16f

    fun db(b: Byte) = (b.toInt() and 255) / 2f + LOW
    private fun byte(db: Float) = ((db - LOW) * 2).roundToInt().coerceIn(0, 255).toByte()
    private fun db(energy: Double) = if (energy <= 1e-12) LOW else (10 * log10(energy)).toFloat()

    /** Misura un suono mentre lo si legge: il livello pesato come nella ITU-R BS.1770, e quello nella banda della voce. */
    class Meter(private val rate: Int, private val channels: Int) {
        // quella della norma è a 1681,97 Hz, contati da un altro punto della salita
        private val shelf = Biquad.highShelf(rate, channels, 1499.06, 4.0)
        private val deep = Biquad.highPass(rate, channels, 38.135, .5)
        private val speech = VoiceMeter(rate)
        private var mono = FloatArray(0)
        private var loud = ByteArray(3000)
        private var count = 0
        private var sum = 0.0
        private var inside = 0
        private var seen = 0L

        fun add(b: ShortArray, frames: Int) {
            if (mono.size < frames) mono = FloatArray(frames)
            for (i in 0 until frames) {
                var all = 0f
                for (c in 0 until channels) {
                    val x = b[i * channels + c] / 32768f
                    all += x
                    val y = deep.process(shelf.process(x, c), c)
                    sum += y * y
                }
                mono[i] = all / channels
                inside++
                if (++seen >= (count + 1L) * rate * STEP / 1_000_000) close()
            }
            speech.add(mono, 0, frames)
        }

        private fun close() {
            if (count == loud.size) loud = loud.copyOf(count * 2)
            // un canale solo si sente da tutte e due le parti
            loud[count++] = byte(db(sum / inside * if (channels == 1) 2 else 1) - .691f)
            sum = 0.0
            inside = 0
        }

        fun loud(): ByteArray = loud.copyOf(count)
        fun voice() = speech.levels().let { l -> ByteArray(l.size) { byte(l[it]) } }
    }

    /**
     * Il guadagno, ogni [EVERY], che porta a [TARGET] chi parla piano e chi parla forte. Si guarda quanto è forte nei secondi intorno, senza contare le pause: lì
     * vale quello di chi sta intorno, così il fruscio non viene su.
     */
    fun even(loud: ByteArray): DuckCurve {
        val per = (EVERY / STEP).toInt()
        val energy = DoubleArray((loud.size + per - 1) / per) { i -> (i * per until minOf(loud.size, (i + 1) * per)).map { 10.0.pow(db(loud[it]) / 10.0) }.average() }
        val usual = mean(energy.filter { db(it) > QUIETEST }) ?: return DuckCurve(EVERY, FloatArray(0))
        // chi parla molto più piano degli altri non è una pausa: le pause sono poco sopra il fruscio, che è il decimo più quieto
        val hiss = db(energy.sorted()[energy.size / 10])
        val gate = maxOf(QUIETEST, minOf(usual - BELOW, hiss + OVER))
        val spoken = BooleanArray(energy.size) { db(energy[it]) > gate }
        // le somme fin lì: la media di un tratto è una sottrazione
        val (sums, counts) = DoubleArray(energy.size + 1) to IntArray(energy.size + 1)
        for (i in energy.indices) {
            sums[i + 1] = sums[i] + if (spoken[i]) energy[i] else 0.0
            counts[i + 1] = counts[i] + if (spoken[i]) 1 else 0
        }
        val gains = FloatArray(energy.size) { i ->
            val (a, b) = maxOf(0, i - AROUND) to minOf(energy.size, i + AROUND + 1)
            if (counts[b] == counts[a]) Float.NaN else (TARGET - db((sums[b] - sums[a]) / (counts[b] - counts[a]))).coerceIn(-MOST, MOST)
        }
        fill(gains)
        // quello che ne esce, tutto insieme, deve stare davvero lì
        val rest = TARGET - (mean(energy.indices.filter { spoken[it] }.map { energy[it] * 10.0.pow(gains[it] / 10.0) }) ?: TARGET)
        return DuckCurve(EVERY, FloatArray(gains.size) { 10f.pow((gains[it] + rest.coerceIn(-3f, 3f)) / 20) })
    }

    private fun mean(all: List<Double>) = if (all.isEmpty()) null else db(all.average())

    // dove nessuno parla si va piano dal valore di prima a quello di dopo
    private fun fill(g: FloatArray) {
        var i = 0
        while (i < g.size) {
            if (!g[i].isNaN()) {
                i++
                continue
            }
            var j = i
            while (j < g.size && g[j].isNaN()) j++
            val (a, b) = g.getOrNull(i - 1) to g.getOrNull(j)
            for (k in i until j) g[k] = if (a != null && b != null) a + (b - a) * (k - i + 1) / (j - i + 1) else a ?: b ?: 0f
            i = j
        }
    }

    private const val EVERY = 100_000L

    /** Un secondo e mezzo prima, e dopo. */
    private const val AROUND = 15
    private const val MOST = 18f
    private const val QUIETEST = -60f
    private const val BELOW = 18f
    private const val OVER = 12f
}

/** Le pause di un audio: i tratti in cui per un po' non si sente niente. */
object SoundPauses {
    /** Sotto quanto è silenzio, in decibel, e quanto deve durare. */
    val FLOOR = -60f..-20f
    val LEAST = 300_000L..10_000_000L

    /** Quanto silenzio resta prima e dopo, perché le parole non si attacchino. */
    const val KEPT = 150_000L

    /** Un avanzo così corto, in cima o in fondo, è l'eco di quello che c'era prima del taglio. */
    private const val EDGE = 40_000L

    /** I file dei pezzi si conoscono tutti. */
    fun ready(p: SoundProject, maps: (File) -> SoundMap?) = p.pieces.all { it.quiet || maps(it.file) != null }

    /** I tratti da togliere da [p], o dal solo pezzo [piece]: quelli più piano di [floor] per almeno [least]. Dei file che ancora non si conoscono non si sa niente. */
    fun find(p: SoundProject, maps: (File) -> SoundMap?, floor: Float, least: Long, piece: String? = null): List<LongRange> {
        val out = ArrayList<LongRange>()
        fun add(from: Long, to: Long) {
            // una pausa può continuare nel pezzo dopo
            val last = out.lastOrNull()
            if (last != null && from <= last.last) out[out.lastIndex] = last.first..to else out += from..to
        }
        p.pieces.forEachIndexed { i, x ->
            if (x.quiet || piece != null && x.id != piece) return@forEachIndexed
            val loud = maps(x.file)?.loud ?: return@forEachIndexed
            fun at(time: Long) = if (time >= x.end) p.starts[i + 1] else p.starts[i] + x.heard(maxOf(0, time - x.start))
            var from = -1L
            for (n in x.start / SoundLevels.STEP..(x.end - 1) / SoundLevels.STEP) {
                val still = SoundLevels.db(loud.getOrElse(n.toInt()) { 0 }) + x.gain < floor
                if (still && from < 0) from = n * SoundLevels.STEP
                if (!still && from >= 0) {
                    add(at(from), at(n * SoundLevels.STEP))
                    from = -1
                }
            }
            if (from >= 0) add(at(from), p.starts[i + 1])
        }
        return out.filter { it.last - it.first >= least }.map { r -> (if (r.first <= EDGE) 0 else r.first + KEPT)..(if (r.last >= p.length - EDGE) p.length else r.last - KEPT) }.filter { it.last - it.first >= SoundEdits.SHORTEST }
    }
}
