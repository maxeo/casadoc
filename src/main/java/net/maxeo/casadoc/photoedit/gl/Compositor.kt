package net.maxeo.casadoc.photoedit.gl

import kotlin.math.roundToInt
import net.maxeo.casadoc.photoedit.reach
import net.maxeo.casadoc.photoedit.cell
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.photoedit.Style
import android.opengl.GLES30
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Blur
import net.maxeo.casadoc.photoedit.ColorSteps
import net.maxeo.casadoc.photoedit.Effect
import net.maxeo.casadoc.photoedit.Grain
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Mask
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Sharpen
import net.maxeo.casadoc.photoedit.Vignette
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.sigma
import net.maxeo.casadoc.retouch.Affine
import java.io.Closeable
import java.io.IOException
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Che cosa si disegna: l'immagine ingrandita [zoom] volte, da ([x], [y]) punti del disegno, per [width] × [height]. */
data class View(val width: Int, val height: Int, val zoom: Double, val x: Double = 0.0, val y: Double = 0.0) {
    /** Dai punti dell'immagine a quelli del disegno. */
    val way get() = Affine.scale(zoom).then(Affine.move(-x, -y))
}

/** Una texture su cui si disegna. */
class Buffer internal constructor(val texture: Int, internal val frame: Int, val width: Int, val height: Int) {
    internal var used = 0
}

/** Mette insieme i livelli di un'immagine. Vive sul thread del suo contesto GL ([Egl]). */
class Compositor(store: PixelStore, fetch: Fetch = Fetch.Now) : Closeable {
    private val textures = Textures(store, fetch)
    private val free = ArrayList<Buffer>()
    private val all = ArrayList<Buffer>()

    private val layer by lazy { Program(Shaders.LAYER) }
    private val mix by lazy { Program(Shaders.MIX) }
    private val adjust by lazy { Program(Shaders.ADJUST) }
    private val effect by lazy { Program(Shaders.EFFECT) }
    private val half by lazy { Program(Shaders.HALF) }
    private val soft by lazy { Program(Shaders.SOFT) }
    private val output by lazy { Program(Shaders.OUTPUT) }

