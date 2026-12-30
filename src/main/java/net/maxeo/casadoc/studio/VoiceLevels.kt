@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.sound.DuckCurve
import net.maxeo.casadoc.video.sound.Ducking
import net.maxeo.casadoc.video.sound.VoiceMeter
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.ceil

/** Un pezzo del montaggio da ascoltare: da [start] a [end] di [file], in µs, alla velocità [speed]. Muto, senza audio o una foto conta come silenzio. */
data class VoicePiece(val file: File, override val start: Long, override val end: Long, val muted: Boolean = false, override val speed: Float = 1f) : FileSpan

object VoiceLevels {
    /**
     * Bloccante: per ognuna delle [tracks] decodifica l'audio dei pezzi uno dopo l'altro, lo porta a mono, misura la voce e restituisce la curva per la musica
     * di sottofondo, coi tempi del montaggio. Tiene in memoria solo i livelli (50 al secondo). [ensureActive] viene chiamata spesso
     * e, se lancia, si smette lì.
     */
    fun duckCurve(context: Context, tracks: List<List<VoicePiece>>, ensureActive: () -> Unit): DuckCurve {
        val levels = tracks.map { levels(context, it, ensureActive) }
        // fra le strisce che suonano insieme conta la voce più forte
        return Ducking.curve(FloatArray(levels.maxOf { it.size }) { i -> levels.maxOf { it.getOrElse(i) { VoiceMeter.SILENCE } } })
    }

    /** I livelli misurati alla velocità normale, come cadono andando a [speed]; accelerando, di quelli che finiscono insieme vale il più forte. */
    internal fun paced(levels: FloatArray, speed: Float): FloatArray = if (speed == 1f || levels.isEmpty()) levels else FloatArray(ceil(levels.size / speed).toInt()) { i ->
        val from = (i * speed).toInt().coerceAtMost(levels.lastIndex)
        (from..maxOf(from, ceil((i + 1) * speed).toInt() - 1).coerceAtMost(levels.lastIndex)).maxOf { levels[it] }
    }

    private fun levels(context: Context, pieces: List<VoicePiece>, ensureActive: () -> Unit): FloatArray {
        var levels = FloatArray(1024)
        var count = 0
        var at = 0L
        for (piece in pieces) {
            ensureActive()
            at += maxOf(0, piece.length)
            // le finestre che ci devono essere alla fine di questo pezzo: così un pezzo non sposta quelli dopo
            val want = ((at + VoiceMeter.STEP / 2) / VoiceMeter.STEP).toInt()
            if (levels.size < want) levels = levels.copyOf(maxOf(want, levels.size * 2))
            if (!piece.muted && piece.end > piece.start) try {
                SoundReader(context, piece.file).use { reader ->
                    var meter: VoiceMeter? = null
                    var channels = 1
                    var mono = FloatArray(0)
                    reader.decode(piece.start, piece.end, { ensureActive() }, { rate, n ->
                        meter = VoiceMeter(rate)
                        channels = n
                    }) { data, n ->
                        val frames = n / channels
                        if (mono.size < frames) mono = FloatArray(frames)
                        for (f in 0 until frames) {
                            var sum = 0
                            for (c in 0 until channels) sum += data[f * channels + c]
                            mono[f] = sum / (32768f * channels)
                        }
                        meter!!.add(mono, 0, frames)
                    }
                    meter?.levels()?.let { paced(it, piece.speed) }?.let { got ->
                        val n = minOf(got.size, want - count).coerceAtLeast(0)
                        got.copyInto(levels, count, 0, n)
                        count += n
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // l'interruzione può arrivare avvolta in un errore del decodificatore
                ensureActive()
            }
            while (count < want) levels[count++] = VoiceMeter.SILENCE
        }
        return levels.copyOf(count)
    }
}
