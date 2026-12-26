@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.transformer.AudioMixer
import androidx.media3.transformer.DefaultAudioMixer
import net.maxeo.casadoc.video.sound.Limiter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Somma le tracce come [DefaultAudioMixer], ma quando insieme sono troppo forti le abbassa invece di tagliarle: a 16 bit quello di Media3 taglia, e si
 * sente gracchiare. Finché la somma sta nel massimo non cambia niente.
 */
internal class SoftMixer private constructor() : AudioMixer {
    class Factory : AudioMixer.Factory {
        override fun create(): AudioMixer = SoftMixer()
    }

    private val mixer: AudioMixer = DefaultAudioMixer.Factory(false, false).create()
    private var limiter: Limiter? = null
    private var samples = FloatArray(0)
    private var output: ByteBuffer = EMPTY

    /** Null se chi ascolta vuole già i float: allora non c'è niente da convertire. */
    private var channels: Int? = null

    override fun configure(outputAudioFormat: AudioFormat, bufferSizeMs: Int, startTimeUs: Long) {
        val short = outputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        channels = outputAudioFormat.channelCount.takeIf { short }
        limiter = Limiter(outputAudioFormat.sampleRate, outputAudioFormat.channelCount, ceiling = 1f).takeIf { short }
        mixer.configure(if (short) AudioFormat(outputAudioFormat.sampleRate, outputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT) else outputAudioFormat, bufferSizeMs, startTimeUs)
    }

    override fun setEndTimeUs(endTimeUs: Long) = mixer.setEndTimeUs(endTimeUs)

    override fun supportsSourceAudioFormat(sourceFormat: AudioFormat) = mixer.supportsSourceAudioFormat(sourceFormat)

    override fun addSource(sourceFormat: AudioFormat, startTimeUs: Long) = mixer.addSource(sourceFormat, startTimeUs)

    override fun hasSource(sourceId: Int) = mixer.hasSource(sourceId)

    override fun setSourceVolume(sourceId: Int, volume: Float) = mixer.setSourceVolume(sourceId, volume)

    override fun removeSource(sourceId: Int) = mixer.removeSource(sourceId)

    override fun queueInput(sourceId: Int, sourceBuffer: ByteBuffer) = mixer.queueInput(sourceId, sourceBuffer)

    override fun getOutput(): ByteBuffer {
        val channels = channels ?: return mixer.output
        val mixed = mixer.output
        val count = mixed.remaining() / 4
        if (count == 0) return EMPTY
        if (samples.size < count) samples = FloatArray(count)
        mixed.asFloatBuffer().get(samples, 0, count)
        limiter?.process(samples, 0, count / channels)
        if (output.capacity() < count * 2) output = ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder())
        output.clear()
        // al contrario di come Media3 porta i 16 bit nei float: una traccia sola esce identica
        for (i in 0 until count) output.putShort((samples[i] * if (samples[i] < 0) 32768 else 32767).roundToInt().toShort())
        output.flip()
        return output
    }

    override fun isEnded() = mixer.isEnded

    override fun reset() {
        mixer.reset()
        limiter = null
        channels = null
    }

    private companion object {
        val EMPTY: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}
