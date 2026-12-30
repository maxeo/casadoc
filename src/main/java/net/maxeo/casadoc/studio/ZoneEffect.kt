@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.opengl.EGL14
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.hide.CoverStrength
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneNow
import net.maxeo.casadoc.video.ZonePoints
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Le zone nascoste di un pezzo, sull'immagine già dritta e con le bande, prima di tutto il resto: chi viene dopo quello che c'era sotto non lo vede più.
 * [zones] dà quelle dei fotogrammi che stanno a certi tempi; [aspect] è la forma dell'immagine senza le bande. Se non si riesce a disegnarle si ferma tutto.
 */
internal class ZoneEffect(
    private val aspect: Float?,
    /** Si esporta o si riproduce, un fotogramma dopo l'altro. Saltando no: correggendo una zona si vedrebbe anche dov'era. */
    private val running: () -> Boolean,
    private val zones: (List<Long>) -> List<ZoneNow>,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = ZoneProgram(aspect, running, zones)

    // nemmeno senza zone: mentre si guarda possono arrivare
    override fun isNoOp(inputWidth: Int, inputHeight: Int) = false
}

/**
 * Quando nel mezzo si apre un altro decodificatore, come per il fermo di una dissolvenza, il fotogramma dopo può avere il suo tempo e ancora l'immagine dell'ultimo disegnato (sull'emulatore,
 * con Media3 1.9.5, succede ogni volta). Dai punti non si capisce, e la zona sarebbe già andata avanti: l'immagine è una delle due, e si copre in tutti e due i posti.
 */
internal object StaleFrames {
    /** Dove può essere quello che si vede a [time], se prima si è disegnato [before]. */
    fun times(before: Long?, time: Long) = if (before != null && before != NONE && before < time) listOf(before, time) else listOf(time)

    /** Gli istanti del file [times], con quelli in mezzo se la ripresa va veloce: i fotogrammi saltati passano dalla texture anche loro. */
    fun passed(times: List<Long>, speed: Float): List<Long> {
        val steps = ceil(speed).toInt()
        if (times.size < 2 || steps < 2) return times
        return (0..steps).map { times[0] + (times[1] - times[0]) * it / steps }
    }

    /** Non si è ancora disegnato niente. */
    const val NONE = Long.MIN_VALUE
}

