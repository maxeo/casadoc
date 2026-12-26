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

internal class PlaceEffect(
    private val sourceAspect: Float?,
    private val index: Int = 0,
    private val lookAt: ((Long) -> PairLook)? = null,
    private val framingAt: ((Long) -> Framing)? = null,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        PlaceProgram(sourceAspect, index, lookAt, framingAt)
}

private class PlaceProgram(
    private val sourceAspect: Float?,
    private val index: Int,
    private val lookAt: ((Long) -> PairLook)?,
    private val framingAt: ((Long) -> Framing)?,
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
    private var content = PairRect.FULL

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        geometry = PairGeometry(width.toFloat() / height)
        content = geometry.fit(sourceAspect ?: geometry.aspect)
        return Size(width, height)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val look = lookAt?.invoke(presentationTimeUs)
            val rect = if (look != null) geometry.slot(look, index) else PairRect.FULL.takeIf { framingAt != null }
            val framing = look?.framing(index) ?: framingAt?.invoke(presentationTimeUs) ?: Framing()
            val inset = rect != null && rect != PairRect.FULL && look?.layout == PairLayout.INSET
            val radius = if (look?.layout == PairLayout.INSET) geometry.radius(look) else 0f
            // Il bordo resta pulito qualunque sequenza Media3 registri per prima nel compositore.
            val hole = if (rect == PairRect.FULL && look?.layout == PairLayout.INSET) geometry.inset(look) else null
            val cover = rect != null && (rect != PairRect.FULL || framing != Framing() || framingAt != null)
            val uv = if (cover) {
                val window = geometry.window(checkNotNull(rect), sourceAspect ?: geometry.aspect, framing, keepCenter = framingAt != null)
                PairRect(content.left + window.left * content.width, content.top + window.top * content.height,
                    content.left + window.right * content.width, content.top + window.bottom * content.height)
            } else PairRect.FULL
            val border = if (inset) checkNotNull(look).border else PairBorder.NONE
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uRect", (rect ?: EMPTY).array())
            program.setFloatsUniform("uHole", (hole ?: EMPTY).array())
            program.setFloatsUniform("uUv", uv.array())
            program.setFloatsUniform("uPixels", floatArrayOf(width.toFloat(), height.toFloat()))
            program.setFloatUniform("uRadius", radius)
            val sharp = look?.shape == PairShape.TALL && look.corner == 0f && look.size == .32f && look.border == PairBorder.WHITE
            program.setFloatUniform("uInset", if (inset && !sharp) 1f else 0f)
            program.setFloatUniform("uSharp", if (sharp) 1f else 0f)
            program.setFloatUniform("uBorder", if (border == PairBorder.NONE) 0f else 1f)
            program.setFloatsUniform("uInk", if (border == PairBorder.ACCENT) ACCENT else WHITE)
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

        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uRect;
uniform vec4 uHole;
uniform vec4 uUv;
uniform vec2 uPixels;
uniform float uRadius;
uniform float uInset;
uniform float uSharp;
uniform float uBorder;
uniform vec3 uInk;
varying vec2 vPos;

float edge(vec2 p, vec4 r) {
  vec2 halfSize = (r.zw - r.xy) * uPixels * 0.5;
  float radius = min(halfSize.x, halfSize.y) * uRadius;
  vec2 d = abs((p - (r.xy + r.zw) * 0.5) * uPixels) - halfSize + radius;
  return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - radius;
}

void main() {
  vec2 p = vPos;
  vec2 size = uRect.zw - uRect.xy;
  if (size.x <= 0.0 || size.y <= 0.0) { gl_FragColor = vec4(0.0); return; }
  float d = edge(p, uRect);
  float mask = uInset > 0.5
      ? 1.0 - smoothstep(-0.75, 0.75, d)
      : step(uRect.x, p.x) * step(uRect.y, p.y) * (1.0 - step(uRect.z, p.x)) * (1.0 - step(uRect.w, p.y));
  float hole = edge(p, uHole);
  mask *= uSharp > 0.5 ? 1.0 - step(hole, 0.0) : smoothstep(-1.5, 0.0, hole);
  if (mask <= 0.0) { gl_FragColor = vec4(0.0); return; }
  vec2 uv = mix(uUv.xy, uUv.zw, clamp((p - uRect.xy) / size, 0.0, 1.0));
  vec3 c = texture2D(uTexSampler, vec2(uv.x, 1.0 - uv.y)).rgb;
  float stroke = uBorder * (uSharp > 0.5 ? 1.0 - step(d, -4.0) : smoothstep(-4.75, -3.25, d));
  gl_FragColor = vec4(mix(c, uInk, stroke), mask);
}"""
    }
}
