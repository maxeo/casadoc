@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.Look
import net.maxeo.casadoc.video.TransitionKind

/**
 * Effetti e transizioni di un pezzo, in un solo passaggio GL. [local] porta il tempo del fotogramma all'istante dall'inizio del pezzo.
 * Dissolvenza e tendina mostrano il fotogramma fermo del bordo dell'altro pezzo: [before] è l'ultimo del pezzo prima, [after] il primo del seguente.
 */
class LookEffect(private val looks: ClipLooks, private val before: Bitmap?, private val after: Bitmap?, private val local: (Long) -> Long) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = LookProgram(this)

    override fun isNoOp(inputWidth: Int, inputHeight: Int) = false

    internal fun lookAt(time: Long): Look = looks.at(local(time))
    internal val stills get() = before to after

    /** Gli effetti del fotogramma fermo: quelli che ha il suo pezzo sul taglio. */
    internal fun otherEffects(look: Look) = if (look.incoming) looks.effectsBefore else looks.effectsAfter
}

private class LookProgram(private val effect: LookEffect) : BaseGlShaderProgram(false, 1) {
    private val program = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var width = 1
    private var height = 1
    private var before = 0
    private var after = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    private fun texture(b: Bitmap?): Int = if (b == null || b.isRecycled) 0 else GlUtil.createTexture(b)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val look = effect.lookAt(presentationTimeUs)
            val (b, a) = effect.stills
            if (before == 0 && b != null) before = texture(b)
            if (after == 0 && a != null) after = texture(a)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            val other = if (look.incoming) before else after
            program.setSamplerTexIdUniform("uOther", if (other != 0) other else inputTexId, 1)
            program.setFloatUniform("uHasOther", if (other != 0) 1f else 0f)
            val on = look.effects
            colors("uColor", "uShift", on)
            colors("uOtherColor", "uOtherShift", effect.otherEffects(look))
            val d = look.amount.coerceIn(0f, 1f)
            val t = look.transition
            // il raggio dello sfocato, in frazione della larghezza (nel mockup 3 px su 160)
            var blur = if (EffectKind.BLUR in on) 0.019f else 0f
            if (t == TransitionKind.BLUR) blur = maxOf(blur, d * 0.056f)
            if (t == TransitionKind.STREAK) blur = maxOf(blur, 0.025f)
            program.setFloatsUniform("uBlur", floatArrayOf(blur, blur * width / height.coerceAtLeast(1)))
            program.setFloatUniform("uKind", (t?.ordinal ?: -1).toFloat())
            program.setFloatUniform("uAmount", d)
            program.setFloatUniform("uIncoming", if (look.incoming) 1f else 0f)
            program.setFloatUniform("uFlash", if (look.flash) 1f else 0f)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    /** La matrice dei colori, da righe 4×5 a mat3 per colonne più lo spostamento. */
    private fun colors(color: String, shift: String, on: Set<EffectKind>) {
        val m = colorMatrix(on)
        program.setFloatsUniform(color, floatArrayOf(m[0], m[5], m[10], m[1], m[6], m[11], m[2], m[7], m[12]))
        program.setFloatsUniform(shift, floatArrayOf(m[4] / 255f, m[9] / 255f, m[14] / 255f))
    }

    override fun release() {
        super.release()
        try {
            program.delete()
            if (before != 0) GlUtil.deleteTexture(before)
            if (after != 0) GlUtil.deleteTexture(after)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}"""

        // l'ordine dei tipi è quello di TransitionKind: DISSOLVE, BLACK, WIPE, STREAK, FLASH, BLUR. Con la scia (3) l'immagine scivola via
        // allargandosi; con la tendina (2), prima del taglio il pezzo seguente entra da sinistra fino a metà, dopo quello di prima esce a destra
        // otherAt legge il fotogramma fermo, che viene da una Bitmap e ha la prima riga in alto: al contrario di quelli del video
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uOther;
uniform float uHasOther;
uniform mat3 uColor;
uniform vec3 uShift;
uniform mat3 uOtherColor;
uniform vec3 uOtherShift;
uniform vec2 uBlur;
uniform float uKind;
uniform float uAmount;
uniform float uIncoming;
uniform float uFlash;
varying vec2 vTexSamplingCoord;

vec3 otherAt(vec2 uv) {
  return clamp(uOtherColor * texture2D(uOther, vec2(uv.x, 1.0 - uv.y)).rgb + uOtherShift, 0.0, 1.0);
}

vec4 sampleAt(vec2 uv) {
  if (uBlur.x <= 0.0) return texture2D(uTexSampler, uv);
  vec4 sum = vec4(0.0);
  float total = 0.0;
  for (int i = -3; i <= 3; i++) {
    for (int j = -3; j <= 3; j++) {
      vec2 o = vec2(float(i), float(j)) / 3.0;
      float w = exp(-dot(o, o) * 2.0);
      sum += texture2D(uTexSampler, clamp(uv + o * uBlur, 0.0, 1.0)) * w;
      total += w;
    }
  }
  return sum / total;
}

void main() {
  vec2 uv = vTexSamplingCoord;
  float k = uKind;
  if (abs(k - 3.0) < 0.5) {
    float dir = uIncoming > 0.5 ? 1.0 : -1.0;
    uv.x = (uv.x - 0.5 - dir * uAmount * 0.6) / (1.0 + 0.6 * uAmount) + 0.5;
  }
  vec4 color = sampleAt(uv);
  vec3 c = color.rgb;
  c = clamp(uColor * c + uShift, 0.0, 1.0);
  if (abs(k - 0.0) < 0.5 && uHasOther > 0.5) {
    c = mix(c, otherAt(vTexSamplingCoord), uAmount * 0.5);
  } else if (abs(k - 1.0) < 0.5) {
    c = mix(c, vec3(0.0), uAmount);
  } else if (abs(k - 2.0) < 0.5 && uHasOther > 0.5) {
    float p = uIncoming > 0.5 ? 1.0 - uAmount * 0.5 : uAmount * 0.5;
    bool other = uIncoming > 0.5 ? vTexSamplingCoord.x > p : vTexSamplingCoord.x < p;
    if (other) c = otherAt(vTexSamplingCoord);
  } else if (abs(k - 4.0) < 0.5) {
    c = mix(c, vec3(1.0), uFlash * uAmount);
  }
  gl_FragColor = vec4(c, 1.0);
}"""
    }
}

