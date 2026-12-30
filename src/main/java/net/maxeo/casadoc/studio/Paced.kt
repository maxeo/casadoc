package net.maxeo.casadoc.studio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.PassthroughShaderProgram
import androidx.media3.effect.TimestampAdjustment
import net.maxeo.casadoc.video.Speed

/**
 * Come si dice a Media3 (1.9.5) che un pezzo va più piano o più veloce. Il suo `setSpeed` da solo cambia il tono della voce e dal secondo pezzo in poi mette i
 * fotogrammi fuori posto (`SpeedDeviceTest`): nella sequenza della striscia A il tempo si cambia quindi qui, all'immagine e al suono.
 */
@OptIn(UnstableApi::class)
internal object Paced {
    /** Il suono di un pezzo della striscia A: più lento o più veloce, con lo stesso tono. */
    fun audio(speed: Float): List<AudioProcessor> = if (speed == 1f) emptyList() else listOf(SonicAudioProcessor().apply { setSpeed(speed) })

    /** Nelle altre sequenze l'anteprima vuole `setSpeed`: questo rimette a posto il tono. */
    fun tone(speed: Float): List<AudioProcessor> = if (speed == 1f) emptyList() else listOf(SonicAudioProcessor().apply { setPitch(1 / speed) })

    fun constant(speed: Float): SpeedProvider = object : SpeedProvider {
        override fun getSpeed(timeUs: Long) = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
    }

    /** Primo effetto di un pezzo che comincia a [from] nel montaggio; con [thin] i fotogrammi diventati troppo fitti si saltano. */
    fun video(from: Long, speed: Float, thin: Boolean): List<Effect> =
        listOfNotNull(TimestampAdjustment({ time, to -> to.onTimestamp(from + Speed.elapsed(time - from, speed)) }, constant(speed)), if (thin && speed > 1f) Thinned else null)

    /** Una ripresa a 30 fotogrammi al secondo, a 4× ne avrebbe 120: non tutti i lettori li reggono, e a occhio non cambia niente. */
    private object Thinned : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : PassthroughShaderProgram() {
            private var last = C.TIME_UNSET

            override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
                if (last == C.TIME_UNSET || presentationTimeUs - last >= CLOSEST) {
                    last = presentationTimeUs
                    super.queueInputFrame(glObjectsProvider, inputTexture, presentationTimeUs)
                } else {
                    inputListener.onInputFrameProcessed(inputTexture)
                    inputListener.onReadyToAcceptInputFrame()
                }
            }

            override fun flush() {
                last = C.TIME_UNSET
                super.flush()
            }
        }
    }

    /** Un sessantesimo di secondo, un po' meno: i tempi delle riprese dei telefoni ballano. */
    private const val CLOSEST = 15_000L
}
