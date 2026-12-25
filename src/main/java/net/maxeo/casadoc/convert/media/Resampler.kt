package net.maxeo.casadoc.convert.media

import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Cambia la frequenza di un suono da [from] a [to], con un filtro che toglie quello che nella nuova non ci sta. I canali sono intercalati. */
internal class Resampler(from: Int, to: Int, private val channels: Int) {
    private val up: Int
    private val down: Int
    private val half: Int
    private val table: Array<FloatArray>

    // gli ultimi campioni arrivati: servono anche a quelli dopo
    private var history: FloatArray
    private var held: Int
    private var phase = 0
    private var at: Int
    private var arrived = 0L
    private var given = 0L

    init {
        val divisor = generateSequence(from to to) { (a, b) -> if (b == 0) null else b to a % b }.last().first
        up = to / divisor
        down = from / divisor
        // sotto la metà della frequenza più bassa fra le due, con un po' di margine per la discesa del filtro
        val cut = minOf(1.0, to.toDouble() / from) * 0.94
        half = kotlin.math.ceil(ZEROS / cut).toInt()
        table = Array(up) { p ->
            val row = DoubleArray(half * 2) { i ->
                val x = i - half + 1 - p.toDouble() / up
                val window = 0.42 + 0.5 * cos(PI * x / half) + 0.08 * cos(2 * PI * x / half)
                val value = if (x == 0.0) 1.0 else sin(PI * x * cut) / (PI * x * cut)
                if (kotlin.math.abs(x) >= half) 0.0 else value * window
            }
            val sum = row.sum()
            FloatArray(half * 2) { (row[it] / sum).toFloat() }
        }
        // si comincia col silenzio di prima dell'inizio, così la durata resta quella
        held = half - 1
        history = FloatArray((held + 8192) * channels)
        at = 0
    }

    fun write(samples: ShortArray, count: Int, out: (ShortArray, Int) -> Unit) {
        val frames = count / channels
        arrived += frames
        append(frames) { samples[it].toFloat() }
        run(Long.MAX_VALUE, out)
    }

    /** Gli ultimi campioni, che aspettavano quelli dopo. */
    fun finish(out: (ShortArray, Int) -> Unit) {
        append(half + 1) { 0f }
        run(arrived * up / down, out)
    }

    private inline fun append(frames: Int, value: (Int) -> Float) {
        val size = (held + frames) * channels
        if (size > history.size) history = history.copyOf(maxOf(size, history.size * 2))
        for (i in 0 until frames * channels) history[held * channels + i] = value(i)
        held += frames
    }

    private fun run(limit: Long, out: (ShortArray, Int) -> Unit) {
        val result = ShortArray(4096 * channels)
        var n = 0
        while (at + half * 2 <= held && given < limit) {
            val row = table[phase]
            for (c in 0 until channels) {
                var sum = 0f
                var i = at * channels + c
                for (k in row) {
                    sum += k * history[i]
                    i += channels
                }
                result[n++] = Math.round(sum).coerceIn(-32768, 32767).toShort()
            }
            given++
            phase += down
            at += phase / up
            phase %= up
            if (n == result.size) {
                out(result, n)
                n = 0
            }
        }
        if (n > 0) out(result, n)
        // quello che non serve più si butta
        val used = minOf(at, held)
        System.arraycopy(history, used * channels, history, 0, (held - used) * channels)
        held -= used
        at -= used
    }

    private companion object {
        const val ZEROS = 24
    }
}

/** I campioni come escono dal telefono o dal file, portati a 16 bit e al più a due canali. */
internal object Samples {
    enum class Kind(val bytes: Int) { BITS_8(1), BITS_16(2), BITS_24(3), BITS_32(4), FLOAT(4) }

    /** [count] valori di [from], coi [channels] intercalati, in [out]; dà quanti ne ha scritti. I canali oltre due si mescolano nei primi due. */
    fun convert(from: java.nio.ByteBuffer, kind: Kind, channels: Int, out: ShortArray): Int {
        val frames = from.remaining() / kind.bytes / channels
        val kept = minOf(channels, 2)
        val frame = FloatArray(channels)
        var n = 0
        repeat(frames) {
            for (c in 0 until channels) frame[c] = when (kind) {
                Kind.BITS_8 -> ((from.get().toInt() and 255) - 128) * 256f
                Kind.BITS_16 -> from.short.toFloat()
                Kind.BITS_24 -> {
                    val a = from.get().toInt()
                    val middle = from.get().toInt() and 255 shl 8
                    val b = from.get().toInt()
                    (if (from.order() == ByteOrder.BIG_ENDIAN) a shl 16 or middle or (b and 255) else b shl 16 or middle or (a and 255)) / 256f
                }
                Kind.BITS_32 -> from.int / 65536f
                Kind.FLOAT -> from.float * 32768f
            }
            for (c in 0 until kept) out[n++] = Math.round(if (channels <= 2) frame[c] else mixed(frame, c)).coerceIn(-32768, 32767).toShort()
        }
        return n
    }

    // sinistro, destro, centro, bassi, dietro (e di lato): i pesi soliti, ridotti perché la somma non superi il massimo
    private fun mixed(f: FloatArray, side: Int): Float {
        if (f.size == 4) return (f[side] + f[side + 2] * SURROUND) / (1 + SURROUND)
        var sum = f[side] + f[2] * SURROUND
        var weight = 1 + SURROUND
        for (c in (if (f.size == 5) 3 else 4) + side until f.size step 2) {
            sum += f[c] * SURROUND
            weight += SURROUND
        }
        return sum / weight
    }

    private const val SURROUND = 0.7071f
}
