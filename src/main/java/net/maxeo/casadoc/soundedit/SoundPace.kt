@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.soundedit

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Un suono più svelto o più lento, con la voce alla sua altezza, come nei video. Chi lo fa va avanti a orecchio e non sa dove si trova: per poterne sentire un pezzo
 * qualunque, sempre uguale, si ricomincia ogni tanto, da una [Cell] all'altra, passando dove si sente meno. Si comincia dalla cella [first]; [out] riceve i campioni,
 * e dice se ne vuole ancora.
 */
internal class SoundPace(private val rate: Int, private val channels: Int, private val speed: Float, private val cells: List<Cell>, first: Int, private val out: (ShortArray, Int) -> Boolean) {
    /** Comincia al fotogramma [source] del suono di partenza, che qui è il numero [first]. */
    class Cell(val source: Long, val first: Long)

    private val soft = soft(rate)
    private var cell = first
    private var sonic = fresh()

    // i fotogrammi che servono ancora, da [from]; fino a [fed] li ha già avuti questa cella
    private var held = ShortArray(0)
    private var from = cells[first].source
    private var size = 0
    private var fed = from

    /** Quanti ne ha fatti questa cella, e la coda di quella prima. */
    private var made = 0L
    private var under: ShortArray? = null
    private var tail = ShortArray(soft * channels)
    private var going = true
    private val block = ByteBuffer.allocateDirect(16_384).order(ByteOrder.nativeOrder())
    private var sound = ShortArray(0)

    private fun fresh() = SonicAudioProcessor().also {
        it.setSpeed(speed)
        it.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        it.flush(AudioProcessor.StreamMetadata.DEFAULT)
    }

    /** Altri [count] campioni del suono di partenza; falso se non ne servono più. */
    fun add(b: ShortArray, count: Int): Boolean {
        if (held.size < size * channels + count) held = held.copyOf(maxOf(held.size * 2, size * channels + count))
        System.arraycopy(b, 0, held, size * channels, count)
        size += count / channels
        while (going) {
            feed()
            if (!next()) break
        }
        val gone = minOf((minOf(fed, cells.getOrNull(cell + 1)?.source ?: fed) - from).toInt(), size)
        System.arraycopy(held, gone * channels, held, 0, (size - gone) * channels)
        from += gone
        size -= gone
        return going
    }

    /** Il suono di partenza è finito. */
    fun finish() {
        while (going) {
            feed()
            sonic.queueEndOfStream()
            take()
            if (!next()) break
        }
        sonic.reset()
    }

    private fun feed() {
        var at = (fed - from).toInt() * channels
        while (at < size * channels && going) {
            val n = minOf(block.capacity() / 2 / channels * channels, size * channels - at)
            block.clear()
            block.asShortBuffer().put(held, at, n)
            block.limit(n * 2)
            at += n
            while (block.hasRemaining()) {
                sonic.queueInput(block)
                take()
            }
        }
        fed = maxOf(fed, from + size)
    }

    private fun count() = cells.getOrNull(cell + 1)?.let { it.first - cells[cell].first } ?: Long.MAX_VALUE

    /** Passa alla cella dopo, se questa ha finito. */
    private fun next(): Boolean {
        if (cell == cells.lastIndex || made < count() + soft) return false
        cell++
        fed = cells[cell].source
        made = 0
        under = tail
        tail = ShortArray(soft * channels)
        sonic.reset()
        sonic = fresh()
        return true
    }

    private fun take() {
        while (going) {
            val some = sonic.output
            if (!some.hasRemaining()) return
            val shorts = some.order(ByteOrder.nativeOrder()).asShortBuffer()
            val n = shorts.remaining()
            if (sound.size < n) sound = ShortArray(n)
            shorts.get(sound, 0, n)
            some.position(some.limit())
            give(n / channels)
        }
    }

    private fun give(n: Int) {
        val count = count()
        val mine = (count - made).coerceIn(0, n.toLong()).toInt()
        // la coda va sotto l'inizio della cella dopo
        for (i in mine until n) {
            val t = (made + i - count).toInt()
            if (t >= soft) break
            System.arraycopy(sound, i * channels, tail, t * channels, channels)
        }
        under?.let { old ->
            for (i in 0 until mine) {
                val t = made + i
                if (t >= soft) break
                val w = sin(PI / 2 * (t + .5) / soft).let { it * it }
                for (c in 0 until channels) (i * channels + c).let { x -> sound[x] = Math.round(sound[x] * w + old[t.toInt() * channels + c] * (1 - w)).toInt().toShort() }
            }
        }
        made += n
        if (mine > 0) going = out(sound, mine * channels)
    }

    companion object {
        /** Quanto dura una cella del suono di partenza, e di quanto se ne può spostare il bordo, in microsecondi. */
        private const val LONG = 20_000_000L
        private const val AROUND = 1_500_000L

        /** Quanti fotogrammi dura il passaggio da una cella all'altra. */
        fun soft(rate: Int) = rate / 50

        /** Le celle di un tratto che nel file va da [start] a [end], e qui dura [count] fotogrammi. Con la [map] del file si passa nel punto più quieto. */
        fun cells(start: Long, end: Long, count: Long, rate: Int, map: SoundMap?): List<Cell> {
            val out = arrayListOf(Cell(0, 0))
            var at = start + LONG
            while (end - at > LONG / 2) {
                val cut = quiet(map, at) - start
                out += Cell(cut * rate / 1_000_000, Math.round(cut.toDouble() / (end - start) * count))
                at += LONG
            }
            return out
        }

        private fun quiet(map: SoundMap?, at: Long): Long {
            val peaks = map?.peaks ?: return at
            val bin = 1_000_000L / SoundMap.PEAKS
            val near = (at / bin).toInt()
            fun loud(i: Int) = (i until i + 3).sumOf { peaks[it].toInt() and 255 }
            val best = (near - (AROUND / bin).toInt()..near + (AROUND / bin).toInt()).filter { it >= 0 && it + 3 <= peaks.size }.minWithOrNull(compareBy(::loud).thenBy { abs(it - near) })
            return if (best == null) at else best * bin
        }
    }
}
