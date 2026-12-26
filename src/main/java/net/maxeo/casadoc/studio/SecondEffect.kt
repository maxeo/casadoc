@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.File

/**
 * Disegna la seconda ripresa sotto la prima, già messa al suo posto. Con due sequenze il lettore di Media3 (1.9.5, e fino alla 1.11 il codice è lo
 * stesso) si ferma ai tagli, perché le due si aspettano a vicenda, ed esportando ai tagli escono fotogrammi neri o mescolati. [timeAt] dà l'istante del file per un istante del montaggio,
 * o null quando la seconda non si vede; [looks] sono i suoi effetti; [live] se si sta guardando,
 * e allora un fotogramma in ritardo si salta. Con [still] il file è una foto. [over] dice quando va sopra la prima: di solito non importa, perché
 * si toccano e basta.
 */
internal class SecondEffect(val file: File, val aspect: Float?, val looks: List<GlEffect>, val live: Boolean, val still: Boolean = false, val over: (Long) -> Boolean = { false }, val timeAt: (Long) -> Long?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        SecondProgram(this, looks.map { it.toGlShaderProgram(context, useHdr) as BaseGlShaderProgram })
}

private class SecondProgram(private val effect: SecondEffect, private val looks: List<BaseGlShaderProgram>) : BaseGlShaderProgram(false, 1) {
    private val source: GlProgram
    private val blend: GlProgram
    private var width = 1
    private var height = 1

    /**
     * Texture e framebuffer: due d'appoggio, che i passaggi si alternano, e da [COPY] in poi le copie degli ultimi due fotogrammi decodificati. Da
     * fermo l'anteprima ridisegna sempre quello che si vede e il seguente: con le copie non si torna indietro nel file ogni volta.
     */
    private val textures = IntArray(COPY + 2)
    private val buffers = IntArray(COPY + 2)

    /** L'istante chiesto per ogni copia, e quella del fotogramma che è nel decodificatore: 0 se non ce n'è ancora. */
    private val times = LongArray(COPY + 2)
    private var held = 0

    // il decodificatore nasce al primo fotogramma che serve: così al taglio quello del pezzo prima è già chiuso
    private var frames: TakeFrames? = null
    private var failed = false

