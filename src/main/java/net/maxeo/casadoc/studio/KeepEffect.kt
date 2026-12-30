@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.video.KeepNow
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.ZonePoints
import net.maxeo.casadoc.video.ZoneShape
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * «Tieni»: fuori dalla forma la ripresa sparisce. Viene dopo le zone nascoste e i colori, e prima di mettere la ripresa al suo posto: può solo togliere, mai rimettere quello che una zona
 * ha coperto. [aspect] è la forma dell'immagine senza le bande nere, che spariscono anche loro. Con [strict], se non si riesce a disegnarla è un errore; se no non si vede niente.
 */
internal class KeepEffect(private val aspect: Float?, private val outside: Outside, private val strict: Boolean, private val keepAt: (Long) -> KeepNow?) : GlEffect {
    /** Che cosa c'è fuori: niente, il nero dove sotto non c'è altro, o l'immagine scurita mentre si sceglie la forma. */
    enum class Outside { CLEAR, BLACK, DIM }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = program()

    fun program(): BaseGlShaderProgram = KeepProgram(aspect, outside, strict, keepAt)

    override fun isNoOp(inputWidth: Int, inputHeight: Int) = false
}

private class KeepProgram(private val aspect: Float?, private val outside: KeepEffect.Outside, private val strict: Boolean, private val keepAt: (Long) -> KeepNow?) : BaseGlShaderProgram(false, 1) {
    private val painter = try {
        KeepPainter()
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            painter.draw(inputTexId, width, height, aspect, keepAt(presentationTimeUs), outside, strict)
        } catch (e: Exception) {
            throw e as? VideoFrameProcessingException ?: VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            painter.release()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }
}

/**
 * Disegna la parte da tenere, col contesto OpenGL di chi chiama. Il rettangolo lo calcola lo shader. Delle altre forme si tiene una texture con la distanza dal bordo, dentro e fuori: spostandola,
 * ingrandendola o girandola resta la stessa. La maschera di [ZonePainter] non basta: lì il bordo è approssimato per eccesso, e dentro la distanza non c'è.
 */
