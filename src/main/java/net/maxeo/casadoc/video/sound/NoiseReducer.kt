package net.maxeo.casadoc.video.sound

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * Riduzione del rumore spettrale: STFT con finestra di Hann sovrapposta al 75%, rumore stimato da solo col minimo della potenza
 * lisciata degli ultimi ~1,5 s (minimum statistics) e guadagno di Wiener «decision-directed», che liscia nel tempo e non lascia
 * il rumore musicale, con un pavimento per non svuotare il suono.
 *
 * Latenza netta zero: ciò che esce è allineato a ciò che entra. All'inizio escono meno fotogrammi di quanti ne entrano (al massimo
 * [latency] restano dentro) e [finish] restituisce la coda, così in tutto escono tanti fotogrammi quanti ne sono entrati.
 */
class NoiseReducer(val sampleRate: Int, val channels: Int) {
    private val size = Integer.highestOneBit((sampleRate * .03).toInt().coerceIn(64, 8192))
    private val hop = size / 4
    private val bins = size / 2 + 1

    /** Il ritardo interno, che si recupera scartando l'inizio. */
    private val delay = size - hop

    /** Al massimo quanti fotogrammi restano dentro, e quindi escono da [finish]. */
    val latency = size - 1

    private val fft = Fft(size)
    private val window = FloatArray(size) { val s = sin(PI * it / size); (s * s).toFloat() }
    private val re = FloatArray(size)
    private val im = FloatArray(size)
    private val input = Array(channels) { FloatArray(size) }
    private val overlap = Array(channels) { FloatArray(size) }
    private var fill = 0
    private var skip = 0
    private var steps = 0L
    private var taken = 0L
    private var given = 0L

    private val hopSeconds = hop.toDouble() / sampleRate
    private val smooth = exp(-hopSeconds / .03).toFloat()
    private val subLength = ceil(WINDOW_SECONDS / hopSeconds / SUBWINDOWS).toInt().coerceAtLeast(1)
    private val power = Array(channels) { FloatArray(bins) }
    private val subMin = Array(channels) { FloatArray(bins) }
    private val mins = Array(channels) { Array(SUBWINDOWS) { FloatArray(bins) } }
    private val lowest = Array(channels) { FloatArray(bins) }
    private val noise = Array(channels) { FloatArray(bins) }
    private val clean = Array(channels) { FloatArray(bins) }
    private val primed = BooleanArray(channels)
    private val subCount = IntArray(channels)
    private val subAt = IntArray(channels)
    private val spectrum = FloatArray(bins)

    // sotto i 400 Hz si toglie di più: lì il rumore (rimbombo, vento, ronzio) cambia lento e il minimo lo sottostima
    private val over = FloatArray(bins) {
        val f = it.toDouble() * sampleRate / size
        when {
            f <= LOW_FROM -> LOW_OVER
            f >= LOW_TO -> 1f
            else -> LOW_OVER.toDouble().pow(ln(LOW_TO / f) / ln(LOW_TO / LOW_FROM)).toFloat()
        }
    }

    init {
        reset()
    }

    /** Quanto deve poter contenere l'uscita di [process] per [frames] fotogrammi in entrata. */
    fun capacity(frames: Int) = frames + hop

    /** [frames] fotogrammi interleaved da [offset]; scrive in [output] da [outOffset] e dice quanti fotogrammi ha scritto. */
    fun process(input: FloatArray, offset: Int, frames: Int, output: FloatArray, outOffset: Int = 0): Int {
        var read = offset
        var left = frames
        var written = 0
        taken += frames
        while (left > 0) {
            val n = minOf(left, size - fill)
            for (c in 0 until channels) {
                val into = this.input[c]
                var at = read + c
                for (i in fill until fill + n) {
                    into[i] = input[at]
                    at += channels
                }
            }
            read += n * channels
            fill += n
            left -= n
            if (fill == size) written += step(output, outOffset + written * channels)
        }
        return written
    }

    /** Svuota quello che è rimasto dentro (al massimo [latency] fotogrammi) e riparte da capo. */
    fun finish(output: FloatArray, outOffset: Int = 0): Int {
        var written = 0
        while (given < taken) {
            for (c in 0 until channels) input[c].fill(0f, fill, size)
            fill = size
            written += step(output, outOffset + written * channels)
        }
        reset()
        return written
    }

