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
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.PatchNow
import net.maxeo.casadoc.video.ZoneNow
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * Disegna la seconda ripresa sotto la prima, già messa al suo posto. Con due sequenze il lettore di Media3 (1.9.5, e fino alla 1.11 il codice è lo
 * stesso) si ferma ai tagli, perché le due si aspettano a vicenda, ed esportando ai tagli escono fotogrammi neri o mescolati. [timeAt] dà l'istante del file per un istante del montaggio,
 * o null quando la seconda non si vede; [looks] sono i suoi effetti; [live] se si sta guardando,
 * e allora un fotogramma in ritardo si salta. Con [still] il file è una foto. [over] dice quando va sopra la prima: di solito non importa, perché
 * si toccano e basta. I decodificatori vengono da [decoders]; [watching] serve ai pezzi che, guardando, possono restare fermi.
 */
internal class SecondEffect(
    val file: File, val aspect: Float?, val looks: List<GlEffect>, val live: Boolean, val decoders: Decoders, val still: Boolean = false, val watching: LayersEffect.Watching? = null,
    val over: (Long) -> Boolean = { false }, val pose: Pose = Pose(),
    /** Le zone nascoste di questa ripresa, dagli istanti del suo file a cui può essere il fotogramma: si coprono per prime, subito dopo i ritocchi. */
    val zones: ((List<Long>) -> List<ZoneNow>)? = null,
    /** I fotogrammi ritoccati, da un istante del suo file. */
    val patches: ((Long) -> List<PatchNow>)? = null,
    /** Prima di ogni passaggio riceve l'istante del file del fotogramma che si vede, che non è proprio quello chiesto; null per una foto. */
    val showing: (Long?) -> Unit = {},
    val timeAt: (Long) -> Long?,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = program(context, null)

    /** Con [scratch] lavora sulle texture di un altro. */
    fun program(context: Context, scratch: Scratch?) = SecondProgram(this, looks.map { it.toGlShaderProgram(context, false) as BaseGlShaderProgram }, scratch)
}

internal class SecondProgram(private val effect: SecondEffect, private val looks: List<BaseGlShaderProgram>, private val shared: Scratch?) : BaseGlShaderProgram(false, 1), Decoders.Holder {
    private val source: GlProgram
    private val blend: GlProgram
    private var width = 1
    private var height = 1

    /** Due texture d'appoggio, che i passaggi si alternano. */
    private val scratch = shared ?: Scratch(2)

    /**
     * L'ultimo fotogramma decodificato. Da fermo l'anteprima ridisegna sempre quello che si vede e il seguente: con due copie non si torna indietro nel
     * file ogni volta.
     */
    private val copies = Scratch(if (effect.live) 2 else 1)

    /** L'istante chiesto per ogni copia, e quella del fotogramma che è nel decodificatore: -1 se non ce n'è ancora. */
    private val times = LongArray(copies.textures.size)

    /** E quello del fotogramma che c'è davvero: può non essere lo stesso, e le zone nascoste vanno dove dice lui. */
    private val real = Array(copies.textures.size) { emptyList<Long>() }

    /** L'istante di ogni copia, senza il dubbio di [real]. */
    private val shown = LongArray(copies.textures.size)
    private val painter: ZonePainter?
    private val patcher: PatchPainter?
    private var drawn = StaleFrames.NONE
    private var held = -1
    private var failed = false

    /** Quante volte di fila, da fermo, il fotogramma non è arrivato in tempo. */
    private var lates = 0