private class KeepPainter {
    private val program = fullProgram(SecondProgram.VERTEX, FRAGMENT)
    private val mask = IntArray(1)
    private val bytes = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())
    private var points: List<PairPoint>? = null
    private var shape = 0f

    /** La metà della forma, e fin dove arriva la texture: in altezze dell'immagine, a grandezza 1. */
    private var half = PairPoint(0f, 0f)
    private var reach = PairPoint(0f, 0f)

    /** [now] null: la forma non c'è ancora, e si vede tutto. [topDown]: la prima riga della texture è quella in alto, come in una Bitmap. */
    fun draw(input: Int, width: Int, height: Int, aspect: Float?, now: KeepNow?, outside: KeepEffect.Outside, strict: Boolean, topDown: Boolean = false) {
        val known = aspect != null && aspect.isFinite() && aspect > 0
        if (now != null && !known && strict) error("no shape for the kept part")
        val frame = width.toFloat() / height
        val own = if (known) aspect!! else frame
        val w = if (own > frame) width.toFloat() else height * own
        val h = if (own > frame) width / own else height.toFloat()
        val left = (width - w) / 2
        val top = (height - h) / 2
        val z = now?.zone
        if (z != null) measure(z.base, own, z.shape == ZoneShape.RECTANGLE)
        val size = (z?.scale ?: 1f) * h
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", input, 0)
        program.setSamplerTexIdUniform("uMask", if (mask[0] != 0) mask[0] else input, 1)
        // 0 tutta, 1 niente, 2 il rettangolo, 3 la texture
        program.setFloatUniform("uWay", if (z == null) 0f else if (!known) 1f else if (z.shape == ZoneShape.RECTANGLE) 2f else 3f)
        program.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
        program.setFloatsUniform("uImage", floatArrayOf(left, top, left + w, top + h))
        program.setFloatsUniform("uCenter", floatArrayOf((z?.x ?: 0f) * w + left, (z?.y ?: 0f) * h + top))
        val turn = (z?.turn ?: 0f) * PI / 180
        program.setFloatsUniform("uTurn", floatArrayOf(cos(turn).toFloat(), sin(turn).toFloat()))
        program.setFloatsUniform("uHalf", floatArrayOf(half.x * size, half.y * size))
        program.setFloatsUniform("uReach", floatArrayOf(max(reach.x * size, .01f), max(reach.y * size, .01f)))
        program.setFloatUniform("uSoft", max((now?.soft ?: 0f) * min(half.x, half.y) * size, 1.5f))
        program.setFloatUniform("uOutside", outside.ordinal.toFloat())
        program.setFloatUniform("uTopDown", if (topDown) 1f else 0f)
        program.quad()
    }

    private fun measure(base: List<PairPoint>, aspect: Float, plain: Boolean) {
        if (base == points && aspect == shape) return
        val line = base.map { PairPoint(it.x * aspect, it.y) }
        half = PairPoint(line.maxOf { abs(it.x) }, line.maxOf { abs(it.y) })
        reach = PairPoint(half.x * MARGIN, half.y * MARGIN)
        if (!plain) {
            val most = max(reach.x, reach.y)
            bytes.clear()
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                val (px, py) = ((x + .5f) / SIDE * 2 - 1) * reach.x to ((y + .5f) / SIDE * 2 - 1) * reach.y
                val out = ZonePoints.distance(line, px, py)
                val far = if (out > 0) out else -within(line, px, py)
                // sedici bit: con otto il bordo di una forma grande andrebbe a scalini
                val v = ((far / most * .5f + .5f) * 65535).roundToInt().coerceIn(0, 65535)
                bytes.put((v shr 8).toByte()).put(v.toByte()).put(0).put(-1)
            }
            bytes.flip()
            fill()
        }
        points = base
        shape = aspect
    }

    /** Quanto un punto dentro la forma è lontano dal suo bordo. */
    private fun within(line: List<PairPoint>, x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        for (i in line.indices) {
            val a = line[i]
            val b = line[(i + 1) % line.size]
            val vx = b.x - a.x
            val vy = b.y - a.y
            val long = vx * vx + vy * vy
            val t = if (long == 0f) 0f else (((x - a.x) * vx + (y - a.y) * vy) / long).coerceIn(0f, 1f)
            val dx = x - a.x - vx * t
            val dy = y - a.y - vy * t
            least = min(least, dx * dx + dy * dy)
        }
        return kotlin.math.sqrt(least)
    }

    private fun fill() {
        val fresh = mask[0] == 0
        if (fresh) GLES20.glGenTextures(1, mask, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mask[0])
        if (fresh) {
            // un numero in due byte: a mescolare i vicini pensa lo shader
            for (filter in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, filter, GLES20.GL_NEAREST)
            for (wrap in listOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, wrap, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SIDE, SIDE, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        } else GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, SIDE, SIDE, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        GlUtil.checkGlError()
    }

    fun release() {
        program.delete()
        if (mask[0] != 0) GlUtil.deleteTexture(mask[0])
        mask[0] = 0
    }

    private companion object {
        /** I punti sul lato della texture. */
        const val SIDE = 96

        /** Un po' più grande della forma, perché il bordo stia tutto dentro. */
        const val MARGIN = 1.06f

        // le coordinate sono in punti, dall'alto a sinistra. Una Bitmap ha i colori già moltiplicati per la trasparenza: qui si dividono
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uMask;
uniform float uWay;
uniform vec2 uSize;
uniform vec4 uImage;
uniform vec2 uCenter;
uniform vec2 uTurn;
uniform vec2 uHalf;
uniform vec2 uReach;
uniform float uSoft;
uniform float uOutside;
uniform float uTopDown;
varying vec2 vPos;
const float SIDE = $SIDE.0;
float cell(vec2 at) {
  vec2 v = floor(texture2D(uMask, (at + 0.5) / SIDE).rg * 255.0 + 0.5);
  return ((v.x * 256.0 + v.y) / 65535.0 * 2.0 - 1.0) * max(uReach.x, uReach.y);
}
float kept(vec2 p) {
  if (uWay < 0.5) return 1.0;
  if (uWay < 1.5 || p.x < uImage.x || p.y < uImage.y || p.x > uImage.z || p.y > uImage.w) return 0.0;
  vec2 d = p - uCenter;
  vec2 own = vec2(d.x * uTurn.x + d.y * uTurn.y, d.y * uTurn.x - d.x * uTurn.y);
  float far;
  if (uWay < 2.5) {
    vec2 q = abs(own) - uHalf;
    far = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0);
  } else {
    vec2 at = (own / uReach * 0.5 + 0.5) * SIDE - 0.5;
    if (at.x < 0.0 || at.y < 0.0 || at.x > SIDE - 1.0 || at.y > SIDE - 1.0) return 0.0;
    vec2 low = floor(at);
    vec2 f = at - low;
    far = mix(mix(cell(low), cell(low + vec2(1.0, 0.0)), f.x), mix(cell(low + vec2(0.0, 1.0)), cell(low + vec2(1.0, 1.0)), f.x), f.y);
  }
  return smoothstep(0.0, uSoft, -far);
}
void main() {
  vec4 c = texture2D(uTexSampler, vPos);
  if (uTopDown > 0.5 && c.a > 0.0) c.rgb = min(c.rgb / c.a, 1.0);
  float k = kept(vec2(vPos.x, uTopDown > 0.5 ? vPos.y : 1.0 - vPos.y) * uSize);
  if (uOutside < 0.5) gl_FragColor = vec4(c.rgb, c.a * k);
  else if (uOutside < 1.5) gl_FragColor = vec4(c.rgb * c.a * k, 1.0);
  else gl_FragColor = vec4(c.rgb * mix(0.3, 1.0, k), c.a);
}"""
    }
}

/** La parte da tenere di un'immagine ferma, con lo stesso shader del video: per i fermi delle dissolvenze e la copertina. */
internal object KeepPictures {
    /**
     * [picture], che dentro le bande nere ha la forma [aspect], senza quello che sta fuori da [now]: trasparente, o nero con [black]. Se non si riesce è un errore con [strict], se no non
     * resta niente. Bloccante.
     */
    fun cut(picture: Bitmap, now: KeepNow, aspect: Float?, black: Boolean, strict: Boolean): Bitmap = try {
        LookPictures.offscreen(picture) { from, w, h ->
            val painter = KeepPainter()
            try {
                painter.draw(from, w, h, aspect, now, if (black) KeepEffect.Outside.BLACK else KeepEffect.Outside.CLEAR, strict, topDown = true)
                LookPictures.read(w, h, transparent = !black)
            } finally {
                painter.release()
            }
        }
    } catch (e: Exception) {
        if (strict) throw e
        AppLog.error("CasadocStudio", LogEvent.TRIM, e)
        Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888).apply { if (black) eraseColor(Color.BLACK) }
    }
}
