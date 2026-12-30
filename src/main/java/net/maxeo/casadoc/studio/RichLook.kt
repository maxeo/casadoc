@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.EffectShapes
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.photoedit.cell
import net.maxeo.casadoc.photoedit.sigma
import kotlin.math.roundToInt

/** Un rettangolo pieno, disegnato con [this]. */
internal fun GlProgram.quad() {
    bindAttributesAndUniforms()
    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    GlUtil.checkGlError()
}

internal fun fullProgram(vertex: String, fragment: String) = GlProgram(vertex, fragment).apply {
    setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
}

/** Una texture su cui si disegna, che cambia grandezza solo se serve. */
internal class DrawTarget {
    var texture = 0
        private set
    private var buffer = 0
    private var width = 0
    private var height = 0

    fun focus(w: Int, h: Int) {
        if (w != width || h != height) {
            drop()
            texture = GlUtil.createTexture(w, h, false)
            buffer = GlUtil.createFboForTexture(texture)
            width = w
            height = h
        }
        GlUtil.focusFramebufferUsingCurrentContext(buffer, w, h)
        GlUtil.clearFocusedBuffers()
    }

    fun drop() {
        if (buffer != 0) GlUtil.deleteFbo(buffer)
        if (texture != 0) GlUtil.deleteTexture(texture)
        buffer = 0
        texture = 0
        width = 0
        height = 0
    }
}

/**
 * La parte in più di [LookEffect] per gli effetti che non sono solo colori: tutti nello stesso passaggio dei colori, preceduto solo se servono da
 * quelli piccoli, a un quarto della grandezza, dell'alone e dei quadretti.
 *
 * Le formule di nitidezza, bagliore e riflesso del colore tolto vengono da EffectCraft (`misc.rs`, `keying.rs`), Copyright (c) 2026 ArtCraft Team
 * and the EffectCraft contributors, Apache License 2.0; qui sono riscritte per GLSL e semplificate.
 */
internal class RichLook(private val vertex: String) {
    private val programs = HashMap<Pair<Boolean, Boolean>, GlProgram>()
    private var bright: GlProgram? = null
    private var cells: GlProgram? = null
    private val halo = List(2) { DrawTarget() }
    private val tiles = DrawTarget()
    private val colors = ColorCube()
    private val styled = StyleSoft(vertex)

    /**
     * Lo shader per [on]: il cubo delle regolazioni e gli stili ci sono solo se servono, così chi non li usa non paga niente (certe GPU fanno i conti
     * anche dei rami spenti).
     */
    fun program(on: List<Effect>): GlProgram {
        val colors = on.any { it.kind == EffectKind.GRADE }
        val style = on.any { it.kind == EffectKind.STYLE }
        return programs.getOrPut(colors to style) { fullProgram(vertex, LookShaders.rich(colors, style)) }
    }

