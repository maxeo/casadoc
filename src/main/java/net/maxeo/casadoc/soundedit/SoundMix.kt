package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.convert.media.Resampler
import net.maxeo.casadoc.video.sound.Limiter
import net.maxeo.casadoc.video.sound.NoiseReducer
import net.maxeo.casadoc.video.sound.VoiceFilter
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** Un file da cui si leggono campioni a 16 bit, coi canali (uno o due) intercalati. */
interface SoundSource {
    val rate: Int
    val channels: Int

    /** I campioni dal fotogramma [from] in poi, finché [take] dice sì o il file finisce. */
    fun read(from: Long, take: (ShortArray, Int) -> Boolean)
}

/**
 * Il suono di un [SoundProject], campione per campione: lo stesso che si ascolta nell'app e nel browser, e che finisce nel file. I pezzi attaccati e regolati uguale si
 * leggono come uno solo, così dividere non cambia niente; nelle altre giunte il pezzo che finisce va avanti ancora [JOIN] sfumando sotto quello che comincia, che
 * resta al suo posto: senza, si sentirebbe un clic.
 */
class SoundMix(private val project: SoundProject, sources: (File) -> SoundSource) {
    private val open = project.files.associateWith(sources)
    val rate = open.values.maxOf { it.rate }
    val channels = open.values.maxOf { it.channels }

    /** Quanti fotogrammi in tutto. */
    val frames = at(project.length)

    private fun at(time: Long) = time * rate / 1_000_000

    /** Più pezzi letti di seguito: [count] fotogrammi, che in tutto il suono cominciano da [first]. */
    private class Stretch(val piece: SoundPiece, val end: Long, val first: Long, val count: Long, val fadeIn: Long, val fadeOut: Long)

    private val stretches: List<Stretch> = ArrayList<Stretch>().also { out ->
        var i = 0
        while (i < project.pieces.size) {
            var last = i
            while (last < project.pieces.lastIndex && joined(project.pieces[last], project.pieces[last + 1])) last++
            val (a, b) = project.pieces[i] to project.pieces[last]
            val first = at(project.starts[i])
            out += Stretch(a, b.end, first, at(project.starts[last + 1]) - first, at(a.fades.first), at(b.fades.second))
            i = last + 1
        }
    }

    private fun joined(a: SoundPiece, b: SoundPiece) = a.file == b.file && a.end == b.start && a.gain == b.gain && a.clean == b.clean && a.voice == b.voice && a.fadeOut == 0L && b.fadeIn == 0L

    private val join = (rate * JOIN).toInt()

    // quanto va avanti sotto il tratto dopo
    private fun tail(k: Int) = stretches.getOrNull(k + 1)?.let { minOf(join.toLong(), it.count).toInt() } ?: 0

    /** I fotogrammi da [from] a [to]. [out] riceve i campioni, coi canali intercalati, e quanti sono; può lanciare per smettere. */
    fun write(from: Long = 0, to: Long = frames, out: (ShortArray, Int) -> Unit) {
        if (from >= to) return
        var k = stretches.indexOfLast { it.first <= from && it.count > 0 }.coerceAtLeast(0)
        // si comincia dentro una giunta: di quello prima serve solo la coda
        var under = if (k > 0 && from - stretches[k].first < tail(k - 1)) ShortArray(tail(k - 1) * channels).also { t ->
            var n = 0
            play(k - 1, stretches[k - 1].count, stretches[k - 1].count + tail(k - 1)) { b, c -> System.arraycopy(b, 0, t, n, c).also { n += c } }
        } else null
        while (k < stretches.size && stretches[k].first < to) {
            val s = stretches[k]
            val begin = maxOf(0, from - s.first)
            val end = minOf(s.count, to - s.first)
            val more = if (end == s.count) tail(k) else 0
            val next = ShortArray(more * channels)
            var at = begin
            val before = under
            play(k, begin, end + more) { b, count ->
                val n = count / channels
                if (before != null) blend(before, b, at, n)
                val mine = (end - at).coerceIn(0, n.toLong()).toInt()
                if (mine < n) System.arraycopy(b, mine * channels, next, (at + mine - end).toInt() * channels, (n - mine) * channels)
                if (mine > 0) out(b, mine * channels)
                at += n
            }
            under = next.takeIf { more > 0 }
            k++
        }
    }

    private fun blend(old: ShortArray, b: ShortArray, at: Long, n: Int) {
        val length = old.size / channels
        for (i in 0 until n) {
            val j = at + i
            if (j >= length) return
            val w = sin(PI / 2 * (j + .5) / length).let { it * it }
            for (c in 0 until channels) (i * channels + c).let { x -> b[x] = Math.round(b[x] * w + old[j.toInt() * channels + c] * (1 - w)).toInt().toShort() }
        }
    }

