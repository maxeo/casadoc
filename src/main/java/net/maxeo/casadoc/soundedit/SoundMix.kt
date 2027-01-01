package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.convert.media.Resampler
import net.maxeo.casadoc.video.sound.Biquad
import net.maxeo.casadoc.video.sound.DuckCurve
import net.maxeo.casadoc.video.sound.Ducking
import net.maxeo.casadoc.video.sound.Limiter
import net.maxeo.casadoc.video.sound.NoiseReducer
import net.maxeo.casadoc.video.sound.VoiceFilter
import java.io.File
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** Un file da cui si leggono campioni a 16 bit, coi canali (uno o due) intercalati. */
interface SoundSource {
    val rate: Int
    val channels: Int

    /** Quello che si sa del file, se lo si è già letto tutto. */
    val map: SoundMap? get() = null

    /** I campioni dal fotogramma [from] in poi, finché [take] dice sì o il file finisce. */
    fun read(from: Long, take: (ShortArray, Int) -> Boolean)
}

/**
 * Il suono di un [SoundProject], campione per campione: lo stesso che si ascolta nell'app e nel browser, e che finisce nel file. I pezzi attaccati e regolati uguale si
 * leggono come uno solo, così dividere non cambia niente; nelle altre giunte il pezzo che finisce va avanti ancora [JOIN] sfumando sotto quello che comincia, che
 * resta al suo posto: senza, si sentirebbe un clic.
 */
class SoundMix private constructor(private val project: SoundProject, private val open: Map<File, SoundSource>, val rate: Int, val channels: Int) {
    private constructor(p: SoundProject, open: Map<File, SoundSource>) : this(p, open, open.values.maxOf { it.rate }, open.values.maxOf { it.channels })
    constructor(project: SoundProject, sources: (File) -> SoundSource) : this(project, project.files.associateWith(sources))

    // quello che sta sotto è un audio anche lui, alla stessa frequenza
    private val music = project.bed?.let { b -> b.track(project.length)?.let { SoundMix(it, if (b.repeat && b.total <= Held.MOST) open + (b.file to Held(open.getValue(b.file))) else open, rate, channels) } }

    /** Quanti fotogrammi in tutto. */
    val frames = at(project.length)

    private fun at(time: Long) = time * rate / 1_000_000

    /** Più pezzi letti di seguito: [count] fotogrammi, che in tutto il suono cominciano da [first]. */
    private class Stretch(
        val piece: SoundPiece, val end: Long, val first: Long, val count: Long,
        /** Quanto durano la sfumatura all'inizio e quella in fondo. */
        val head: Long, val foot: Long,
    )

    private val stretches: List<Stretch> = ArrayList<Stretch>().also { out ->
        var i = 0
        while (i < project.pieces.size) {
            var last = i
            while (last < project.pieces.lastIndex && joined(project.pieces[last], project.pieces[last + 1])) last++
            val (a, b) = project.pieces[i] to project.pieces[last]
            val first = at(project.starts[i])
            val count = at(project.starts[last + 1]) - first
            // agli estremi ce n'è sempre una, breve: toglie il clic se si è tagliato in mezzo al suono
            val short = minOf((rate * JOIN).toLong(), count / 2)
            val head = if (a.fadeIn > 0) at(a.fades.first) else if (i == 0 && a.start > 0) short else 0
            val foot = if (b.fadeOut > 0) at(b.fades.second) else if (last == project.pieces.lastIndex && b.end < b.total) short else 0
            out += Stretch(a, b.end, first, count, head, foot)
            i = last + 1
        }
    }

    private fun joined(a: SoundPiece, b: SoundPiece) = a.file == b.file && a.end == b.start && b.like(a) && a.fadeOut == 0L && b.fadeIn == 0L

    private val join = (rate * JOIN).toInt()

    // quanto va avanti sotto il tratto dopo
    private fun tail(k: Int) = stretches.getOrNull(k + 1)?.let { minOf(join.toLong(), it.count).toInt() } ?: 0

    /** I fotogrammi da [from] a [to]. [out] riceve i campioni, coi canali intercalati, e quanti sono; può lanciare per smettere. */
    fun write(from: Long = 0, to: Long = frames, out: (ShortArray, Int) -> Unit) {
        if (from >= to) return
        val bed = music ?: return pieces(from, to, out)
        // chi tiene il suono sotto il massimo deve aver già sentito un po' di quello che c'è prima
        var at = maxOf(0, from - rate / 5)
        val limiter = Limiter(rate, channels)
        var sum = FloatArray(0)
        BedReader(bed, at, to).use { below ->
            pieces(at, to) { b, count ->
                if (sum.size < count) sum = FloatArray(count)
                val under = below.take(count)
                for (i in 0 until count / channels) {
                    val level = ducking.gainAt((at + i) * 1_000_000 / rate) / 32768f
                    for (c in i * channels until (i + 1) * channels) sum[c] = b[c] / 32768f + under[c] * level
                }
                limiter.process(sum, 0, count / channels)
                for (i in 0 until count) b[i] = Math.round(sum[i] * 32768f).coerceIn(-32768, 32767).toShort()
                val skip = (from - at).coerceIn(0, count.toLong() / channels).toInt() * channels
                at += count / channels
                if (skip > 0) System.arraycopy(b, skip, b, 0, count - skip)
                if (count > skip) out(b, count - skip)
            }
        }
    }

