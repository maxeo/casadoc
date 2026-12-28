@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import net.maxeo.casadoc.convert.media.Samples
import net.maxeo.casadoc.convert.media.SoundSink
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Copia il suono finito, come passa, in quello che apre [open] con frequenza e canali; dura [length] microsecondi esatti, con il silenzio che manca in fondo. */
internal class SoundTap(private val length: Long, private val open: (Int, Int) -> SoundSink) : BaseAudioProcessor(), Closeable {
    private var sink: SoundSink? = null
    private var samples = ShortArray(0)
    private var rate = 0
    private var count = 0
    private var left = 0L

    /** Perché non si è potuto scrivere: chi sta sopra direbbe solo che l'esportazione non è riuscita. */
    var problem: IOException? = null
        private set

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        if (samples.size < inputBuffer.remaining() / 2) samples = ShortArray(inputBuffer.remaining() / 2)
        val n = Samples.convert(inputBuffer.duplicate().order(ByteOrder.nativeOrder()), Samples.Kind.BITS_16, inputAudioFormat.channelCount, samples)
        replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
        try {
            val to = sink ?: start(inputAudioFormat.sampleRate, minOf(inputAudioFormat.channelCount, 2))
            write(to, minOf(n.toLong(), left).toInt())
        } catch (e: IOException) {
            problem = e
            throw IllegalStateException(e)
        }
    }

    private fun start(rate: Int, channels: Int): SoundSink {
        this.rate = rate
        count = channels
        left = length * rate / 1_000_000 * channels
        return open(rate, channels).also { sink = it }
    }

    private fun write(to: SoundSink, n: Int) {
        if (n == 0) return
        to.write(samples, n)
        left -= n
    }

    /** Il suono è finito: completa il file. */
    fun finish() {
        val to = sink ?: throw IOException("vuoto")
        samples.fill(0)
        while (left > 0) write(to, minOf(left, samples.size.toLong() / count * count).toInt())
        to.finish()
    }

    override fun close() {
        sink?.close()
    }
}
