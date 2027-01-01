@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.opengl.GLES20
import android.os.SystemClock
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * I pezzi sopra A, dal più basso: ognuno si compone con quello che c'è già sotto, come se fossero sempre due riprese. In un passaggio solo, con le
 * stesse texture per tutti: di suo ogni pezzo tiene solo l'ultimo fotogramma, e il decodificatore finché si vede.
 */
internal class LayersEffect(val layers: List<Layer>, val watching: Watching?) : GlEffect {
    /**
     * Un pezzo da [from] a [until], coi tempi del montaggio: [below] mette al suo posto quello che ha sotto, [shot] disegna lui. [covers] quando
     * nasconde tutto il resto, [area] quanta parte del video occupa.
     */
    class Layer(val from: Long, val until: Long, val below: PlaceEffect, val shot: SecondEffect, val covers: (Long) -> Boolean, val area: (Long) -> Float)

    /**
     * Mentre si guarda l'anteprima: [playing] se sta andando, e allora qualche pezzo può restare fermo; [slowed] lo dice. [late] quando, da fermo, un
     * pezzo non è ancora arrivato al suo fotogramma: bisogna ridisegnare. [done] finito ogni disegno. [patient] se
     * intanto si vede ancora l'immagine di prima: meglio tenerla un po' di più che farne vedere una senza un pezzo.
     */
    class Watching(val pace: Pace, val playing: () -> Boolean, val slowed: (Boolean) -> Unit, val late: () -> Unit = {}, val done: () -> Unit = {},
        val patient: () -> Boolean = { false })

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = LayersProgram(this, context)
}

private class LayersProgram(private val effect: LayersEffect, private val context: Context) : BaseGlShaderProgram(false, 1) {
    private class Drawn(val below: BaseGlShaderProgram, val shot: SecondProgram)

    /** I programmi nascono quando il pezzo comincia e se ne vanno quando finisce. */
    private val ready = HashMap<LayersEffect.Layer, Drawn>()
    private val scratch = Scratch(3)
    private val copy = try {
        GlProgram(SecondProgram.VERTEX, COPY).apply {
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
        try {
            scratch.make(width, height)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        for (d in ready.values) configure(d)
        return Size(width, height)
    }

    private fun configure(d: Drawn) {
        d.below.configure(width, height)
        d.shot.configure(width, height)
    }

    private fun drawn(layer: LayersEffect.Layer) = ready.getOrPut(layer) {
        Drawn(layer.below.toGlShaderProgram(context, false) as BaseGlShaderProgram, layer.shot.program(context, scratch)).also(::configure)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val target = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            val here = effect.layers.filter { presentationTimeUs >= it.from && presentationTimeUs < it.until }
            // quello che è finito lascia il suo decodificatore prima che ne serva un altro
            for (gone in ready.keys.filter { it !in here }) ready.remove(gone)?.release()
            // dall'alto: sotto uno che copre tutto non serve nemmeno decodificare
            val covering = here.indexOfLast { it.covers(presentationTimeUs) }
            val seen = here.drop(maxOf(0, covering))
            val still = still(seen, presentationTimeUs)
            // guardando non si resta sul nero finché non sono pronti tutti: chi non si è ancora aperto si aggiunge ai disegni dopo, dal basso
            val soon = SystemClock.elapsedRealtime() + if (effect.watching?.patient?.invoke() == true) PATIENT else SOON
            var missing = false
            var shown = seen.filter {
                val shot = drawn(it).shot
                if (effect.watching != null && shot.waiting && SystemClock.elapsedRealtime() > soon) {
                    missing = true
                    false
                } else shot.prepare(presentationTimeUs, it in still)
            }
            // chi doveva coprire tutto non si legge: allora si vede quello che ha sotto
            if (covering > 0 && seen.first() !in shown) shown = here.take(covering).filter { drawn(it).shot.prepare(presentationTimeUs, false) } + shown
            if (shown.isEmpty()) {
                into(target[0])
                copy.use()
                copy.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                copy.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            }
            shown.forEachIndexed { i, layer ->
                val d = drawn(layer)
                val picture = d.shot.picture(presentationTimeUs)
                into(scratch.buffers[BELOW])
                d.below.drawFrame(if (i == 0) inputTexId else scratch.textures[DONE], presentationTimeUs)
                into(if (i == shown.lastIndex) target[0] else scratch.buffers[DONE])
                d.shot.blend(scratch.textures[BELOW], picture, presentationTimeUs)
            }
            effect.watching?.let { w ->
                val moving = seen.count { !it.shot.still } - still.size
                if (w.playing()) w.pace.drawn(SystemClock.elapsedRealtime(), presentationTimeUs, moving) else w.pace.rest()
                w.slowed(still.isNotEmpty())
                if (missing && !w.playing()) w.late() else w.done()
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    /** Quelli che per adesso restano fermi: i più piccoli, se si guarda e il telefono non ce la fa con tutti. */
    private fun still(seen: List<LayersEffect.Layer>, time: Long): Set<LayersEffect.Layer> {
        val w = effect.watching ?: return emptySet()
        if (!w.playing()) return emptySet()
        val videos = seen.filter { !it.shot.still }
        if (videos.size <= w.pace.budget) return emptySet()
        return videos.sortedByDescending { it.area(time) }.drop(w.pace.budget).toSet()
    }

    private fun into(buffer: Int) {
        GlUtil.focusFramebufferUsingCurrentContext(buffer, width, height)
        GlUtil.clearFocusedBuffers()
    }

    private fun Drawn.release() {
        below.release()
        shot.release()
    }

    override fun release() {
        super.release()
        for (d in ready.values) d.release()
        ready.clear()
        try {
            scratch.drop()
            copy.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        /** Le texture in comune: [SecondProgram] finisce sempre nella 1, e allora la 0 è libera. */
        const val BELOW = 0
        const val DONE = 2

        /** Dopo questi millesimi, in un disegno non si aprono altri decodificatori. */
        const val SOON = 250L

        /** Lo stesso da fermi, con l'immagine di prima ancora lì. */
        const val PATIENT = 1_500L

        const val COPY = """
precision highp float;
uniform sampler2D uTexSampler;
varying vec2 vPos;
void main() {
  gl_FragColor = texture2D(uTexSampler, vPos);
}"""
    }
}

/** Texture d'appoggio con il loro framebuffer, grandi quanto il video. */
internal class Scratch(size: Int) {
    val textures = IntArray(size)
    val buffers = IntArray(size)

    fun make(width: Int, height: Int) {
        drop()
        for (i in textures.indices) {
            textures[i] = GlUtil.createTexture(width, height, false)
            buffers[i] = GlUtil.createFboForTexture(textures[i])
        }
    }

    fun drop() {
        for (i in textures.indices) {
            if (buffers[i] != 0) GlUtil.deleteFbo(buffers[i])
            if (textures[i] != 0) GlUtil.deleteTexture(textures[i])
            buffers[i] = 0
            textures[i] = 0
        }
    }
}