    /** I fotogrammi del tratto [k] da [from] a [to], contati dal suo inizio: oltre la sua fine è quello che nel file viene dopo. Ne escono sempre tanti così. */
    private fun play(k: Int, from: Long, to: Long, out: (ShortArray, Int) -> Unit) {
        val s = stretches[k]
        val p = s.piece
        val source = open.getValue(p.file)
        val zero = p.start * source.rate / 1_000_000
        val divisor = generateSequence(rate to source.rate) { (a, b) -> if (b == 0) null else b to a % b }.last().first
        val (up, down) = rate / divisor to source.rate / divisor
        // i filtri devono aver già sentito un po' di quello che c'è prima
        val warm = (rate * if (p.clean) 2.0 else if (p.voice || p.gain != 0f) .2 else 0.0).toLong() + if (up == down) 0 else 256L * up / down + up
        var step = Math.floorDiv(from - warm, up.toLong())
        if (zero + step * down < 0) step = -(zero / down)
        // dove si comincia può non essere un multiplo di quello che si salta: allora si butta qualcosa in più
        val begin = step * up
        var at = begin
        val shape = Shape(k)
        var last = ShortArray(channels)

        // in fondo alla fila: solo quello che si è chiesto, con le sfumature
        fun give(b: ShortArray, count: Int): Boolean {
            val n = count / channels
            val skip = (from - at).coerceIn(0, n.toLong()).toInt()
            val stop = (to - at).coerceIn(0, n.toLong()).toInt()
            if (stop > skip) {
                last = b.copyOfRange((stop - 1) * channels, stop * channels)
                if (skip > 0) System.arraycopy(b, skip * channels, b, 0, (stop - skip) * channels)
                shape.apply(b, at + skip, stop - skip)
                out(b, (stop - skip) * channels)
            }
            at += n
            return at < to
        }

        val filters = if (p.clean || p.voice || p.gain != 0f) Filters(p, rate, channels) else null
        fun filtered(b: ShortArray, count: Int): Boolean = if (filters == null) give(b, count) else filters.run(b, count).let { give(filters.out, it) }
        val resampler = if (up == down) null else Resampler(source.rate, rate, channels)
        var wide = ShortArray(0)
        source.read(zero + step * down) { b, count ->
            var (data, n) = b to count
            if (source.channels < channels) {
                if (wide.size < n * 2) wide = ShortArray(n * 2)
                for (i in 0 until n) {
                    wide[i * 2] = b[i]
                    wide[i * 2 + 1] = b[i]
                }
                data = wide
                n *= 2
            }
            if (resampler == null) filtered(data, n) else resampler.write(data, n) { x, c -> filtered(x, c) }
            at < to
        }
        if (at < to) resampler?.finish { x, c -> filtered(x, c) }
        if (at < to && filters != null) give(filters.out, filters.finish())
        // il file è finito prima: nella coda l'ultimo campione sfuma da fermo, altrove è silenzio
        while (at < to) {
            val n = minOf(4096, to - at).toInt()
            give(ShortArray(n * channels) { i -> if (at + i / channels >= s.count) last[i % channels] else 0 }, n * channels)
        }
    }

    /** Le sfumature di un tratto, e agli estremi quella breve che toglie il clic se si è tagliato in mezzo al suono. */
    private inner class Shape(k: Int) {
        private val s = stretches[k]
        private val count = s.count
        private val head = if (s.fadeIn > 0) s.fadeIn else if (k == 0 && s.piece.start > 0) minOf(join.toLong(), count / 2) else 0
        private val foot = if (s.fadeOut > 0) s.fadeOut else if (k == stretches.lastIndex && s.end < s.piece.total) minOf(join.toLong(), count / 2) else 0

        fun apply(b: ShortArray, at: Long, n: Int) {
            if (at >= head && at + n <= count - foot) return
            for (i in 0 until n) {
                val t = at + i
                var level = if (t < head) t.toFloat() / head else 1f
                if (foot > 0 && t >= count - foot) level *= (count - t).coerceAtLeast(0).toFloat() / foot
                if (level < 1f) for (c in i * channels until (i + 1) * channels) b[c] = Math.round(b[c] * level).toShort()
            }
        }
    }

    private class Filters(p: SoundPiece, rate: Int, private val channels: Int) {
        private val reducer = if (p.clean) NoiseReducer(rate, channels) else null
        private val voice = if (p.voice) VoiceFilter(rate, channels) else null
        private val limiter = Limiter(rate, channels, p.gain)
        private var floats = FloatArray(0)
        private var cleaned = FloatArray(0)
        var out = ShortArray(0)
            private set

        fun run(b: ShortArray, count: Int): Int {
            if (floats.size < count) floats = FloatArray(count)
            for (i in 0 until count) floats[i] = b[i] / 32768f
            val r = reducer ?: return end(floats, count / channels)
            val room = r.capacity(count / channels) * channels
            if (cleaned.size < room) cleaned = FloatArray(room)
            return end(cleaned, r.process(floats, 0, count / channels, cleaned))
        }

        fun finish(): Int {
            val r = reducer ?: return 0
            if (cleaned.size < r.latency * channels) cleaned = FloatArray(r.latency * channels)
            return end(cleaned, r.finish(cleaned))
        }

        private fun end(data: FloatArray, frames: Int): Int {
            voice?.process(data, 0, frames)
            limiter.process(data, 0, frames)
            val n = frames * channels
            if (out.size < n) out = ShortArray(n)
            for (i in 0 until n) out[i] = Math.round(data[i] * 32768f).coerceIn(-32768, 32767).toShort()
            return n
        }
    }

    companion object {
        /** Quanto dura una giunta, in secondi. */
        const val JOIN = .005
    }
}