    /** Prepara quello che serve a [on] partendo da [image] e riempie il programma; restituisce la texture da cui leggere l'immagine. */
    fun prepare(image: Int, on: List<Effect>, width: Int, height: Int, aspect: Float?, fileTime: Long, soften: (GlProgram, Int, DrawTarget, DrawTarget, Float) -> Unit): Int {
        fun amount(kind: EffectKind) = on.find { it.kind == kind }?.amount ?: 0f
        val frame = width.toFloat() / height.coerceAtLeast(1)
        val picture = aspect ?: frame
        val part = EffectShapes.part(picture, frame)
        val glow = amount(EffectKind.GLOW)
        if (glow > 0) soften(bright ?: fullProgram(vertex, LookShaders.BRIGHT).also { bright = it }, image, halo[0], halo[1], EffectShapes.GLOW)
        val mosaic = amount(EffectKind.MOSAIC)
        val count = if (mosaic > 0) EffectShapes.mosaic(picture, mosaic) else 0 to 0
        var from = image
        if (mosaic > 0) {
            val p = cells ?: fullProgram(vertex, LookShaders.CELLS).also { cells = it }
            tiles.focus(count.first, count.second)
            p.use()
            p.setSamplerTexIdUniform("uTexSampler", image, 0)
            p.setFloatsUniform("uPart", part)
            p.setFloatsUniform("uCell", floatArrayOf(1f / count.first, 1f / count.second))
            p.quad()
            from = tiles.texture
        }
        val program = program(on)
        val short = minOf((part[2] - part[0]) * width, (part[3] - part[1]) * height).coerceAtLeast(1f)
        on.find { it.kind == EffectKind.GRADE }?.let { grade ->
            val cube = colors.of(grade.grade)
            program.use()
            program.setSamplerTexIdUniform("uCube", if (cube != 0) cube else image, 3)
            program.setFloatUniform("uSide", if (cube != 0) colors.side.toFloat() else 2f)
            program.setFloatUniform("uGrade", if (cube != 0) grade.amount else 0f)
        }
        on.find { it.kind == EffectKind.STYLE }?.let { style ->
            val look = Style(style.style, style.amount, style.size)
            // la sfocatura di partenza degli stili che guardano i vicini, larga quanto nell'editor di foto
            val soft = if (look.sigma > 0) styled.of(image, (look.sigma * short).toFloat(), width, height, part) else 0
            program.use()
            program.setSamplerTexIdUniform("uSoftSampler", if (soft != 0) soft else image, 4)
            program.setFloatUniform("uStyle", look.kind.ordinal.toFloat())
            program.setFloatUniform("uStyleAmount", look.amount)
            program.setFloatUniform("uStyleSize", if (look.kind == Trick.POSTER) 2f + ((1 - look.size) * 6).roundToInt() else (look.cell * short).toFloat().coerceAtLeast(1f))
            program.setFloatsUniform("uPixels", floatArrayOf((part[2] - part[0]) * width, (part[3] - part[1]) * height))
        }
        program.use()
        program.setSamplerTexIdUniform("uGlowSampler", if (glow > 0) halo[1].texture else image, 2)
        program.setFloatUniform("uGlow", glow)
        program.setFloatsUniform("uPart", part)
        program.setFloatsUniform("uCells", floatArrayOf(count.first.toFloat(), count.second.toFloat()))
        program.setFloatsUniform("uNear", floatArrayOf(short * EffectShapes.NEAR / width, short * EffectShapes.NEAR / height))
        program.setFloatUniform("uSharpen", amount(EffectKind.SHARPEN) * 2.5f)
        program.setFloatUniform("uSplit", amount(EffectKind.SPLIT) * .02f * short / width)
        program.setFloatUniform("uVignette", amount(EffectKind.VIGNETTE))
        val grains = EffectShapes.grain(picture)
        program.setFloatUniform("uGrain", amount(EffectKind.GRAIN) * .3f)
        program.setFloatsUniform("uGrains", floatArrayOf(grains.first.toFloat(), grains.second.toFloat()))
        program.setFloatUniform("uPattern", EffectShapes.grainPattern(fileTime).toFloat())
        val key = on.find { it.kind == EffectKind.KEY }
        val color = key?.key?.color ?: 0
        program.setFloatUniform("uKeyed", key?.amount ?: 0f)
        program.setFloatsUniform("uKey", floatArrayOf((color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f))
        program.setFloatsUniform("uKeyShape", key?.let { EffectShapes.key(it.key) } ?: FloatArray(4))
        return from
    }

    fun release() {
        programs.values.forEach(GlProgram::delete)
        bright?.delete()
        cells?.delete()
        halo.forEach(DrawTarget::drop)
        tiles.drop()
        colors.release()
        styled.release()
    }
}

/** La texture del cubo delle regolazioni: si rifà solo quando cambiano. Le fette stanno una accanto all'altra, [PER_ROW] per riga, come nelle foto. */
private class ColorCube {
    private var texture = 0
    private var of: List<Graded>? = null
    var side = 0
        private set

    /** La texture di [all]; 0 se non c'è niente da fare. */
    fun of(all: List<Graded>): Int {
        if (all.isEmpty()) return 0
        if (all == of) return texture
        val cube = Grade.cube(all)
        val n = Grade.side(all)
        side = n
        val wide = n * PER_ROW
        val high = n * ((n + PER_ROW - 1) / PER_ROW)
        val pixels = IntArray(wide * high)
        for (b in 0 until n) for (g in 0 until n) System.arraycopy(cube, (b * n + g) * n, pixels, (b / PER_ROW * n + g) * wide + b % PER_ROW * n, n)
        val bitmap = Bitmap.createBitmap(pixels, wide, high, Bitmap.Config.ARGB_8888)
        if (texture != 0) GlUtil.deleteTexture(texture)
        texture = GlUtil.createTexture(bitmap)
        bitmap.recycle()
        of = all
        return texture
    }

