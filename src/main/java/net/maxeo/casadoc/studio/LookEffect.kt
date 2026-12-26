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
 * [photo]: Media3 porta le foto da sRGB alla curva dei video BT.709 e le scurisce; qui tornano com'erano (provato su Media3 1.9.5).
 * [part] divide il lavoro quando c'è una disposizione: i colori vanno prima, la dissolvenza sull'immagine già composta.
 */
class LookEffect(private val looks: ClipLooks, private val before: Bitmap?, private val after: Bitmap?, internal val part: Part = Part.ALL, internal val photo: Boolean = false, private val local: (Long) -> Long) : GlEffect {
    enum class Part { ALL, COLORS, CROSS }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = LookProgram(this)

    override fun isNoOp(inputWidth: Int, inputHeight: Int) = false

    internal fun lookAt(time: Long): Look = looks.at(local(time)).let { look ->
        when (part) {
            Part.ALL -> look
            Part.COLORS -> if (look.transition?.usesStill == true) Look(look.effects) else look
            Part.CROSS -> if (look.transition?.usesStill == true) look.copy(effects = emptySet()) else Look(emptySet())
        }
    }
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
            // sull'immagine composta il contorno del riquadro resta trasparente; prima invece le bande devono coprire
            program.setFloatUniform("uPhoto", if (effect.photo) 1f else 0f)
            program.setFloatUniform("uKeepAlpha", if (effect.part == LookEffect.Part.CROSS) 1f else 0f)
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
        // photoColor va dalla curva BT.709 alla luce, e da lì a sRGB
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
uniform float uKeepAlpha;
uniform float uPhoto;
varying vec2 vTexSamplingCoord;

vec3 photoColor(vec3 v) {
  vec3 light = mix(v / 4.5, pow((v + 0.099) / 1.099, vec3(1.0 / 0.45)), step(0.081, v));
  return mix(light * 12.92, 1.055 * pow(max(light, 0.0), vec3(1.0 / 2.4)) - 0.055, step(0.0031308, light));
}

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
  vec3 c = uPhoto > 0.5 ? photoColor(color.rgb) : color.rgb;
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
  gl_FragColor = vec4(c, uKeepAlpha > 0.5 ? color.a : 1.0);
}"""
    }
}
