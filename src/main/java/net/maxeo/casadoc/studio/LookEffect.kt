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
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.EffectShapes
import net.maxeo.casadoc.video.colorMatrix
import net.maxeo.casadoc.video.Look
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.textured

/**
 * Effetti e transizioni di un pezzo, in un solo passaggio GL (vedi [RichLook] per quelli che non sono solo colori). [local] porta il tempo del fotogramma all'istante dall'inizio del pezzo.
 * Dissolvenza e tendina mostrano il fotogramma fermo del bordo dell'altro pezzo: [before] è l'ultimo del pezzo prima, [after] il primo del seguente.
 * Si leggono solo quando servono: in un montaggio con tanti tagli, tenerli tutti riempirebbe la memoria.
 * [photo]: Media3 porta le foto da sRGB alla curva dei video BT.709 e le scurisce; qui tornano com'erano (provato su Media3 1.9.5).
 * [part] divide il lavoro quando c'è una disposizione: i colori vanno prima, la dissolvenza sull'immagine già composta.
 */
class LookEffect(private val looks: ClipLooks, internal val before: (() -> Bitmap?)?, internal val after: (() -> Bitmap?)?, internal val part: Part = Part.ALL, internal val photo: Boolean = false,
    /** Cambia quando i fermi non sono più quelli di prima: allora si rileggono. */
    internal val edition: () -> Int = { 0 },
    /** La forma dell'immagine, senza le bande nere. */
    internal val aspect: Float? = null,
    /** Quando questa ripresa sta sopra l'altra: solo allora si può togliere un colore. */
    private val onTop: (Long) -> Boolean = { false },
    private val local: (Long) -> Long) : GlEffect {
    enum class Part { ALL, COLORS, CROSS }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = program()

    internal fun program(): BaseGlShaderProgram = LookProgram(this)

    override fun isNoOp(inputWidth: Int, inputHeight: Int) = false

    internal fun lookAt(time: Long): Look = looks.at(local(time)).let { look ->
        when (part) {
            Part.ALL -> look
            Part.COLORS -> if (look.transition?.usesStill == true) Look(look.effects) else look
            Part.CROSS -> if (look.transition?.usesStill == true) look.copy(effects = emptyList()) else Look()
        }
    }.let { look -> if (look.effects.none { it.kind == EffectKind.KEY } || onTop(time)) look else look.copy(effects = look.effects.filter { it.kind != EffectKind.KEY }) }

    internal fun fileTime(time: Long) = looks.fileTime(local(time))

    /** I colori del fotogramma fermo: quelli che ha il suo pezzo sul taglio, a meno che [PairStill] non li abbia già messi. */
    internal fun otherEffects(look: Look) = when {
        look.incoming -> if (looks.bakedBefore) emptyList() else looks.effectsBefore
        else -> if (looks.bakedAfter) emptyList() else looks.effectsAfter
    }
}