    fun release() {
        if (texture != 0) GlUtil.deleteTexture(texture)
        texture = 0
        of = null
    }

    private companion object {
        const val PER_ROW = 8
    }
}

/**
 * L'immagine sfocata da cui partono gli stili: come nell'editor di foto, si dimezza finché lo scarto non è piccolo e poi si sfoca in orizzontale e in
 * verticale, così costa poco a qualunque grandezza e non guarda nelle bande nere.
 */
private class StyleSoft(private val vertex: String) {
    private var blur: GlProgram? = null
    private val smaller = ArrayList<DrawTarget>()
    private val passes = List(2) { DrawTarget() }

    fun of(image: Int, sigma: Float, width: Int, height: Int, part: FloatArray): Int {
        val p = blur ?: fullProgram(vertex, LookShaders.SOFT_PART).also { blur = it }
        var steps = 0
        // più piccola di quanto serva all'editor di foto, che disegna una volta sola: qui si rifà a ogni fotogramma
        while (sigma / (1 shl steps) > 2) steps++
        var from = image
        var w = width
        var h = height
        p.use()
        // una metà alla volta, ferma: con la lettura bilineare ogni punto è la media di quattro
        for (i in 0 until steps) {
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
            val to = smaller.getOrElse(i) { DrawTarget().also { smaller += it } }
            draw(p, from, to, w, h, part, 0f, 0f)
            from = to.texture
        }
        val step = sigma / (1 shl steps) * 3 / RADIUS
        draw(p, from, passes[0], w, h, part, step / w, 0f)
        draw(p, passes[0].texture, passes[1], w, h, part, 0f, step / h)
        return passes[1].texture
    }

    private fun draw(p: GlProgram, from: Int, to: DrawTarget, w: Int, h: Int, part: FloatArray, x: Float, y: Float) {
        to.focus(w, h)
        p.use()
        p.setSamplerTexIdUniform("uTexSampler", from, 0)
        p.setFloatsUniform("uStep", floatArrayOf(x, y))
        p.setFloatsUniform("uPart", part)
        p.quad()
    }

    fun release() {
        blur?.delete()
        smaller.forEach(DrawTarget::drop)
        passes.forEach(DrawTarget::drop)
    }

    private companion object {
        /** I punti presi per lato, che arrivano a tre volte lo scarto. */
        const val RADIUS = 6
    }
}

internal object LookShaders {
    /** Come lo sfocato, ma passa solo quello che è più chiaro della soglia: da lì nasce il bagliore. */
    const val BRIGHT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uStep;
varying vec2 vTexSamplingCoord;
void main() {
  vec3 sum = vec3(0.0);
  float total = 0.0;
  for (int i = -12; i <= 12; i++) {
    float o = float(i) / 12.0;
    float w = exp(-o * o * 2.0);
    vec3 c = texture2D(uTexSampler, clamp(vTexSamplingCoord + o * uStep, 0.0, 1.0)).rgb;
    sum += clamp((c - 0.55) / 0.45, 0.0, 1.0) * w;
    total += w;
  }
  gl_FragColor = vec4(sum / total, 1.0);
}"""

    /** Un punto per quadretto, con la media di sessantaquattro punti presi al suo interno. */
    const val CELLS = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec4 uPart;
uniform vec2 uCell;
varying vec2 vTexSamplingCoord;
void main() {
  vec3 sum = vec3(0.0);
  for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
    vec2 p = vTexSamplingCoord + (vec2(float(x), float(y)) - 3.5) / 8.0 * uCell;
    sum += texture2D(uTexSampler, mix(uPart.xy, uPart.zw, p)).rgb;
  }
  gl_FragColor = vec4(sum / 64.0, 1.0);
}"""