    init {
        try {
            source = GlProgram(VERTEX, SOURCE)
            blend = GlProgram(VERTEX, BLEND)
            for (p in listOf(source, blend)) p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        try {
            dropBuffers()
            held = 0
            times.fill(NONE)
            for (i in textures.indices) {
                textures[i] = GlUtil.createTexture(width, height, false)
                buffers[i] = GlUtil.createFboForTexture(textures[i])
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        for (l in looks) l.configure(width, height)
        return Size(width, height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val target = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            val second = effect.timeAt(presentationTimeUs)?.let { draw(it, presentationTimeUs) }
            GlUtil.focusFramebufferUsingCurrentContext(target[0], width, height)
            GlUtil.clearFocusedBuffers()
            blend.use()
            blend.setSamplerTexIdUniform("uFirst", inputTexId, 0)
            blend.setSamplerTexIdUniform("uSecond", second ?: inputTexId, 1)
            blend.setFloatUniform("uHasSecond", if (second != null) 1f else 0f)
            blend.setFloatUniform("uOver", if (effect.over(presentationTimeUs)) 1f else 0f)
            quad(blend)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    /** La texture con la seconda ripresa al suo posto; null se non si riesce a leggere, e allora si vede solo la prima. */
    private fun draw(at: Long, time: Long): Int? {
        var from = copy(at)
        if (from == 0) return null
        for ((i, l) in looks.withIndex()) {
            GlUtil.focusFramebufferUsingCurrentContext(buffers[i % 2], width, height)
            GlUtil.clearFocusedBuffers()
            l.drawFrame(textures[from], time)
            from = i % 2
        }
        return textures[from]
    }

    /** La copia col fotogramma di [at], che si decodifica se non c'è già; 0 se non c'è niente da mostrare. */
    private fun copy(at: Long): Int {
        if (failed) return 0
        for (i in COPY until times.size) if (times[i] == at) return i
        if (effect.still) return if (held > 0) held else photo()
        val f = try {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + UNIT)
            val f = frames ?: TakeFrames(effect.file, if (effect.live) 2 else 30).also { frames = it }
            val shown = f.show(at)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            when (shown) {
                TakeFrames.Shown.NOTHING -> if (held > 0 || effect.live) return held else error("no frame at $at")
                TakeFrames.Shown.SAME -> if (held > 0) return held
                TakeFrames.Shown.NEW -> Unit
            }
            f
        } catch (e: Exception) {
            // nel file non può mancare senza che si sappia
            if (!effect.live) throw VideoFrameProcessingException(e)
            failed = true
            AppLog.error("CasadocStudio", LogEvent.TRIM, e)
            return 0
        }
        held = if (held == COPY) COPY + 1 else COPY
        // un fotogramma arrivato in ritardo non è quello giusto: la prossima volta si va avanti a cercarlo
        times[held] = if (f.late) NONE else at
        GlUtil.focusFramebufferUsingCurrentContext(buffers[held], width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val frame = width.toFloat() / height
        val aspect = effect.aspect ?: frame
        source.use()
        source.setSamplerTexIdUniform("uTexSampler", f.texture, UNIT)
        source.setFloatsUniform("uMatrix", f.matrix)
        // intera nel fotogramma, con le bande nere: come fa Presentation con la prima
        source.setFloatsUniform("uFit", if (aspect > frame) floatArrayOf(1f, frame / aspect) else floatArrayOf(aspect / frame, 1f))
        quad(source)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        return held
    }

    /** La foto nella copia, già dritta e con le bande nere. */
    private fun photo(): Int {
        val b = Sources.frame(effect.file, 0, width, height)
        if (b == null) {
            if (!effect.live) throw VideoFrameProcessingException("no photo")
            failed = true
            return 0
        }
        val image = GlUtil.createTexture(b)
        b.recycle()
        GlUtil.focusFramebufferUsingCurrentContext(buffers[COPY], width, height)
        val p = GlProgram(VERTEX, PHOTO)
        p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        p.use()
        p.setSamplerTexIdUniform("uTexSampler", image, 0)
        quad(p)
        p.delete()
        GlUtil.deleteTexture(image)
        held = COPY
        return held
    }

    private fun quad(p: GlProgram) {
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun dropBuffers() {
        for (i in textures.indices) {
            if (buffers[i] != 0) GlUtil.deleteFbo(buffers[i])
            if (textures[i] != 0) GlUtil.deleteTexture(textures[i])
            buffers[i] = 0
            textures[i] = 0
        }
    }

    override fun release() {
        super.release()
        frames?.release()
        frames = null
        for (l in looks) l.release()
        try {
            dropBuffers()
            source.delete()
            blend.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val COPY = 2
        const val NONE = Long.MIN_VALUE

        /** L'unità di texture del decodificatore: sulla 0 lavora la prima ripresa, e a volte al suo posto si vedeva la seconda. */
        const val UNIT = 7

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vPos;
void main() {
  gl_Position = aFramePosition;
  vPos = aFramePosition.xy * 0.5 + 0.5;
}"""

        const val SOURCE = """
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform samplerExternalOES uTexSampler;
uniform mat4 uMatrix;
uniform vec2 uFit;
varying vec2 vPos;
void main() {
  vec2 p = (vPos - 0.5) / uFit + 0.5;
  vec2 inside = step(vec2(0.0), p) * step(p, vec2(1.0));
  vec3 c = texture2D(uTexSampler, (uMatrix * vec4(clamp(p, 0.0, 1.0), 0.0, 1.0)).xy).rgb;
  gl_FragColor = vec4(c * inside.x * inside.y, 1.0);
}"""

        // una Bitmap ha la prima riga in alto
        const val PHOTO = """
precision highp float;
uniform sampler2D uTexSampler;
varying vec2 vPos;
void main() {
  gl_FragColor = vec4(texture2D(uTexSampler, vec2(vPos.x, 1.0 - vPos.y)).rgb, 1.0);
}"""

        const val BLEND = """
precision highp float;
uniform sampler2D uFirst;
uniform sampler2D uSecond;
uniform float uHasSecond;
uniform float uOver;
varying vec2 vPos;
void main() {
  vec4 a = texture2D(uFirst, vPos);
  vec4 b = texture2D(uSecond, vPos);
  if (uOver > 0.5) gl_FragColor = vec4(mix(a.rgb * a.a, b.rgb, b.a * uHasSecond), 1.0);
  else gl_FragColor = vec4(a.rgb * a.a + b.rgb * b.a * uHasSecond * (1.0 - a.a), 1.0);
}"""
    }
}