    /** 16 bit per colore dove il telefono ci sa disegnare. */
    private val deep = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_NUM_EXTENSIONS, it, 0) }.let { n -> (0 until n[0]).any { GLES30.glGetStringi(GLES30.GL_EXTENSIONS, it).let { e -> e == "GL_EXT_color_buffer_half_float" || e == "GL_EXT_color_buffer_float" } } }
    val largest = IntArray(1).also { GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, it, 0) }[0]

    // ---------------------------------------------------------------- dove si disegna

    private fun take(w: Int, h: Int): Buffer {
        val b = free.firstOrNull { it.width == w && it.height == h }?.also { free -= it } ?: make(w, h)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, b.frame)
        GLES30.glViewport(0, 0, w, h)
        b.used = turn
        return b
    }

    private fun make(w: Int, h: Int): Buffer {
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        // l'unità attiva è già presa da quello che si sta per disegnare
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, if (deep) GLES30.GL_RGBA16F else GLES30.GL_RGBA8, w, h)
        smooth(GLES30.GL_TEXTURE_2D, true)
        val texture = id[0]
        GLES30.glGenFramebuffers(1, id, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) throw IOException("framebuffer $w x $h")
        return Buffer(texture, id[0], w, h).also { all += it }
    }

    fun release(b: Buffer) {
        free += b
    }

    private var turn = 0

    /** Butta le texture che non servono da qualche disegno: dopo un cambio di grandezza resterebbero lì. */
    private fun tidy() {
        turn++
        for (b in free.filter { turn - it.used > 2 }) {
            drop(b)
            free -= b
        }
    }

    private fun drop(b: Buffer) {
        all -= b
        GLES30.glDeleteFramebuffers(1, intArrayOf(b.frame), 0)
        GLES30.glDeleteTextures(1, intArrayOf(b.texture), 0)
    }

    private fun empty(view: View) = take(view.width, view.height).also {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    // ---------------------------------------------------------------- i livelli

    /** Quello che c'è sotto il gruppo di livelli che si sta cambiando: finché si muove un cursore non si rifà. */
    private class Kept(val view: View, val size: Pair<Int, Int>, val below: List<List<Layer>>, val buffer: Buffer)

    private var kept: Kept? = null
    private var before: List<List<Layer>> = emptyList()
    private lateinit var view: View
    private var width = 0
    private var height = 0

    /** Disegna [p]; il risultato è di chi lo chiede, che lo restituisce con [release]. */
    fun render(p: PhotoProject, view: View): Buffer {
        GLES30.glDisable(GLES30.GL_BLEND)
        this.view = view
        width = p.width
        height = p.height
        tidy()
        textures.next()
        val groups = p.layers.clippings()
        val same = groups.zip(before).takeWhile { (a, b) -> a == b }.size
        before = groups
        var start = kept?.takeIf { it.view == view && it.size == p.width to p.height && it.below.size <= groups.size && groups.subList(0, it.below.size) == it.below && !textures.changed }
        // con un livello solo sotto non c'è niente da risparmiare
        val stop = if (same in 2 until groups.size) same else 0
        if (start != null && stop > 0 && start.below.size != stop) start = null
        if (start == null) forget()
        var now = start?.let { copy(it.buffer) } ?: empty(view)
        for (i in (start?.below?.size ?: 0) until groups.size) {
            if (i == stop && start == null && stop > 0) kept = Kept(view, p.width to p.height, groups.subList(0, stop), copy(now))
            now = group(groups[i], now)
        }
        return now
    }

    private fun forget() {
        kept?.let { release(it.buffer) }
        kept = null
    }

    private fun copy(b: Buffer): Buffer {
        val to = take(b.width, b.height)
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, b.frame)
        GLES30.glBlitFramebuffer(0, 0, b.width, b.height, 0, 0, b.width, b.height, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to.frame)
        return to
    }

    private fun stack(layers: List<Layer>, under: Buffer): Buffer = layers.clippings().fold(under) { now, g -> group(g, now) }

    /** Un livello con quelli agganciati, sopra [under], che non serve più. */
    private fun group(g: List<Layer>, under: Buffer): Buffer {
        val base = g[0]
        if (!base.visible || base.opacity <= 0f) return under
        val clips = g.drop(1).filter { it.visible && it.opacity > 0f }
        val plain = base.full().copy(blend = Blend.NORMAL)
        return when (val c = base.content) {
            is Adjust -> adjusted(under, base, c.settings, false)
            is Picture -> if (clips.isEmpty()) picture(under, base, c, false)
                else whole(under, clips.fold(picture(empty(view), plain, c, false), ::clip), base.copy(mask = null))
            is Group -> if (c.through && clips.isEmpty()) {
                if (base.cover == 1f && base.mask == null) stack(c.layers, under) else mixed(under, stack(c.layers, copy(under)), base)
            } else {
                val inside = stack(c.layers, empty(view))
                if (clips.isEmpty()) whole(under, inside, base) else whole(under, clips.fold(whole(empty(view), inside, plain), ::clip), base.copy(mask = null))
            }
        }
    }

    private fun clip(under: Buffer, l: Layer): Buffer = when (val c = l.content) {
        is Adjust -> adjusted(under, l, c.settings, true)
        is Picture -> picture(under, l, c, true)
        is Group -> whole(under, stack(c.layers, empty(view)), l, true)
    }

    private fun picture(under: Buffer, l: Layer, c: Picture, clip: Boolean): Buffer {
        val piece = textures.get(c.pixels, c.place.then(view.way), view, 4, l.id) ?: return under
        layer.use()
        placed(layer, "Image", 1, piece)
        layer.int("uWhole", 0)
        return layered(under, l, clip)
    }

    private fun whole(under: Buffer, top: Buffer, l: Layer, clip: Boolean = false): Buffer {
        layer.use()
        layer.texture("uImage", 1, top.texture)
        layer.int("uWhole", 1)
        return layered(under, l, clip).also { release(top) }
    }

    private fun layered(under: Buffer, l: Layer, clip: Boolean): Buffer {
        layer.int("uClip", if (clip) 1 else 0)
        return pass(layer, under, l)
    }

    private fun mixed(under: Buffer, top: Buffer, l: Layer): Buffer {
        mix.use()
        mix.texture("uImage", 1, top.texture)
        return pass(mix, under, l).also { release(top) }
    }

    /** Disegna col programma già pronto da [under], con maschera, opacità e fusione di [l]. */
    private fun pass(p: Program, under: Buffer, l: Layer): Buffer {
        masked(p, l.mask, if (l.blend.filled) l.opacity else l.cover, l.id)
        if (p !== mix) {
            p.int("uBlend", l.blend.ordinal)
            p.float("uFill", if (l.blend.filled) l.fill else 1f)
        }
        p.texture("uUnder", 0, under.texture)
        val to = take(view.width, view.height)
        p.draw()
        release(under)
        return to
    }

    private fun masked(p: Program, m: Mask?, opacity: Float, id: String) {
        p.float("uOpacity", opacity)
        val piece = m?.takeIf { it.on }?.let { textures.get(it.pixels, it.place.then(view.way), view, 1, id) }
        // una maschera tutta fuori da quello che si vede vale quanto il suo esterno
        p.int("uMasked", if (piece == null) 0 else 1)
        if (m?.on == true && piece == null) p.float("uOpacity", opacity * m.outside / 255f)
        p.float("uOutside", (m?.outside ?: 0) / 255f)
        if (piece != null) placed(p, "Mask", 2, piece) else p.int("uMask", 2)
    }

    private fun placed(p: Program, name: String, unit: Int, t: Textures.Piece) {
        p.texture("u$name", unit, t.texture)
        val back = t.way.inverse()
        p.floats("u${name}Across", back.a.toFloat(), back.b.toFloat(), back.c.toFloat())
        p.floats("u${name}Down", back.d.toFloat(), back.e.toFloat(), back.f.toFloat())
        p.floats("u${name}Size", t.width.toFloat(), t.height.toFloat(), t.left.toFloat(), t.top.toFloat())
    }

    // ---------------------------------------------------------------- le regolazioni

    private class Table(val curves: Int, val cube: Int, val matrix: FloatArray?)

    private val tables = object : LinkedHashMap<Adjustment, Table>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Adjustment, Table>) = (size > 24).also { if (it) drop(eldest.value) }
    }

    private fun drop(t: Table) = GLES30.glDeleteTextures(2, intArrayOf(t.curves, t.cube), 0)

    private fun table(a: Adjustment) = tables.getOrPut(a) {
        val s = ColorSteps.of(a)!!
        fun texture(kind: Int, load: () -> Unit) = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0].also {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(kind, it)
            smooth(kind, true)
            load()
            GLES30.glBindTexture(kind, 0)
        }
        val curves = s.curves?.let { c ->
            val n = ColorSteps.CURVE
            texture(GLES30.GL_TEXTURE_2D) {
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, n, 1, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, FloatBuffer.wrap(FloatArray(n * 4) { i -> if (i % 4 == 3) 1f else c[i % 4 * n + i / 4] }))
            }
        }
        val cube = s.cube?.let { c ->
            val n = ColorSteps.CUBE
            val rows = (n + 7) / 8
            val flat = FloatArray(n * 8 * n * rows * 4)
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
                val at = ((b / 8 * n + g) * n * 8 + b % 8 * n + r) * 4
                System.arraycopy(c, ((b * n + g) * n + r) * 3, flat, at, 3)
                flat[at + 3] = 1f
            }
            texture(GLES30.GL_TEXTURE_2D) { GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, n * 8, n * rows, 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, FloatBuffer.wrap(flat)) }
        }
        Table(curves ?: 0, cube ?: 0, s.matrix)
    }

    private fun adjusted(under: Buffer, l: Layer, a: Adjustment, clip: Boolean): Buffer {
        if (a.neutral && l.blend == Blend.NORMAL) return under
        if (a is Effect) return effected(under, l, a, clip)
        val t = table(a)
        adjust.use()
        adjust.int("uHasCurves", if (t.curves != 0) 1 else 0)
        adjust.int("uHasMatrix", if (t.matrix != null) 1 else 0)
        adjust.int("uHasCube", if (t.cube != 0) 1 else 0)
        adjust.texture("uCurves", 3, t.curves)
        adjust.texture("uCube", 4, t.cube)
        t.matrix?.let { adjust.floats("uMatrix", *it) }
        return pass(adjust, under, l)
    }

    private fun effected(under: Buffer, l: Layer, a: Effect, clip: Boolean): Buffer {
        val short = minOf(width, height) * view.zoom
        val sigma = a.sigma * short
        var steps = 0
        val blurred = if (sigma > 0) {
            while (sigma / (1 shl steps) > 4) steps++
            softened(under, sigma, steps)
        } else null
        effect.use()
        effect.int("uClip", if (clip) 1 else 0)
        effect.floats("uStart", view.x.toFloat(), view.y.toFloat())
        effect.floats("uCanvas", (width * view.zoom).toFloat(), (height * view.zoom).toFloat())
        effect.texture("uSoft", 3, blurred?.texture ?: under.texture)
        if (blurred != null) effect.floats("uSoftStep", 1f / (blurred.width shl steps), 1f / (blurred.height shl steps))
        val (kind, amount, size) = when (a) {
            is Sharpen -> Triple(0, a.amount * 2.5f, 1f)
            is Blur -> Triple(1, 1f, 1f)
            is Grain -> Triple(2, a.amount * 0.5f, max(0.5, short / 1400 * (0.5 + 3.5 * a.size)).toFloat())
            is Vignette -> Triple(3, a.strength, a.from)
            is Style -> Triple(4 + a.kind.ordinal, a.amount, if (a.kind == Trick.POSTER) 2f + ((1 - a.size) * 6).roundToInt() else max(if (a.kind == Trick.SPLIT) 0.0 else 1.0, a.cell * short).toFloat())
        }
        effect.int("uKind", kind)
        effect.float("uAmount", amount)
        effect.float("uSize", size)
        return pass(effect, under, l).also { blurred?.let(::release) }
    }

    /** [from] sfocato, ridotto [steps] volte a metà: a grandezza piena un raggio largo leggerebbe migliaia di punti. */
    private fun softened(from: Buffer, sigma: Double, steps: Int): Buffer {
        var now = from
        fun step(p: Program, w: Int, h: Int, set: () -> Unit) {
            val to = take(w, h)
            p.use()
            p.texture("uUnder", 0, now.texture)
            set()
            p.draw()
            if (now !== from) release(now)
            now = to
        }
        repeat(steps) { step(half, (now.width + 1) / 2, (now.height + 1) / 2) {} }
        val scale = 1 shl steps
        // rimpicciolire ha già sfocato un poco
        val left = sqrt(max(0.01, sigma * sigma - (scale * scale - 1) / 12.0)) / scale
        for ((x, y) in listOf(1 to 0, 0 to 1)) step(soft, now.width, now.height) {
            soft.ints("uWay", x, y)
            soft.float("uSigma", left.toFloat())
        }
        return now
    }

    // ---------------------------------------------------------------- il risultato

    private var plain: Buffer? = null

    /** I punti di [b] da ([left], [top]) per [w] × [h], col rosso nel byte più basso; stesi su [ground] se c'è. ([x], [y]) è dove [b] comincia nell'immagine. */
    fun read(b: Buffer, left: Int, top: Int, w: Int, h: Int, x: Int, y: Int, into: java.nio.Buffer, ground: Int? = null) {
        val to = plain?.takeIf { it.width >= w && it.height >= h } ?: run {
            plain?.let(::drop)
            val id = IntArray(1)
            GLES30.glGenTextures(1, id, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0])
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h)
            val texture = id[0]
            GLES30.glGenFramebuffers(1, id, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
            Buffer(texture, id[0], w, h).also { plain = it }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to.frame)
        GLES30.glViewport(0, 0, w, h)
        output.use()
        output.texture("uUnder", 0, b.texture)
        output.ints("uFrom", left, top)
        output.ints("uStart", x, y)
        output.int("uShow", 0)
        output.int("uFlat", if (ground != null) 1 else 0)
        if (ground != null) output.floats("uGround", (ground shr 16 and 255) / 255f, (ground shr 8 and 255) / 255f, (ground and 255) / 255f)
        output.draw()
        GLES30.glPixelStorei(GLES30.GL_PACK_ALIGNMENT, 4)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, into)
        checked()
    }

    /** Porta [b] sullo schermo di [w] × [h] punti: il suo primo punto va in ([left], [top]); [inside] è dove c'è l'immagine. */
    fun show(b: Buffer, w: Int, h: Int, left: Int, top: Int, inside: FloatArray, wide: Boolean, check: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, w, h)
        output.use()
        output.texture("uUnder", 0, b.texture)
        output.ints("uFrom", -left, -top)
        output.ints("uStart", 0, 0)
        output.int("uHeight", h)
        output.floats("uInside", *inside)
        output.int("uShow", 1)
        output.int("uFlat", 0)
        output.int("uWide", if (wide) 1 else 0)
        output.floats("uGround", 0f, 0f, 0f)
        output.float("uCheck", check)
        output.draw()
    }

    private fun checked() {
        val e = GLES30.glGetError()
        if (e == GLES30.GL_OUT_OF_MEMORY) throw OutOfMemoryError("GL")
        if (e != GLES30.GL_NO_ERROR) throw IOException("GL $e")
    }

    /** Qualche pezzo a piena risoluzione deve ancora arrivare. */
    val waiting get() = textures.waiting

    override fun close() {
        textures.close()
        all.toList().forEach(::drop)
        plain?.let(::drop)
        tables.values.forEach(::drop)
        tables.clear()
        free.clear()
        kept = null
    }

    companion object {
        internal fun smooth(kind: Int, on: Boolean) {
            val filter = if (on) GLES30.GL_LINEAR else GLES30.GL_NEAREST
            GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MIN_FILTER, filter)
            GLES30.glTexParameteri(kind, GLES30.GL_TEXTURE_MAG_FILTER, filter)
            for (side in listOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T)) GLES30.glTexParameteri(kind, side, GLES30.GL_CLAMP_TO_EDGE)
        }

        /** Fin dove, in punti dell'immagine, le regolazioni di [p] guardano intorno a un punto. */
        fun reach(p: PhotoProject): Int {
            fun of(layers: List<Layer>): Double = layers.filter { it.visible }.sumOf { l ->
                when (val c = l.content) {
                    is Adjust -> (c.settings as? Effect)?.takeIf { !it.neutral }?.let { it.reach * minOf(p.width, p.height) + 2 } ?: 0.0
                    is Group -> of(c.layers)
                    is Picture -> 0.0
                }
            }
            return ceil(of(p.layers)).toInt()
        }
    }
}