    /** Quanto si abbassa il sottofondo: dove nei file dei pezzi c'è una voce. Di quelli non ancora letti non si sa. */
    private val ducking by lazy {
        if (project.bed?.duck != true) return@lazy DuckCurve.NONE
        val step = SoundLevels.STEP
        val maps = open.mapValues { it.value.map }
        var k = 0
        Ducking.curve(FloatArray(((project.length + step - 1) / step).toInt()) { n ->
            val t = n * step + step / 2
            while (k < project.pieces.lastIndex && t >= project.starts[k + 1]) k++
            val p = project.pieces[k]
            maps[p.file]?.voice?.getOrNull(((p.start + p.source(t - project.starts[k])) / step).toInt())?.let { SoundLevels.db(it) + p.gain } ?: SoundLevels.LOW
        })
    }

    /** Un suono breve che si ripete tante volte: si legge una volta sola. */
    private class Held(private val from: SoundSource) : SoundSource by from {
        private val all by lazy {
            var (b, n) = ShortArray((MOST / 1_000_000 * from.rate * from.channels).toInt()) to 0
            from.read(0) { x, count ->
                if (n + count > b.size) b = b.copyOf(n + count + b.size / 4)
                System.arraycopy(x, 0, b, n, count)
                n += count
                true
            }
            b.copyOf(n)
        }

        override fun read(from: Long, take: (ShortArray, Int) -> Boolean) {
            for (at in from * channels until all.size step 8192) all.copyOfRange(at.toInt(), minOf(at + 8192, all.size.toLong()).toInt()).let { if (!take(it, it.size)) return }
        }

        companion object {
            /** In microsecondi. */
            const val MOST = 30_000_000L
        }
    }

    /** Il suono di [mix] da [from] a [to], preparato da un altro thread mentre qui si fa il resto: così i due si leggono insieme, ognuno una volta sola. */
    private class BedReader(mix: SoundMix, from: Long, to: Long) : AutoCloseable {
        private val ready = ArrayBlockingQueue<ShortArray>(8)
        private var now = ShortArray(0)
        private var at = 0
        private var given = ShortArray(0)

        @Volatile private var closed = false
        @Volatile private var broken: Throwable? = null
        private val worker = thread(name = "sound-bed") {
            try {
                mix.pieces(from, to) { b, count ->
                    val part = b.copyOf(count)
                    while (!ready.offer(part, 100, TimeUnit.MILLISECONDS)) if (closed) throw IOException("chiuso")
                }
            } catch (e: Throwable) {
                if (!closed) broken = e
            }
        }

        /** I prossimi [count] campioni. */
        fun take(count: Int): ShortArray {
            if (given.size < count) given = ShortArray(count)
            var done = 0
            while (done < count) {
                if (at == now.size) {
                    val next = ready.poll(50, TimeUnit.MILLISECONDS)
                    if (next == null) {
                        broken?.let { throw IOException(it) }
                        if (!worker.isAlive && ready.isEmpty()) throw IOException("sottofondo interrotto")
                        continue
                    }
                    now = next
                    at = 0
                }
                val n = minOf(count - done, now.size - at)
                System.arraycopy(now, at, given, done, n)
                at += n
                done += n
            }
            return given
        }