    /** Una sfocatura che resta dentro l'immagine ([uPart]); con [uStep] nullo è una copia. */
    const val SOFT_PART = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uStep;
uniform vec4 uPart;
varying vec2 vTexSamplingCoord;
void main() {
  vec4 sum = vec4(0.0);
  float total = 0.0;
  for (int i = -6; i <= 6; i++) {
    float o = float(i) / 2.0;
    float w = exp(-o * o * 0.5);
    sum += texture2D(uTexSampler, clamp(vTexSamplingCoord + float(i) * uStep, uPart.xy, uPart.zw)) * w;
    total += w;
  }
  gl_FragColor = sum / total;
}"""

    private const val HEAD = """
uniform sampler2D uGlowSampler;
uniform float uGlow;
uniform vec4 uPart;
uniform vec2 uCells;
uniform vec2 uNear;
uniform float uSharpen;
uniform float uSplit;
uniform float uVignette;
uniform float uGrain;
uniform vec2 uGrains;
uniform float uPattern;
uniform float uKeyed;
uniform vec3 uKey;
uniform vec4 uKeyShape;
#ifdef GRADE
uniform sampler2D uCube;
uniform float uGrade;
uniform float uSide;
#endif
#ifdef STYLE
uniform sampler2D uSoftSampler;
uniform float uStyle;
uniform float uStyleAmount;
uniform float uStyleSize;
uniform vec2 uPixels;
#endif

vec2 inPicture(vec2 p) {
  return (p - uPart.xy) / (uPart.zw - uPart.xy);
}

// coi quadretti si legge il centro del proprio, dalla texture che ne ha uno per punto
vec3 at(vec2 p) {
  p = clamp(p, uPart.xy, uPart.zw);
  if (uCells.x > 0.5) p = (min(floor(inPicture(p) * uCells), uCells - 1.0) + 0.5) / uCells;
  return texture2D(uTexSampler, p).rgb;
}

// senza seno, che cambia da un telefono all'altro
float random(vec2 p) {
  vec3 q = fract(vec3(p.xyx) * 0.1031);
  q += dot(q, q.yzx + 33.33);
  return fract((q.x + q.y) * q.z);
}

float grain(vec2 p) {
  vec2 cell = floor(p);
  vec2 f = p - cell;
  f = f * f * (3.0 - 2.0 * f);
  vec2 seed = vec2(mod(uPattern, 32.0) * 37.0, floor(uPattern / 32.0) * 53.0) + 7.0;
  return mix(mix(random(cell + seed), random(cell + seed + vec2(1.0, 0.0)), f.x),
      mix(random(cell + seed + vec2(0.0, 1.0)), random(cell + seed + vec2(1.0, 1.0)), f.x), f.y) - 0.5;
}

vec3 tint(vec3 c) {
  return vec3(dot(c, vec3(-0.1146, -0.3854, 0.5)), dot(c, vec3(0.5, -0.4542, -0.0458)), dot(c, vec3(0.2126, 0.7152, 0.0722)) * uKeyShape.w);
}

vec3 withoutSpill(vec3 c) {
  float grey = dot(c, vec3(1.0 / 3.0));
  vec3 k = uKey - dot(uKey, vec3(1.0 / 3.0));
  float n = length(k);
  if (n < 0.05) return c;
  return c - max(dot(c - grey, k / n), 0.0) * k / n * uKeyShape.z * uKeyed;
}

#ifdef STYLE
// la luce come la contano gli stili dell'editor di foto
float luma(vec3 c) {
  return dot(c, vec3(0.3, 0.59, 0.11));
}

// la sfocata nel punto q dell'immagine, da 0 a 1, coi colori che ha anche il resto
vec3 softAt(vec2 q) {
  vec3 v = texture2D(uSoftSampler, clamp(mix(uPart.xy, uPart.zw, q), uPart.xy, uPart.zw)).rgb;
  return uPhoto > 0.5 ? photoColor(v) : v;
}

// i disegni di net.maxeo.casadoc.photoedit.Trick, coi numeri di Shaders.EFFECT: DOTS 4, SKETCH 5, POSTER 6, MOSAIC 2
vec3 styled(vec3 b, vec2 q) {
  if (uStyle > 5.5) return clamp(floor(b * uStyleSize) / (uStyleSize - 1.0), 0.0, 1.0);
  if (uStyle > 4.5) return vec3(pow(clamp(luma(b) / max(luma(softAt(q)), 0.02), 0.0, 1.0), 4.0));
  vec2 at = q * uPixels;
  if (uStyle > 3.5) {
    mat2 turned = mat2(0.7071, 0.7071, -0.7071, 0.7071);
    vec2 g = turned * at / uStyleSize;
    vec2 middle = floor(g) + 0.5;
    vec3 s = softAt(middle * turned * uStyleSize / uPixels);
    float r = sqrt(max(0.0, 1.0 - luma(s))) * 0.74;
    float soft = 0.7 / uStyleSize;
    return mix(vec3(1.0), s * 0.7, smoothstep(r + soft, r - soft, distance(g, middle)));
  }
  // le tessere: ogni punto va al centro più vicino, spostato a caso, e dove due centri sono lontani uguale c'è la fuga
  vec2 g = at / uStyleSize;
  vec2 i = floor(g);
  float near = 9.0;
  float next = 9.0;
  vec2 middle = g;
  for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
    vec2 k = i + vec2(float(x), float(y));
    vec2 o = k + 0.5 + 0.7 * (vec2(random(k), random(k + vec2(57.0, 113.0))) - 0.5);
    float d = distance(g, o);
    if (d < near) { next = near; near = d; middle = o; } else next = min(next, d);
  }
  return softAt(middle * uStyleSize / uPixels) * mix(0.5, 1.0, smoothstep(0.03, 0.11, next - near));
}
#endif

#ifdef GRADE
vec3 slice(vec2 rg, float n) {
  return texture2D(uCube, (vec2(mod(n, 8.0), floor(n / 8.0)) * uSide + rg + 0.5) / (uSide * vec2(8.0, ceil(uSide / 8.0)))).rgb;
}

vec3 graded(vec3 c) {
  vec3 q = c * (uSide - 1.0);
  float low = min(floor(q.b), uSide - 2.0);
  return mix(c, mix(slice(q.rg, low), slice(q.rg, low + 1.0), q.b - low), uGrade);
}
#endif
"""

    private const val PIXELS = """
  vec2 q = inPicture(uv);
  bool inside = q.x >= 0.0 && q.y >= 0.0 && q.x <= 1.0 && q.y <= 1.0;
  vec4 color = vec4(inside ? at(uv) : vec3(0.0), 1.0);
  if (inside) {
    vec3 plain = color.rgb;
    if (uSplit > 0.0) color.rb = vec2(at(uv + vec2(uSplit, 0.0)).r, at(uv - vec2(uSplit, 0.0)).b);
    if (uSharpen > 0.0) {
      vec3 near = at(uv + uNear) + at(uv - uNear) + at(uv + vec2(uNear.x, -uNear.y)) + at(uv - vec2(uNear.x, -uNear.y));
      color.rgb = clamp(color.rgb + (plain - near * 0.25) * uSharpen, 0.0, 1.0);
    }
  }
  vec3 c = uPhoto > 0.5 ? photoColor(color.rgb) : color.rgb;
  float alpha = 1.0;
  if (inside && uKeyed > 0.0) {
    alpha = mix(1.0, smoothstep(uKeyShape.x, uKeyShape.x + uKeyShape.y, distance(tint(c), tint(uKey))), uKeyed);
    c = withoutSpill(c);
  }
#ifdef STYLE
  if (inside) c = mix(c, styled(c, q), uStyleAmount);
#endif
  if (inside && uGlow > 0.0) c = 1.0 - (1.0 - c) * (1.0 - clamp(texture2D(uGlowSampler, uv).rgb * uGlow * 1.2, 0.0, 1.0));
  c = clamp(uColor * c + uShift, 0.0, 1.0);
  // il cubo delle regolazioni, dopo photoColor e dopo gli altri colori
#ifdef GRADE
  if (inside) c = graded(c);
#endif
  if (inside) {
    c *= 1.0 - uVignette * 0.95 * smoothstep(0.25, 1.05, length(q * 2.0 - 1.0) / 1.4142);
    // sul nero e sul bianco la pellicola ha meno grana che sui mezzi toni
    float light = dot(c, vec3(0.2126, 0.7152, 0.0722));
    if (uGrain > 0.0) c = clamp(c + grain(q * uGrains) * uGrain * (1.0 - 0.6 * abs(2.0 * light - 1.0)), 0.0, 1.0);
  }"""

    /** Lo stesso disegno di sempre, transizioni comprese: cambia solo da dove viene il colore del punto. */
    private val RICH = PLAIN_LOOK.changed("\nvoid main() {", "$HEAD\nvoid main() {").changed(PLAIN_PIXELS, PIXELS)
        .changed("uKeepAlpha > 0.5 ? color.a : 1.0", "uKeepAlpha > 0.5 ? color.a : alpha")

    fun rich(colors: Boolean, style: Boolean) = (if (colors) "#define GRADE\n" else "") + (if (style) "#define STYLE\n" else "") + RICH

    private fun String.changed(from: String, to: String): String {
        check(split(from).size == 2)
        return replace(from, to)
    }
}