    init {
        try {
            source = GlProgram(VERTEX, SOURCE)
            blend = GlProgram(VERTEX, BLEND)
            painter = effect.zones?.let { ZonePainter() }
            patcher = effect.patches?.let { PatchPainter(strict = !effect.live) }
            for (p in listOf(source, blend)) p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        width = inputWidth
        height = inputHeight
        try {
            if (shared == null) scratch.make(width, height)
            copies.make(width, height)
            held = -1
            times.fill(NONE)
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
            // se non si riesce a leggere si vede solo la prima
            prepare(presentationTimeUs, false)
            val second = picture(presentationTimeUs)
            GlUtil.focusFramebufferUsingCurrentContext(target[0], width, height)
            GlUtil.clearFocusedBuffers()
            blend(inputTexId, second, presentationTimeUs)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    /** Non c'è ancora nessuna immagine: per la prima bisogna aprire il decodificatore. */
    val waiting get() = held < 0 && !failed

    /** La copia da disegnare; -1 se non si vede o non si legge. */
    private var current = -1

    /** Cerca il fotogramma dell'istante [time] del montaggio; con [frozen] va bene quello che c'è già. Falso se non si riesce a leggere. */
    fun prepare(time: Long, frozen: Boolean): Boolean {
        val at = effect.timeAt(time)
        current = if (at == null) -1 else copy(at, frozen)
        return at == null || current >= 0
    }

    /** La texture con la seconda ripresa al suo posto, dopo [prepare]; null se non si vede. */
    fun picture(time: Long): Int? {
        if (current < 0) return null
        var from = copies.textures[current]
        // una foto non ha tempi suoi: vale l'istante del montaggio
        val zones = effect.zones?.invoke(shownTimes(effect.timeAt(time))).orEmpty()
        val patches = effect.timeAt(time)?.let { effect.patches?.invoke(it) }.orEmpty()
        if (patcher != null && patches.isNotEmpty()) {
            // se poi si copre, nell'altra: chi copre legge da qui e scrive in quella
            val to = side(if (zones.isEmpty()) -1 else 0)
            try {
                patcher.draw(from, scratch.buffers[to], width, height, effect.aspect, effect.pose, patches)
            } catch (e: IOException) {
                throw VideoFrameProcessingException(e, time)
            }
            from = scratch.textures[to]
        }
        if (painter != null) {
            if (zones.isNotEmpty()) {
                // non in quella dove scrive il primo passaggio che segue
                painter.draw(from, scratch.buffers[side(-1)], width, height, effect.aspect, zones)
                from = scratch.textures[side(-1)]
            }
        }
        effect.showing(if (effect.still) null else shown[current])
        for ((i, l) in looks.withIndex()) {
            GlUtil.focusFramebufferUsingCurrentContext(scratch.buffers[side(i)], width, height)
            GlUtil.clearFocusedBuffers()
            l.drawFrame(from, time)
            from = scratch.textures[side(i)]
        }
        return from
    }

    /** In quale delle due texture finisce il passaggio [i], -1 per le zone nascoste: si alternano, e l'ultimo è sempre nella 1, perché [LayersEffect] intanto usa la 0. */
    private fun side(i: Int) = (i + looks.size) % 2

    /**
     * Gli istanti del file a cui può essere quello che si disegna. Dove la ripresa resta ferma, perché è finita o perché il telefono non ce la fa, conta anche
     * l'istante [asked] a cui si è nel montaggio: una zona che comincia lì copre quello che si vede lì.
     */
    private fun shownTimes(asked: Long?): List<Long> = if (effect.still) listOfNotNull(asked) else real[current].let { all -> if (asked == null || all.any { abs(it - asked) < STOPPED }) all else all + asked }

    /** Mescola la texture [first] e [second] nel framebuffer di adesso. */
    fun blend(first: Int, second: Int?, time: Long) {
        blend.use()
        blend.setSamplerTexIdUniform("uFirst", first, 0)
        blend.setSamplerTexIdUniform("uSecond", second ?: first, 1)
        blend.setFloatUniform("uHasSecond", if (second != null) 1f else 0f)
        blend.setFloatUniform("uOver", if (effect.over(time)) 1f else 0f)
        quad(blend)
    }

    /** La copia col fotogramma di [at], che si decodifica se non c'è già. */
    private fun copy(at: Long, frozen: Boolean): Int {
        if (failed) return -1
        for (i in times.indices) if (times[i] == at) return i
        if (effect.still) return if (held >= 0) held else photo()
        if (frozen && held >= 0) return held
        val f = try {
            frame(at)
        } catch (e: Exception) {
            // Android può riprendersi un decodificatore: se ne apre un altro
            effect.decoders.close(this)
            try {
                frame(at)
            } catch (again: Exception) {
                // nel file non può mancare senza che si sappia
                if (!effect.live) throw VideoFrameProcessingException(again)
                failed = true
                AppLog.error("CasadocStudio", LogEvent.TRIM, again)
                return -1
            }
        } ?: return held
        held = (held + 1) % times.size
        // un fotogramma arrivato in ritardo non è quello giusto: la prossima volta si va avanti a cercarlo
        times[held] = if (f.late) NONE else at
        // come in ZoneEffect: può esserci ancora l'immagine di quello prima
        val now = f.times
        val before = drawn.takeIf { !effect.live || effect.watching?.playing?.invoke() == true }
        real[held] = (now.flatMap { StaleFrames.times(before, it) }).distinct()
        drawn = now.first()
        shown[held] = drawn
        GlUtil.focusFramebufferUsingCurrentContext(copies.buffers[held], width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val frame = width.toFloat() / height
        val aspect = effect.aspect ?: frame
        source.use()
        source.setSamplerTexIdUniform("uTexSampler", f.texture, UNIT)
        source.setFloatsUniform("uMatrix", f.matrix)
        // intera nel fotogramma, con le bande nere: come fa Presentation con la prima
        source.setFloatsUniform("uFit", if (aspect > frame) floatArrayOf(1f, frame / aspect) else floatArrayOf(aspect / frame, 1f))
        val (acrossX, acrossY) = rows(effect.pose)
        source.setFloatsUniform("uAcross", acrossX)
        source.setFloatsUniform("uUp", acrossY)
        quad(source)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        return held
    }

    /** Il decodificatore col fotogramma nuovo di [at] nella texture; null se quello di prima va ancora bene. */
    private fun frame(at: Long): TakeFrames? {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + UNIT)
        try {
            val watching = effect.watching?.takeIf { it.playing() }
            val f = effect.decoders.of(this, effect.file, if (effect.live && effect.watching != null) 2 else 30, steal = watching == null || held < 0)
            if (f == null) {
                // guardando non si fa a turno: questo resta fermo, e chi sceglie quali muovere lo saprà
                watching?.pace?.limit(effect.decoders.open)
                return null
            }
            var shown = f.show(at)
            // nel file ci va quello giusto, anche se il telefono è lentissimo
            if (!effect.live) repeat(LATES) { if (f.late) f.show(at).let { if (it != TakeFrames.Shown.SAME) shown = it } }
            if (f.late && !effect.live) error("late at $at")
            if (!f.late) lates = 0 else if (watching == null && lates++ < LATES) effect.watching?.late?.invoke()
            return when (shown) {
                TakeFrames.Shown.NOTHING -> if (held >= 0 || effect.live) null else error("no frame at $at")
                TakeFrames.Shown.SAME -> f.takeIf { held < 0 }
                TakeFrames.Shown.NEW -> f
            }
        } finally {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
    }

    /** La foto nella copia, già dritta e con le bande nere. */
    private fun photo(): Int {
        val b = Sources.frame(effect.file, 0, width, height, effect.pose)
        if (b == null) {
            if (!effect.live) throw VideoFrameProcessingException("no photo")
            failed = true
            return -1
        }
        val image = GlUtil.createTexture(b)
        b.recycle()
        GlUtil.focusFramebufferUsingCurrentContext(copies.buffers[0], width, height)
        val p = GlProgram(VERTEX, PHOTO)
        p.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        p.use()
        p.setSamplerTexIdUniform("uTexSampler", image, 0)
        quad(p)
        p.delete()
        GlUtil.deleteTexture(image)
        held = 0
        return held
    }

    private fun quad(p: GlProgram) {
        p.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun release() {
        super.release()
        effect.decoders.close(this)
        for (l in looks) l.release()
        try {
            if (shared == null) scratch.drop()
            copies.drop()
            painter?.release()
            patcher?.release()
            source.delete()
            blend.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    companion object {
        private const val NONE = Long.MIN_VALUE

        /** [Pose.source] per le coordinate dello shader, che partono dal basso: due righe da moltiplicare per (x, y, 1). */
        private fun rows(pose: Pose): Pair<FloatArray, FloatArray> {
            fun at(x: Float, y: Float) = pose.source(x, 1 - y).let { it.first to 1 - it.second }
            val (ox, oy) = at(0f, 0f)
            val (xx, xy) = at(1f, 0f)
            val (yx, yy) = at(0f, 1f)
            return floatArrayOf(xx - ox, yx - ox, ox) to floatArrayOf(xy - oy, yy - oy, oy)
        }

        /** Oltre, il file non si legge proprio: ridisegnare non serve. */
        private const val LATES = 10

        /** Più distante di così dall'istante chiesto, il fotogramma non è il più vicino: è fermo. */
        private const val STOPPED = 100_000L

        /** L'unità di texture del decodificatore: sulla 0 lavora la prima ripresa, e a volte al suo posto si vedeva la seconda. */
        private const val UNIT = 7

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vPos;
void main() {
  gl_Position = aFramePosition;
  vPos = aFramePosition.xy * 0.5 + 0.5;
}"""

        private const val SOURCE = """
#extension GL_OES_EGL_image_external : require
precision highp float;
uniform samplerExternalOES uTexSampler;
uniform mat4 uMatrix;
uniform vec2 uFit;
uniform vec3 uAcross;
uniform vec3 uUp;
varying vec2 vPos;
void main() {
  vec2 p = (vPos - 0.5) / uFit + 0.5;
  vec2 inside = step(vec2(0.0), p) * step(p, vec2(1.0));
  vec3 q = vec3(clamp(p, 0.0, 1.0), 1.0);
  vec3 c = texture2D(uTexSampler, (uMatrix * vec4(dot(uAcross, q), dot(uUp, q), 0.0, 1.0)).xy).rgb;
  gl_FragColor = vec4(c * inside.x * inside.y, 1.0);
}"""

        // una Bitmap ha la prima riga in alto
        private const val PHOTO = """
precision highp float;
uniform sampler2D uTexSampler;
varying vec2 vPos;
void main() {
  gl_FragColor = vec4(texture2D(uTexSampler, vec2(vPos.x, 1.0 - vPos.y)).rgb, 1.0);
}"""

        private const val BLEND = """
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