        override fun close() {
            closed = true
            ready.clear()
            // dopo di lui ne può cominciare un altro sullo stesso file
            try {
                worker.join(500)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /** I pezzi, senza quello che ci sta sotto. */
    private fun pieces(from: Long, to: Long, out: (ShortArray, Int) -> Unit) {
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
        var at = from
        var last = ShortArray(channels)

        // in fondo alla fila: solo quello che si è chiesto, con le sfumature
        fun give(b: ShortArray, count: Int): Boolean {
            val n = (to - at).coerceIn(0, count.toLong() / channels).toInt()
            if (n > 0) {
                last = b.copyOfRange((n - 1) * channels, n * channels)
                shape(s, b, at, n)
                out(b, n * channels)
                at += n
            }
            return at < to
        }

        if (!s.piece.quiet) if (s.piece.speed == 1f) raw(s.piece, from, ::give) else paced(s, from, ::give)
        // il file è finito prima: nella coda l'ultimo campione sfuma da fermo, altrove è silenzio
        while (at < to) {
            val n = minOf(4096, to - at).toInt()
            give(ShortArray(n * channels) { i -> if (at + i / channels >= s.count) last[i % channels] else 0 }, n * channels)
        }
    }

    /** Il tratto [s] alla sua velocità, dal fotogramma [from], finché [take] dice sì o il file finisce. */
    private fun paced(s: Stretch, from: Long, take: (ShortArray, Int) -> Boolean) {
        val p = s.piece
        val cells = SoundPace.cells(p.start, s.end, s.count, rate, open.getValue(p.file).map)
        var first = cells.indexOfLast { it.first <= from }
        // dove una cella passa all'altra servono tutte e due
        if (first > 0 && from - cells[first].first < SoundPace.soft(rate)) first--
        val pace = SoundPace(rate, channels, p.speed, cells, first, after(from - cells[first].first, take))
        var going = true
        raw(p, cells[first].source) { b, count -> pace.add(b, count).also { going = it } }
        if (going) pace.finish()
    }

    /** [take] senza i primi [skip] fotogrammi. */
    private fun after(skip: Long, take: (ShortArray, Int) -> Boolean): (ShortArray, Int) -> Boolean {
        var left = skip
        return { b, count ->
            val n = minOf(left, count.toLong() / channels).toInt() * channels
            left -= n / channels
            if (n > 0) System.arraycopy(b, n, b, 0, count - n)
            n == count || take(b, count - n)
        }
    }

    /** Il suono di [p] com'è nel file, ma coi suoi filtri e a [rate]: dal fotogramma [from], contato da dove [p] comincia, finché [take] dice sì o il file finisce. */
    private fun raw(p: SoundPiece, from: Long, take: (ShortArray, Int) -> Boolean) {
        val source = open.getValue(p.file)
        val zero = p.start * source.rate / 1_000_000
        val divisor = generateSequence(rate to source.rate) { (a, b) -> if (b == 0) null else b to a % b }.last().first
        val (up, down) = rate / divisor to source.rate / divisor
        val plain = p.like(SoundPiece(p.id, p.file, 0, 0, 0, speed = p.speed))
        // i filtri devono aver già sentito un po' di quello che c'è prima
        val warm = (rate * if (p.clean) 2.0 else if (!plain) .2 else 0.0).toLong() + if (up == down) 0 else 256L * up / down + up
        var step = Math.floorDiv(from - warm, up.toLong())
        if (zero + step * down < 0) step = -(zero / down)
        // dove si comincia può non essere un multiplo di quello che si salta: allora si butta qualcosa in più
        val begin = step * up
        val wanted = after(from - begin, take)
        var going = true
        fun give(b: ShortArray, count: Int) {
            if (going && count > 0) going = wanted(b, count)
        }

        val filters = if (plain) null else Filters(p, rate, channels, begin, source.map)
        fun filtered(b: ShortArray, count: Int) = if (filters == null) give(b, count) else filters.run(b, count).let { give(filters.out, it) }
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
            going
        }
        if (going) resampler?.finish { x, c -> filtered(x, c) }
        if (going && filters != null) give(filters.out, filters.finish())
    }

    /** Le sfumature di [s] su [n] fotogrammi, da [at]. */
    private fun shape(s: Stretch, b: ShortArray, at: Long, n: Int) {
        if (at >= s.head && at + n <= s.count - s.foot) return
        for (i in 0 until n) {
            val t = at + i
            var level = if (t < s.head) t.toFloat() / s.head else 1f
            if (s.foot > 0 && t >= s.count - s.foot) level *= (s.count - t).coerceAtLeast(0).toFloat() / s.foot
            if (level < 1f) for (c in i * channels until (i + 1) * channels) b[c] = Math.round(b[c] * level).toShort()
        }
    }

    /** Quello che si fa al suono di [p]; il primo fotogramma che arriva è il numero [at], contato da dove [p] comincia. */
    private class Filters(private val p: SoundPiece, private val rate: Int, private val channels: Int, private var at: Long, map: SoundMap?) {
        private val reducer = if (p.clean) NoiseReducer(rate, channels) else null
        private val voice = if (p.voice) VoiceFilter(rate, channels) else null
        private val tones = listOfNotNull(
            if (p.bass == 0f) null else Biquad.lowShelf(rate, channels, 150.0, p.bass.toDouble()),
            if (p.mid == 0f) null else Biquad.peak(rate, channels, 1000.0, .7, p.mid.toDouble()),
            if (p.treble == 0f) null else Biquad.highShelf(rate, channels, 5000.0, p.treble.toDouble()),
        )
        private val leveling = if (p.level) map?.leveling else null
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
            val n = frames * channels
            voice?.process(data, 0, frames)
            for (t in tones) for (i in 0 until n) data[i] = t.process(data[i], i % channels)
            if (leveling != null) for (i in 0 until frames) {
                val level = leveling.gainAt(p.start + (at + i) * 1_000_000 / rate)
                for (c in i * channels until (i + 1) * channels) data[c] *= level
            }
            at += frames
            limiter.process(data, 0, frames)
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