    fun reset() {
        for (c in 0 until channels) {
            input[c].fill(0f)
            overlap[c].fill(0f)
            power[c].fill(0f)
            subMin[c].fill(Float.MAX_VALUE)
            for (m in mins[c]) m.fill(Float.MAX_VALUE)
            lowest[c].fill(Float.MAX_VALUE)
            noise[c].fill(0f)
            clean[c].fill(0f)
        }
        primed.fill(false)
        subCount.fill(0)
        subAt.fill(0)
        // si parte come se prima ci fosse silenzio, e quel silenzio in uscita si scarta
        fill = delay
        skip = delay
        steps = 0
        taken = 0
        given = 0
    }

    private fun step(output: FloatArray, at: Int): Int {
        // i primi frame contengono il silenzio messo davanti: non devono abbassare la stima del rumore
        val learn = steps >= size / hop - 1
        for (c in 0 until channels) transform(c, learn)
        var n = 0
        for (i in 0 until hop) {
            if (skip > 0) {
                skip--
                continue
            }
            if (given >= taken) break
            for (c in 0 until channels) output[at + n * channels + c] = overlap[c][i]
            n++
            given++
        }
        for (c in 0 until channels) {
            val o = overlap[c]
            System.arraycopy(o, hop, o, 0, size - hop)
            o.fill(0f, size - hop, size)
            val x = input[c]
            System.arraycopy(x, hop, x, 0, size - hop)
        }
        fill = size - hop
        steps++
        return n
    }

    private fun transform(c: Int, learn: Boolean) {
        val x = input[c]
        for (i in 0 until size) {
            re[i] = x[i] * window[i]
            im[i] = 0f
        }
        fft.forward(re, im)
        var energy = 0f
        for (k in 0 until bins) {
            val p = re[k] * re[k] + im[k] * im[k]
            spectrum[k] = p
            energy += p
        }
        // il silenzio digitale (pezzi muti, inizio dei file) non è rumore da stimare
        if (learn && energy > SILENT * size) track(c)
        val n = noise[c]
        val cl = clean[c]
        for (k in 0 until bins) {
            val p = spectrum[k]
            val g = if (n[k] <= 0f) 1f else {
                val noise = n[k] * over[k]
                val gamma = p / noise
                val xi = DECISION * cl[k] / noise + (1 - DECISION) * maxOf(gamma - 1, 0f)
                maxOf(xi / (1 + xi), FLOOR)
            }
            cl[k] = g * g * p
            re[k] *= g
            im[k] *= g
            if (k in 1 until size / 2) {
                re[size - k] *= g
                im[size - k] *= g
            }
        }
        fft.inverse(re, im)
        val o = overlap[c]
        for (i in 0 until size) o[i] += re[i] * window[i] * SCALE
    }

    private fun track(c: Int) {
        val p = power[c]
        val sub = subMin[c]
        val low = lowest[c]
        val n = noise[c]
        val first = !primed[c]
        primed[c] = true
        for (k in 0 until bins) {
            p[k] = if (first) spectrum[k] else smooth * p[k] + (1 - smooth) * spectrum[k]
            if (p[k] < sub[k]) sub[k] = p[k]
            n[k] = minOf(sub[k], low[k]) * BIAS
        }
        if (++subCount[c] == subLength) {
            subCount[c] = 0
            sub.copyInto(mins[c][subAt[c]])
            subAt[c] = (subAt[c] + 1) % SUBWINDOWS
            sub.fill(Float.MAX_VALUE)
            low.fill(Float.MAX_VALUE)
            for (m in mins[c]) for (k in 0 until bins) if (m[k] < low[k]) low[k] = m[k]
        }
    }

    private companion object {
        /** Quanto indietro si cerca il minimo, in secondi, diviso in [SUBWINDOWS] pezzi. */
        const val WINDOW_SECONDS = 1.5
        const val SUBWINDOWS = 8

        /** Il minimo sta sotto la media del rumore: lo si riporta su. */
        const val BIAS = 2.2f
        const val DECISION = .98f

        /** -18 dB: il rumore scende, ma non sparisce del tutto. */
        const val FLOOR = .126f

        /** Hann² sovrapposte al 75% sommano 1,5. */
        const val SCALE = 1 / 1.5f
        const val SILENT = 1e-10f
        const val LOW_FROM = 150.0
        const val LOW_TO = 400.0
        const val LOW_OVER = 4f
    }
}
