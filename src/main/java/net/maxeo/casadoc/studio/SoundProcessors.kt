@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.sound.Limiter
import net.maxeo.casadoc.video.sound.NoiseReducer
import net.maxeo.casadoc.video.sound.VoiceFilter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Un processore che lavora sui float: legge PCM a 16 bit o float, e scrive nello stesso formato che riceve. */
abstract class PcmProcessor : BaseAudioProcessor() {
    /** I campioni dell'ultimo [read], interleaved. */
    protected var samples = FloatArray(0)
        private set

    protected val channels get() = inputAudioFormat.channelCount
    protected val sampleRate get() = inputAudioFormat.sampleRate

    protected fun check(format: AudioFormat) {
        if (format.encoding != C.ENCODING_PCM_16BIT && format.encoding != C.ENCODING_PCM_FLOAT) throw UnhandledAudioFormatException(format)
    }

    /** Legge tutto [buffer] in [samples], con almeno [extra] fotogrammi liberi in fondo; dice quanti fotogrammi ha letto. */
    protected fun read(buffer: ByteBuffer, extra: Int = 0): Int {
        val data = buffer.order(ByteOrder.nativeOrder())
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val count = data.remaining() / if (float) 4 else 2
        val frames = count / channels
        if (samples.size < (frames + extra) * channels) samples = FloatArray((frames + extra) * channels)
        var at = data.position()
        if (float) for (i in 0 until count) {
            samples[i] = data.getFloat(at)
            at += 4
        } else for (i in 0 until count) {
            samples[i] = data.getShort(at) / 32768f
            at += 2
        }
        data.position(data.limit())
        return frames
    }

    /** Mette in uscita [frames] fotogrammi di [from]. */
    protected fun write(from: FloatArray, frames: Int) {
        if (frames == 0) return
        val count = frames * channels
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val out = replaceOutputBuffer(count * if (float) 4 else 2)
        if (float) for (i in 0 until count) out.putFloat(from[i])
        else for (i in 0 until count) out.putShort((from[i].coerceIn(-1f, 1f) * 32767).roundToInt().toShort())
        out.flip()
    }

    /** Mette in uscita [frames] fotogrammi di silenzio. */
    protected fun silence(frames: Int) {
        if (frames == 0) return
        val bytes = frames * channels * if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val out = replaceOutputBuffer(bytes)
        repeat(bytes) { out.put(0) }
        out.flip()
    }
}

/**
 * Il suono di un pezzo: riduzione del rumore ([ClipSound.clean]), voce più chiara ([ClipSound.voice]) e volume col limitatore, in
 * quest'ordine; muto, esce silenzio lungo uguale. Non sposta l'audio nel tempo: la coda della riduzione del rumore esce alla fine.
 */
class ClipSoundProcessor(private val sound: ClipSound) : PcmProcessor() {
    private var reducer: NoiseReducer? = null
    private var voice: VoiceFilter? = null
    private var limiter: Limiter? = null
    private var out = FloatArray(0)
    private var tail = false

    private val needed get() = sound.muted || sound.clean || sound.voice || sound.gain != 0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (!needed) return AudioFormat.NOT_SET
        check(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        tail = false
        if (!isActive || sound.muted) return
        val rate = sampleRate
        val count = channels
        // dopo un flush lo stato riparte da capo; se il formato è lo stesso si riusano gli oggetti
        reducer = if (!sound.clean) null else reducer?.takeIf { it.sampleRate == rate && it.channels == count }?.apply { reset() } ?: NoiseReducer(rate, count)
        voice = if (!sound.voice) null else voice?.takeIf { it.sampleRate == rate && it.channels == count }?.apply { reset() } ?: VoiceFilter(rate, count)
        limiter = Limiter(rate, count, sound.gain)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = read(inputBuffer)
        if (frames == 0) return
        if (sound.muted) return silence(frames)
        val reducer = reducer
        if (reducer == null) return finish(samples, frames)
        if (out.size < reducer.capacity(frames) * channels) out = FloatArray(reducer.capacity(frames) * channels)
        finish(out, reducer.process(samples, 0, frames, out))
    }

    private fun finish(data: FloatArray, frames: Int) {
        voice?.process(data, 0, frames)
        limiter?.process(data, 0, frames)
        write(data, frames)
    }

    override fun onQueueEndOfStream() {
        tail = reducer != null && !sound.muted
    }

    override fun getOutput(): ByteBuffer {
        // la coda si scrive solo quando l'uscita di prima è stata presa
        if (tail && !hasPendingOutput()) {
            tail = false
            val reducer = reducer!!
            if (out.size < reducer.latency * channels) out = FloatArray(reducer.latency * channels)
            finish(out, reducer.finish(out))
        }
        return super.getOutput()
    }

    override fun isEnded() = super.isEnded() && !tail

    override fun onReset() {
        reducer = null
        voice = null
        limiter = null
        out = FloatArray(0)
        tail = false
    }
}

/**
 * La dissolvenza dal silenzio e verso il silenzio di qualcosa lungo [length] (vedi [Fades]), che riceve il tempo come [MusicProcessor]: quello
 * dell'ultimo flush più quanto è passato da allora. Sull'audio di una traccia è il tempo dall'inizio del tratto, su quello della composizione il
 * tempo del montaggio.
 */
class FadeProcessor(private val length: Long, fadeIn: Long, fadeOut: Long) : PcmProcessor() {
    private val head: Long
    private val tail: Long
    private var start = 0L
    private var done = 0L

    init {
        val (a, b) = Fades.fit(length, fadeIn, fadeOut)
        head = a
        tail = b
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (head == 0L && tail == 0L) return AudioFormat.NOT_SET
        check(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        start = streamMetadata.positionOffsetUs
        done = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = read(inputBuffer)
        if (frames == 0) return
        val channels = this.channels
        var i = 0
        repeat(frames) {
            val level = Fades.level(start + done * 1_000_000 / sampleRate, length, head, tail)
            for (c in 0 until channels) samples[i++] *= level
            done++
        }
        write(samples, frames)
    }

    override fun onReset() {
        start = 0
        done = 0
    }
}

/**
 * La musica di sottofondo: volume [gainDb], il fattore [duck] (che riceve il tempo in µs: quello dell'ultimo flush più quanto è passato
 * da allora) e il limitatore.
 */
class MusicProcessor(private val gainDb: Float, private val duck: (Long) -> Float) : PcmProcessor() {
    private var limiter: Limiter? = null
    private var start = 0L
    private var done = 0L

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        check(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        start = streamMetadata.positionOffsetUs
        done = 0
        limiter = if (isActive) Limiter(sampleRate, channels, gainDb) else null
    }

    private fun time(frame: Long) = start + frame * 1_000_000 / sampleRate

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = read(inputBuffer)
        if (frames == 0) return
        val channels = this.channels
        // il fattore si chiede ogni BLOCK fotogrammi e in mezzo si va in linea retta
        var from = 0
        var g0 = duck(time(done))
        while (from < frames) {
            val n = minOf(BLOCK, frames - from)
            val g1 = duck(time(done + n))
            var i = from * channels
            for (f in 0 until n) {
                val g = g0 + (g1 - g0) * f / n
                for (c in 0 until channels) samples[i++] *= g
            }
            g0 = g1
            from += n
            done += n
        }
        limiter?.process(samples, 0, frames)
        write(samples, frames)
    }

    override fun onReset() {
        limiter = null
        start = 0
        done = 0
    }

    private companion object {
        const val BLOCK = 64
    }
}