private class LookProgram(private val effect: LookEffect) : BaseGlShaderProgram(false, 1) {
    private val plain = try {
        fullProgram(VERTEX, PLAIN_LOOK)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var rich: RichLook? = null
    private var width = 1
    private var height = 1
    private var before = 0
    private var after = 0
    private var beforeRead = -1
    private var afterRead = -1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    private fun texture(b: Bitmap?): Int = if (b == null || b.isRecycled) 0 else GlUtil.createTexture(b)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            val look = effect.lookAt(presentationTimeUs)
            if (look.transition?.usesStill == true) {
                val edition = effect.edition()
                if (look.incoming && beforeRead != edition) {
                    beforeRead = edition
                    if (before != 0) GlUtil.deleteTexture(before)
                    before = texture(effect.before?.invoke())
                } else if (!look.incoming && afterRead != edition) {
                    afterRead = edition
                    if (after != 0) GlUtil.deleteTexture(after)
                    after = texture(effect.after?.invoke())
                }
            }
            val other = if (look.incoming) before else after
            val on = look.effects
            val more = if (on.textured) rich ?: RichLook(VERTEX).also { rich = it } else null
            val program = more?.program(on) ?: plain
            program.setSamplerTexIdUniform("uOther", if (other != 0) other else inputTexId, 1)
            program.setFloatUniform("uHasOther", if (other != 0) 1f else 0f)
            program.colors("uColor", "uShift", on)
            program.colors("uOtherColor", "uOtherShift", effect.otherEffects(look))
            val d = look.amount.coerceIn(0f, 1f)
            val t = look.transition
            var blur = on.find { it.kind == EffectKind.BLUR }?.let { EffectShapes.BLUR * it.amount } ?: 0f
            if (t == TransitionKind.BLUR) blur = maxOf(blur, d * 0.056f)
            if (t == TransitionKind.STREAK) blur = maxOf(blur, 0.025f)
            var image = if (blur > 0) blurred(inputTexId, blur) else inputTexId
            if (more != null) image = more.prepare(image, on, width, height, effect.aspect, effect.fileTime(presentationTimeUs), ::soften)
            if (more != null || blur > 0) GlUtil.focusFramebufferUsingCurrentContext(target[0], width, height)
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", image, 0)
            program.setFloatUniform("uKind", (t?.ordinal ?: -1).toFloat())
            program.setFloatUniform("uAmount", d)
            program.setFloatUniform("uIncoming", if (look.incoming) 1f else 0f)
            program.setFloatUniform("uFlash", if (look.flash) 1f else 0f)
            // sull'immagine composta il contorno del riquadro resta trasparente; prima invece le bande devono coprire
            program.setFloatUniform("uPhoto", if (effect.photo) 1f else 0f)
            program.setFloatUniform("uKeepAlpha", if (effect.part == LookEffect.Part.CROSS) 1f else 0f)
            program.quad()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    private var soft: GlProgram? = null
    private val softened = List(2) { DrawTarget() }

    /** Dove si deve disegnare il risultato. */
    private val target = IntArray(1)

    /**
     * L'immagine sfocata con raggio [radius], in frazione della larghezza: prima in orizzontale e poi in verticale, più piccola di quattro volte.
     * In una passata sola i punti letti sarebbero troppo radi, e invece di sfocarsi righe e scritte si vedrebbero ripetute.
     */
    private fun blurred(image: Int, radius: Float): Int {
        soften(softProgram(), image, softened[0], softened[1], radius)
        return softened[1].texture
    }

    private fun softProgram() = soft ?: fullProgram(VERTEX, SOFT).also { soft = it }

    /** [image] sfocata finisce in [second], passando da [first]; il passaggio orizzontale lo fa [start]. */
    private fun soften(start: GlProgram, image: Int, first: DrawTarget, second: DrawTarget, radius: Float) {
        val w = (width / 4).coerceAtLeast(1)
        val h = (height / 4).coerceAtLeast(1)
        val steps = listOf(floatArrayOf(radius, 0f), floatArrayOf(0f, radius * width / height.coerceAtLeast(1)))
        for ((i, step) in steps.withIndex()) {
            val p = if (i == 0) start else softProgram()
            (if (i == 0) first else second).focus(w, h)
            p.use()
            p.setSamplerTexIdUniform("uTexSampler", if (i == 0) image else first.texture, 0)
            p.setFloatsUniform("uStep", step)
            p.quad()
        }
    }

    /** La matrice dei colori, da righe 4×5 a mat3 per colonne più lo spostamento. */
    private fun GlProgram.colors(color: String, shift: String, on: List<Effect>) {
        val m = colorMatrix(on)
        setFloatsUniform(color, floatArrayOf(m[0], m[5], m[10], m[1], m[6], m[11], m[2], m[7], m[12]))
        setFloatsUniform(shift, floatArrayOf(m[4] / 255f, m[9] / 255f, m[14] / 255f))
    }

    override fun release() {
        super.release()
        try {
            plain.delete()
            rich?.release()
            soft?.delete()
            softened.forEach(DrawTarget::drop)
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

        const val SOFT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uStep;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 sum = vec4(0.0);
  float total = 0.0;
  for (int i = -12; i <= 12; i++) {
    float o = float(i) / 12.0;
    float w = exp(-o * o * 2.0);
    sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + o * uStep, 0.0, 1.0)) * w;
    total += w;
  }
  gl_FragColor = sum / total;
}"""
    }
}

/** Il colore di un punto nello shader di sempre; [RichLook] mette qui il suo. */
internal const val PLAIN_PIXELS = """  vec4 color = texture2D(uTexSampler, clamp(uv, 0.0, 1.0));
  vec3 c = uPhoto > 0.5 ? photoColor(color.rgb) : color.rgb;
  c = clamp(uColor * c + uShift, 0.0, 1.0);"""

// l'ordine dei tipi è quello di TransitionKind: DISSOLVE, BLACK, WIPE, STREAK, FLASH, BLUR. Con la scia (3) l'immagine scivola via
// allargandosi; con la tendina (2), prima del taglio il pezzo seguente entra da sinistra fino a metà, dopo quello di prima esce a destra
// photoColor va dalla curva BT.709 alla luce, e da lì a sRGB
// otherAt legge il fotogramma fermo, che viene da una Bitmap e ha la prima riga in alto: al contrario di quelli del video
internal const val PLAIN_LOOK = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uOther;
uniform float uHasOther;
uniform mat3 uColor;
uniform vec3 uShift;
uniform mat3 uOtherColor;
uniform vec3 uOtherShift;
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

void main() {
  vec2 uv = vTexSamplingCoord;
  float k = uKind;
  if (abs(k - 3.0) < 0.5) {
    float dir = uIncoming > 0.5 ? 1.0 : -1.0;
    uv.x = (uv.x - 0.5 - dir * uAmount * 0.6) / (1.0 + 0.6 * uAmount) + 0.5;
  }
  vec4 color = texture2D(uTexSampler, clamp(uv, 0.0, 1.0));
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