/**
 * Dove sta una delle due riprese nel fotogramma, che ha già la misura del risultato: dentro [rect] (sinistra, alto, destra, basso, da 0 a 1),
 * riempito tagliando i bordi; fuori è trasparente, e così dentro [hole], dove si vede l'altra. Con [border] un filo bianco intorno.
 * [aspect] è la forma della ripresa, larghezza su altezza.
 */
class PlaceEffect(private val rect: FloatArray?, private val hole: FloatArray?, private val aspect: Float, private val border: Boolean) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = PlaceProgram(rect, hole, aspect, border)
}

private class PlaceProgram(private val rect: FloatArray?, private val hole: FloatArray?, private val aspect: Float, private val border: Boolean) : BaseGlShaderProgram(false, 1) {
    private val program = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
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
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            val r = rect ?: floatArrayOf(0f, 0f, 0f, 0f)
            // il fotogramma che arriva è già adattato con le bande: la ripresa vera ne occupa solo una parte
            val frame = width.toFloat() / height
            val (sw, sh) = if (aspect > frame) 1f to frame / aspect else aspect / frame to 1f
            program.setFloatsUniform("uRect", r)
            program.setFloatsUniform("uHole", hole ?: floatArrayOf(2f, 2f, 2f, 2f))
            program.setFloatsUniform("uSource", floatArrayOf(sw, sh))
            program.setFloatsUniform("uPixel", floatArrayOf(1f / width, 1f / height))
            program.setFloatUniform("uBorder", if (border) 1f else 0f)
            program.setFloatUniform("uFrame", frame)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vPos;
void main() {
  gl_Position = aFramePosition;
  vPos = vec2(aFramePosition.x * 0.5 + 0.5, 0.5 - aFramePosition.y * 0.5);
}"""

        // vPos ha l'origine in alto a sinistra, come i rettangoli; la ripresa riempie il rettangolo, tagliando al centro quello che avanza
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uRect;
uniform vec4 uHole;
uniform vec2 uSource;
uniform vec2 uPixel;
uniform float uBorder;
uniform float uFrame;
varying vec2 vPos;

bool within(vec2 p, vec4 r) { return p.x >= r.x && p.x <= r.z && p.y >= r.y && p.y <= r.w; }

void main() {
  vec2 p = vPos;
  if (!within(p, uRect) || within(p, uHole)) { gl_FragColor = vec4(0.0); return; }
  vec2 size = vec2(uRect.z - uRect.x, uRect.w - uRect.y);
  vec2 q = (p - uRect.xy) / size;
  float boxAspect = size.x * uFrame / size.y;
  float srcAspect = uSource.x * uFrame / uSource.y;
  vec2 scale = boxAspect > srcAspect ? vec2(1.0, srcAspect / boxAspect) : vec2(boxAspect / srcAspect, 1.0);
  q = (q - 0.5) * scale + 0.5;
  vec2 uv = 0.5 + (q - 0.5) * uSource;
  vec4 c = texture2D(uTexSampler, vec2(uv.x, 1.0 - uv.y));
  if (uBorder > 0.5) {
    vec2 e = min(p - uRect.xy, uRect.zw - p) / uPixel;
    if (min(e.x, e.y) < 4.0) c = vec4(1.0);
  }
  gl_FragColor = vec4(c.rgb, 1.0);
}"""
    }
}
