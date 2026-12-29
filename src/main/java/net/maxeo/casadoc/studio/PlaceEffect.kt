@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairShape

/** Quanto è spesso il bordo del riquadro: in proporzione, così il video esportato è come l'anteprima. */
internal fun border(width: Int, height: Int) = 4f * minOf(width, height) / 720

internal class PlaceEffect(
    private val sourceAspect: Float?,
    private val index: Int = 0,
    private val lookAt: ((Long) -> PairLook)? = null,
    private val framingAt: ((Long) -> Framing)? = null,
    /** Quando nel riquadro c'è del trasparente: allora l'altra ripresa si disegna anche lì sotto. */
    private val seeThrough: (Long) -> Boolean = { false },
    /** A tutto schermo, e senza un'inquadratura sua, riempie invece di lasciare le bande. */
    private val fill: Boolean = false,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        PlaceProgram(sourceAspect, index, lookAt, framingAt, seeThrough, fill)
}

private class PlaceProgram(
    private val sourceAspect: Float?,
    private val index: Int,
    private val lookAt: ((Long) -> PairLook)?,
    private val framingAt: ((Long) -> Framing)?,
    private val seeThrough: (Long) -> Boolean,
    private val fill: Boolean,
) : BaseGlShaderProgram(false, 1) {
    private val program = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }

    private var width = 1
    private var height = 1
    private var geometry = PairGeometry(1f)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        geometry = PairGeometry(width.toFloat() / height)
        return Size(width, height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val clear = seeThrough(presentationTimeUs)
            // attraverso la seconda a tutto schermo si vede la prima, anche lei intera
            val look = lookAt?.invoke(presentationTimeUs)?.let { if (clear && index == 0 && it.layout == PairLayout.SECOND) it.copy(layout = PairLayout.FIRST) else it }
            val rect = if (look != null) geometry.slot(look, index) else PairRect.FULL.takeIf { framingAt != null || fill }
            val framing = look?.framing(index) ?: framingAt?.invoke(presentationTimeUs) ?: Framing()
            val inset = look?.inset(index) == true
            val radius = if (look?.layout == PairLayout.INSET) geometry.radius(look) else 0f
            // Il bordo resta pulito qualunque sequenza Media3 registri per prima nel compositore.
            val hole = if (look?.layout == PairLayout.INSET && !inset && !clear) geometry.inset(look) else null
            val uv = rect?.let { geometry.crop(it, sourceAspect ?: geometry.aspect, framing, framed = framingAt != null || fill && framing == Framing(), fill = look?.layout == PairLayout.HALVES) } ?: PairRect.FULL
            val soft = look?.soft == true
            val border = if (inset && look?.feather == 0f) look.border else PairBorder.NONE
            val line = look?.takeIf { it.layout == PairLayout.HALVES }?.let(geometry::line)?.takeIf { !it.straight || soft }
            val side = if ((index == 0) != (look?.swapped == true)) 1f else -1f
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uRect", (rect ?: EMPTY).array())
            program.setFloatsUniform("uHole", (hole ?: EMPTY).array())
            program.setFloatsUniform("uUv", uv.array())
            program.setFloatsUniform("uPixels", floatArrayOf(width.toFloat(), height.toFloat()))
            // la seconda sta sotto e passa di un pixel e mezzo oltre la linea: sul bordo sfumato della prima non si vede il nero
            program.setFloatsUniform("uLine", if (line == null) floatArrayOf(0f, 0f, 1f) else floatArrayOf(line.x * side, line.y * side,
                line.reach * height * side + if (index == 0 || soft) 0f else 1.5f))
            program.setFloatUniform("uRadius", radius)
            val sharp = look?.shape == PairShape.TALL && look.corner == 0f && look.size == .32f && look.border == PairBorder.WHITE && !soft
            program.setFloatUniform("uInset", if (inset && !sharp) 1f else 0f)
            program.setFloatUniform("uSharp", if (sharp) 1f else 0f)
            program.setFloatUniform("uBorder", if (border == PairBorder.NONE) 0f else 1f)
            program.setFloatUniform("uThick", border(width, height))
            program.setFloatsUniform("uInk", if (border == PairBorder.ACCENT) ACCENT else WHITE)
            program.setFloatUniform("uSoft", if (!soft) 0f else if (line != null) 2f else 1f)
            // la seconda di solito sta sotto; se ha del trasparente va sopra, e la sfumatura la porta lei
            program.setFloatUniform("uUnder", if (inset && clear) 0f else index.toFloat())
            program.setFloatsUniform("uMask", if (look == null) floatArrayOf(0f, 1f) else floatArrayOf(geometry.feather(look) * height, look.opacity))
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

    private fun PairRect.array() = floatArrayOf(left, top, right, bottom)

    private companion object {
        val EMPTY = PairRect(2f, 2f, 2f, 2f)
        val WHITE = floatArrayOf(1f, 1f, 1f)
        val ACCENT = floatArrayOf(
            ((PairLook.ACCENT shr 16) and 255).toFloat() / 255,
            ((PairLook.ACCENT shr 8) and 255).toFloat() / 255,
            (PairLook.ACCENT and 255).toFloat() / 255,
        )

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vPos;
void main() {
  gl_Position = aFramePosition;
  vPos = vec2(aFramePosition.x * 0.5 + 0.5, 0.5 - aFramePosition.y * 0.5);
}"""

        // «cover» è quanto copre il riquadro r, con la stessa formula di PairGeometry.cover. Sfumando (uSoft), la prima ha la sua parte di ogni punto e
        // la seconda, che sta sotto, c'è tutta
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uRect;
uniform vec4 uHole;
uniform vec4 uUv;
uniform vec2 uPixels;
uniform vec3 uLine;
uniform float uRadius;
uniform float uInset;
uniform float uSharp;
uniform float uBorder;
uniform float uThick;
uniform vec3 uInk;
uniform float uSoft;
uniform float uUnder;
uniform vec2 uMask;
varying vec2 vPos;

float edge(vec2 p, vec4 r) {
  vec2 halfSize = (r.zw - r.xy) * uPixels * 0.5;
  float radius = min(halfSize.x, halfSize.y) * uRadius;
  vec2 d = abs((p - (r.xy + r.zw) * 0.5) * uPixels) - halfSize + radius;
  return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}

float cover(vec2 p, vec4 r) {
  float soft = max(uMask.x, 0.75);
  return uMask.y * (1.0 - smoothstep(-soft, uMask.x > 0.0 ? 0.0 : 0.75, edge(p, r)));
}

void main() {
  vec2 p = vPos;
  vec2 size = uRect.zw - uRect.xy;
  if (size.x <= 0.0 || size.y <= 0.0) { gl_FragColor = vec4(0.0); return; }
  float d = edge(p, uRect);
  float mask = uInset > 0.5
      ? 1.0 - smoothstep(-0.75, 0.75, d)
      : step(uRect.x, p.x) * step(uRect.y, p.y) * (1.0 - step(uRect.z, p.x)) * (1.0 - step(uRect.w, p.y));
  mask *= 1.0 - smoothstep(-0.75, 0.75, dot(p * uPixels, uLine.xy) - uLine.z);
  float hole = edge(p, uHole);
  mask *= uSharp > 0.5 ? 1.0 - step(hole, 0.0) : smoothstep(-1.5, 0.0, hole);
  if (uSoft > 1.5) mask = uUnder > 0.5 ? 1.0 : 1.0 - smoothstep(-uMask.x, uMask.x, dot(p * uPixels, uLine.xy) - uLine.z);
  else if (uSoft > 0.5) mask = uInset > 0.5 ? (uUnder > 0.5 ? step(d, 0.75) : cover(p, uRect)) : (uUnder > 0.5 ? 1.0 : 1.0 - cover(p, uHole));
  if (mask <= 0.0) { gl_FragColor = vec4(0.0); return; }
  vec2 at = (p - uRect.xy) / size;
  vec2 uv = clamp(mix(uUv.xy, uUv.zw, uSoft > 1.5 ? at : clamp(at, 0.0, 1.0)), 0.0, 1.0);
  vec4 shot = texture2D(uTexSampler, vec2(uv.x, 1.0 - uv.y));
  float stroke = uBorder * (uSharp > 0.5 ? 1.0 - step(d, -uThick) : smoothstep(-uThick - 0.75, -uThick + 0.75, d));
  gl_FragColor = vec4(mix(shot.rgb, uInk, stroke), mask * max(shot.a, stroke));
}"""
    }
}
