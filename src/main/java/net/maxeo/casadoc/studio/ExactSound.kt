@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.Clock
import androidx.media3.common.util.GlUtil
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingExtractorsFactory
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.TrackOutput
import androidx.media3.transformer.AssetLoader
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import java.nio.ByteBuffer

/**
 * Il suono delle riprese al suo posto quando si esporta. Un suono compresso comincia con un silenzio che nell'originale non c'era, e il file dice quanto dura: il lettore
 * lo toglie, Transformer (1.9.5) no, e tutto si sentirebbe dopo. Qui lo si toglie già dai tempi di quello che si legge.
 */
internal object ExactSound {
    /** Come Transformer apre i file da sé, ma col suono al suo posto. */
    fun loaders(context: Context): AssetLoader.Factory {
        val pictures = DataSourceBitmapLoader.Builder(context).setMaximumOutputDimension(GlUtil.MAX_BITMAP_DECODING_SIZE)
            .setBitmapFactoryOptions(BitmapFactory.Options().apply { inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB) }).build()
        return DefaultAssetLoaderFactory(context, DefaultDecoderFactory.Builder(context).build(), Clock.DEFAULT, DefaultMediaSourceFactory(context, Readers()), pictures)
    }

    private class Readers : ForwardingExtractorsFactory(DefaultExtractorsFactory()) {
        override fun createExtractors() = super.createExtractors().moved()
        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>) = super.createExtractors(uri, responseHeaders).moved()
        private fun Array<Extractor>.moved() = Array<Extractor>(size) { Moved(this[it]) }
    }

    private class Moved(real: Extractor) : ForwardingExtractor(real) {
        override fun init(output: ExtractorOutput) = super.init(object : ForwardingExtractorOutput(output) {
            // chi legge richiede la stessa traccia più volte
            private val sounds = HashMap<Int, TrackOutput>()
            override fun track(id: Int, type: Int): TrackOutput = if (type == C.TRACK_TYPE_AUDIO) sounds.getOrPut(id) { Sound(super.track(id, type)) } else super.track(id, type)
        })
    }

    private class Sound(real: TrackOutput) : ForwardingTrackOutput(real) {
        private var silence = 0L

        override fun format(format: Format) {
            silence = if (format.encoderDelay > 0 && format.sampleRate > 0) format.encoderDelay * 1_000_000L / format.sampleRate else 0
            // se no il decodificatore ne toglie altrettanto da dove si comincia a leggere, anche a metà del file
            super.format(format.buildUpon().setEncoderDelay(0).setEncoderPadding(0).build())
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = super.sampleMetadata(timeUs - silence, flags, size, offset, cryptoData)
    }

    /**
     * L'ultimo processore di un pezzo: ne escono [length] microsecondi esatti. Il suono compresso si legge a blocchi interi, e quello che avanza in fondo a ogni pezzo
     * sposterebbe tutti quelli dopo, un taglio dopo l'altro.
     */
    class Span(private val length: Long) : PcmProcessor() {
        private var left = 0L

        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
            check(inputAudioFormat)
            return inputAudioFormat
        }

        override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
            left = if (isActive) length * sampleRate / 1_000_000 else 0
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val size = inputAudioFormat.bytesPerFrame
            val frames = minOf(left, (inputBuffer.remaining() / size).toLong()).toInt()
            left -= frames
            if (frames > 0) replaceOutputBuffer(frames * size).put(inputBuffer.duplicate().apply { limit(position() + frames * size) }).flip()
            inputBuffer.position(inputBuffer.limit())
        }
    }
}