private class ZoneProgram(private val aspect: Float?, private val running: () -> Boolean, private val zones: (List<Long>) -> List<ZoneNow>) : BaseGlShaderProgram(false, 1) {
    private val painter = try {
        ZonePainter()
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var width = 1
    private var height = 1
    private var last = StaleFrames.NONE

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        return Size(inputWidth, inputHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val target = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            painter.draw(inputTexId, target[0], width, height, aspect, zones(StaleFrames.times(last.takeIf { running() }, presentationTimeUs)))
            last = presentationTimeUs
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
 * Copre le zone in una texture, col contesto OpenGL di chi chiama. Di ogni zona si tiene una maschera piccola, fatta una volta sola: dice quanto un punto è lontano
 * dalla forma, e spostandola, ingrandendola o girandola resta la stessa. Se cambia la forma si riscrive nella stessa texture.
 *
 * I colori di «Pixela» e «Sfoca» vengono da intorno, dai punti che sceglie [CoverStrength.around]: quelli sotto le zone allo shader non arrivano mai.
 */
internal class ZonePainter {
    /** La maschera di una forma: un quadrato di [SIDE] punti largo quanto il riquadro della forma più [margin] per parte, in altezze dell'immagine. */
    private class Mask {
        val texture = IntArray(1)
        var points: List<PairPoint>? = null
        var aspect = 0f
        var halfWidth = 0f
        var halfHeight = 0f
        var margin = 0f
    }

    private val copy = fullProgram(VERTEX, COPY)
    private val cells = fullProgram(VERTEX, CELLS)
    private val cover = fullProgram(VERTEX, COVER)
    private val masks = ArrayList<Mask>()
    private val colors = DrawTarget()

    /** Da dove si prendono i colori. */
    private val spots = IntArray(1)
    private val bytes = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())

    /**
     * Mette [input] nel framebuffer [target], di [width] × [height], con [zones] coperte. [aspect] è la forma dell'immagine dentro le bande nere: se non si sa non si
     * sa nemmeno dove sono le zone, e si copre tutto. [topDown]: la prima riga della texture è quella in alto, come in una Bitmap.
     */
    fun draw(input: Int, target: Int, width: Int, height: Int, aspect: Float?, zones: List<ZoneNow>, topDown: Boolean = false) {
        GlUtil.focusFramebufferUsingCurrentContext(target, width, height)
        if (zones.isNotEmpty() && (aspect == null || !aspect.isFinite() || aspect <= 0)) {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GlUtil.checkGlError()
            return
        }
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", input, 0)
        copy.quad()
        if (zones.isEmpty() || aspect == null) return
        // dove sta l'immagine, senza le bande
        val frame = width.toFloat() / height
        val w = if (aspect > frame) width.toFloat() else height * aspect
        val h = if (aspect > frame) width / aspect else height.toFloat()
        val left = (width - w) / 2
        val top = (height - h) / 2
        val lines = zones.map { z -> z.outline(aspect).map { PairPoint(it.x * w, it.y * h) } }
        for ((i, z) in zones.withIndex()) {
            val mask = mask(i, z, aspect)
            val grown = mask.margin * z.scale * h
            // la maschera fra un suo punto e l'altro è approssimata: si copre un filo in più, e la sfumatura comincia da lì
            val sure = min(max(mask.halfWidth, mask.halfHeight).plus(mask.margin) * 2 / SIDE * 1.5f * z.scale * h + 1, grown * .7f)
            val soft = min(if (z.kind == ZoneKind.COVER) 1.5f else max(1.5f, min(w, h) * SOFT), grown - sure)
            // il riquadro della zona, sfumatura compresa
            val line = lines[i]
            val x0 = line.minOf { it.x } - sure - soft
            val y0 = line.minOf { it.y } - sure - soft
            val x1 = line.maxOf { it.x } + sure + soft
            val y1 = line.maxOf { it.y } + sure + soft
            if (x1 <= 0 || y1 <= 0 || x0 >= w || y0 >= h) continue
            val (columns, rows) = CoverStrength.grid(x1 - x0, y1 - y0)
            if (z.kind != ZoneKind.COVER) {
                // lo stesso della sfumatura: da dove si vede ancora l'immagine vera, ma mescolata, i colori non si prendono
                val near = CoverStrength.APART + sure
                val seen = CoverStrength.around(x0, y0, x1, y1, w.toInt(), h.toInt()) { x, y -> lines.any { reaches(it, x, y, near) && ZonePoints.distance(it, x, y) < near } }
                colors(input, seen, x0, y0, x1, y1, columns, rows, left, top, width, height, topDown)
                GlUtil.focusFramebufferUsingCurrentContext(target, width, height)
            }
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            try {
                cover.use()
                cover.setSamplerTexIdUniform("uMask", mask.texture[0], 0)
                cover.setSamplerTexIdUniform("uColors", if (z.kind == ZoneKind.COVER) mask.texture[0] else colors.texture, 1)
                cover.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
                cover.setFloatUniform("uTopDown", if (topDown) 1f else 0f)
                cover.setFloatsUniform("uBox", floatArrayOf(x0 + left, y0 + top, x1 + left, y1 + top))
                cover.setFloatsUniform("uCenter", floatArrayOf(z.x * w + left, z.y * h + top))
                val turn = z.turn * PI / 180
                cover.setFloatsUniform("uTurn", floatArrayOf(cos(turn).toFloat(), sin(turn).toFloat()))
                cover.setFloatsUniform("uHalf", floatArrayOf((mask.halfWidth + mask.margin) * z.scale * h, (mask.halfHeight + mask.margin) * z.scale * h))
                cover.setFloatsUniform("uReach", floatArrayOf(grown, sure, max(soft, .01f)))
                cover.setFloatUniform("uKind", z.kind.ordinal.toFloat())
                cover.setFloatsUniform("uCells", floatArrayOf(columns.toFloat(), rows.toFloat()))
                cover.quad()
            } finally {
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }
    }

    /** Un'occhiata veloce, prima di misurare la distanza vera. */
    private fun reaches(line: List<PairPoint>, x: Float, y: Float, near: Float): Boolean =
        x > line.minOf { it.x } - near && x < line.maxOf { it.x } + near && y > line.minOf { it.y } - near && y < line.maxOf { it.y } + near

    /** I colori dei quadretti, come [CoverStrength.colors], in una texture con la prima riga in alto. */
    private fun colors(input: Int, seen: List<Pair<Int, Int>>, x0: Float, y0: Float, x1: Float, y1: Float, columns: Int, rows: Int, left: Float, top: Float, width: Int, height: Int, topDown: Boolean) {
        colors.focus(CoverStrength.CELLS, CoverStrength.CELLS)
        // GlProgram di Media3 non sa passare un elenco: i punti vanno in una texture di una riga, due byte per numero
        bytes.clear()
        repeat(CoverStrength.AROUND) { i ->
            val (x, y) = seen.getOrNull(i) ?: (0 to 0)
            bytes.put((x shr 8).toByte()).put(x.toByte()).put((y shr 8).toByte()).put(y.toByte())
        }
        bytes.flip()
        fill(spots, CoverStrength.AROUND, 1)
        cells.use()
        cells.setSamplerTexIdUniform("uTexSampler", input, 0)
        cells.setSamplerTexIdUniform("uSpots", spots[0], 1)
        cells.setFloatUniform("uCount", seen.size.toFloat())
        cells.setFloatsUniform("uBox", floatArrayOf(x0, y0, x1, y1))
        cells.setFloatsUniform("uCells", floatArrayOf(columns.toFloat(), rows.toFloat()))
        cells.setFloatsUniform("uShift", floatArrayOf(left, top))
        cells.setFloatsUniform("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
        cells.setFloatUniform("uTopDown", if (topDown) 1f else 0f)
        cells.quad()
    }

    private fun mask(index: Int, z: ZoneNow, aspect: Float): Mask {
        while (masks.size <= index) masks += Mask()
        val m = masks[index]
        val base = z.base
        if (m.points == base && m.aspect == aspect) return m
        val line = base.map { PairPoint(it.x * aspect, it.y) }
        m.halfWidth = line.maxOf { abs(it.x) }
        m.halfHeight = line.maxOf { abs(it.y) }
        m.margin = max(m.halfWidth, m.halfHeight) * MARGIN
        val (w, h) = m.halfWidth + m.margin to m.halfHeight + m.margin
        bytes.clear()
        for (y in 0 until SIDE) for (x in 0 until SIDE) {
            val far = ZonePoints.distance(line, ((x + .5f) / SIDE * 2 - 1) * w, ((y + .5f) / SIDE * 2 - 1) * h)
            val v = ((1 - far / m.margin) * 255).roundToInt().coerceIn(0, 255).toByte()
            bytes.put(v).put(v).put(v).put(v)
        }
        bytes.flip()
        fill(m.texture, SIDE, SIDE)
        // solo adesso che c'è davvero: se il telefono non ce la fa la prossima volta si riprova
        m.points = base
        m.aspect = aspect
        return m
    }

    /** Scrive [bytes] in [texture], di [w] × [h] punti, che nasce la prima volta. */
    private fun fill(texture: IntArray, w: Int, h: Int) {
        val fresh = texture[0] == 0
        if (fresh) GLES20.glGenTextures(1, texture, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
        if (fresh) {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        } else GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        GlUtil.checkGlError()
    }

    fun release() {
        copy.delete()
        cells.delete()
        cover.delete()
        colors.drop()
        for (m in masks) if (m.texture[0] != 0) GlUtil.deleteTexture(m.texture[0])
        masks.clear()
        if (spots[0] != 0) GlUtil.deleteTexture(spots[0])
        spots[0] = 0
    }

    private companion object {
        /** I punti sul lato di una maschera. */
        const val SIDE = 64

        /** Quanto margine ha una maschera intorno alla forma, sulla metà del suo lato lungo. */
        const val MARGIN = .35f

        /** Quanto è larga la sfumatura, sul lato corto dell'immagine. */
        const val SOFT = .01f

        const val VERTEX = SecondProgram.VERTEX

        const val COPY = """
precision highp float;
uniform sampler2D uTexSampler;
varying vec2 vPos;
void main() {
  gl_FragColor = texture2D(uTexSampler, vPos);
}"""

        // le coordinate sono in punti, dall'alto a sinistra; la y della texture va al contrario, se non viene da una Bitmap
        const val CELLS = """
precision highp float;
uniform sampler2D uTexSampler;
uniform sampler2D uSpots;
uniform float uCount;
uniform vec4 uBox;
uniform vec2 uCells;
uniform vec2 uShift;
uniform vec2 uSize;
uniform float uTopDown;
varying vec2 vPos;
void main() {
  vec2 cell = floor(vPos * ${CoverStrength.CELLS}.0);
  vec2 here = uBox.xy + (uBox.zw - uBox.xy) * (cell + 0.5) / uCells;
  vec3 sum = vec3(0.0);
  float weight = 0.0;
  for (int i = 0; i < ${CoverStrength.AROUND}; i++) {
    if (float(i) >= uCount) break;
    vec4 both = floor(texture2D(uSpots, vec2((float(i) + 0.5) / ${CoverStrength.AROUND}.0, 0.5)) * 255.0 + 0.5);
    vec2 spot = vec2(both.x * 256.0 + both.y, both.z * 256.0 + both.w) + 0.5;
    vec2 at = (spot + uShift) / uSize;
    vec2 d = spot - here;
    float k = 1.0 / (dot(d, d) + 1.0);
    sum += texture2D(uTexSampler, vec2(at.x, uTopDown > 0.5 ? at.y : 1.0 - at.y)).rgb * k;
    weight += k;
  }
  vec3 c = weight > 0.0 ? sum / weight : vec3(0.5);
  float toward = ${CoverStrength.PATTERN} * floor(mod(cell.x * 7.0 + cell.y * 11.0 + cell.x * cell.y * 3.0, 10.0) + 0.5) / 9.0;
  gl_FragColor = vec4(mix(c, vec3(0.5), toward), 1.0);
}"""

        // uReach: quanto arriva la maschera, fin dove si copre tutto e quanto è larga la sfumatura
        const val COVER = """
precision highp float;
uniform sampler2D uMask;
uniform sampler2D uColors;
uniform vec2 uSize;
uniform float uTopDown;
uniform vec4 uBox;
uniform vec2 uCenter;
uniform vec2 uTurn;
uniform vec2 uHalf;
uniform vec3 uReach;
uniform float uKind;
uniform vec2 uCells;
varying vec2 vPos;
vec3 colorAt(vec2 cell) {
  return texture2D(uColors, (clamp(cell, vec2(0.0), uCells - 1.0) + 0.5) / ${CoverStrength.CELLS}.0).rgb;
}
void main() {
  vec2 p = vec2(vPos.x, uTopDown > 0.5 ? vPos.y : 1.0 - vPos.y) * uSize;
  if (p.x < uBox.x || p.y < uBox.y || p.x > uBox.z || p.y > uBox.w) discard;
  vec2 d = p - uCenter;
  vec2 own = vec2(d.x * uTurn.x + d.y * uTurn.y, d.y * uTurn.x - d.x * uTurn.y);
  float far = (1.0 - texture2D(uMask, own / uHalf * 0.5 + 0.5).r) * uReach.x;
  float covered = 1.0 - smoothstep(0.0, 1.0, (far - uReach.y) / uReach.z);
  if (covered <= 0.0) discard;
  vec3 c = vec3(0.0);
  if (uKind > 0.5) {
    vec2 at = (p - uBox.xy) / (uBox.zw - uBox.xy) * uCells;
    if (uKind < 1.5) c = colorAt(floor(at));
    else {
      vec2 low = floor(at - 0.5);
      vec2 f = at - 0.5 - low;
      f = f * f * (3.0 - 2.0 * f);
      c = mix(mix(colorAt(low), colorAt(low + vec2(1.0, 0.0)), f.x), mix(colorAt(low + vec2(0.0, 1.0)), colorAt(low + vec2(1.0, 1.0)), f.x), f.y);
    }
  }
  gl_FragColor = vec4(c, covered);
}"""
    }
}

/** Le zone su un'immagine ferma, con lo stesso shader del video: i fermi delle dissolvenze, la copertina e le miniature. */
internal object ZonePictures {
    /** [picture], che dentro le bande nere ha la forma [aspect], con [zones] coperte: un'immagine nuova, o la stessa se non ce ne sono. Bloccante. */
    fun cover(picture: Bitmap, zones: List<ZoneNow>, aspect: Float?): Bitmap {
        if (zones.isEmpty()) return picture
        // un thread suo: chi chiama può essere quello di OpenGL di Media3, col suo contesto
        val work = FutureTask { draw(picture, zones, aspect) }
        Thread(work, "zone-pictures").start()
        try {
            return work.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    /**
     * [picture] con [zones] coperte di nero, senza OpenGL: per le tante miniature della striscia. Un filo più grandi, perché rimpicciolendo i punti vicini si mescolano. Se
     * non si sa la forma dell'immagine ([aspect]) è nera tutta.
     */
    fun shade(picture: Bitmap, zones: List<ZoneNow>, aspect: Float?): Bitmap {
        if (zones.isEmpty()) return picture
        val out = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        if (aspect == null || !aspect.isFinite() || aspect <= 0) return out.apply { eraseColor(Color.BLACK) }
        val canvas = Canvas(out)
        canvas.drawBitmap(picture, 0f, 0f, null)
        val (w, h) = out.width.toFloat() to out.height.toFloat()
        val (iw, ih) = if (aspect > w / h) w to w / aspect else h * aspect to h
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 4 + min(iw, ih) * .02f
        }
        for (z in zones) canvas.drawPath(Path().apply {
            z.outline(aspect).forEachIndexed { i, p -> ((w - iw) / 2 + p.x * iw to (h - ih) / 2 + p.y * ih).let { (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) } }
            close()
        }, ink)
        return out
    }

    private fun draw(picture: Bitmap, zones: List<ZoneNow>, aspect: Float?): Bitmap {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        try {
            val (w, h) = picture.width to picture.height
            val from = GlUtil.createTexture(picture)
            val to = GlUtil.createTexture(w, h, false)
            val painter = ZonePainter()
            try {
                painter.draw(from, GlUtil.createFboForTexture(to), w, h, aspect, zones, topDown = true)
                val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                // la prima riga della texture è la prima della Bitmap
                GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                GlUtil.checkGlError()
                return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(pixels) }
            } finally {
                painter.release()
            }
        } finally {
            // con il contesto se ne vanno anche texture e framebuffer
            GlUtil.destroyEglSurface(display, surface)
            GlUtil.destroyEglContext(EGL14.eglGetCurrentDisplay().takeIf { it != EGL14.EGL_NO_DISPLAY } ?: display, context)
        }
    }
}
