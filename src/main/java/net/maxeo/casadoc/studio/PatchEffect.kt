@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.video.PatchNow
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.ZoneNow
import java.io.File
import java.io.IOException
import kotlin.math.min
import kotlin.math.roundToInt

/** I fotogrammi ritoccati, letti dal loro file e messi su un'immagine ferma. */
internal object PatchPictures {
    /** Dove sta, in un fotogramma [width]×[height], l'immagine di forma [aspect] senza le bande nere. */
    fun place(width: Int, height: Int, aspect: Float): RectF {
        val wide = aspect > width.toFloat() / height
        val w = if (wide) width.toFloat() else height * aspect
        val h = if (wide) width / aspect else height.toFloat()
        return RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    /** Il ritocco [p] di un pezzo messo dritto come dice [pose], di [w]×[h] punti e già bucato. Se il file non si legge è un errore. */
    fun load(p: PatchNow, pose: Pose, w: Int, h: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(p.file.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) throw IOException("patch")
        val (bw, bh) = if (pose.sideways) h to w else w to h
        o.inSampleSize = generateSequence(1) { it * 2 }.first { o.outWidth / (it * 2) < bw || o.outHeight / (it * 2) < bh }
        o.inJustDecodeBounds = false
        o.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        val read = BitmapFactory.decodeFile(p.file.path, o) ?: throw IOException("patch")
        val sized = Sources.posed(read, pose).let { if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true) }
        if (p.holes.isEmpty()) return sized
        return (if (sized.isMutable) sized else sized.copy(Bitmap.Config.ARGB_8888, true)).also { punch(it, p.holes) }
    }

    /** Toglie da [b] quello che sta dentro [holes], con un margine: anche la sfumatura del bordo della zona, e i punti che rimpicciolendo si sono mescolati. */
    private fun punch(b: Bitmap, holes: List<ZoneNow>) {
        val (w, h) = b.width.toFloat() to b.height.toFloat()
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            style = Paint.Style.FILL_AND_STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 4 + min(w, h) * .03f
        }
        val canvas = Canvas(b)
        for (z in holes) canvas.drawPath(Path().apply {
            z.outline(w / h).forEachIndexed { i, p -> if (i == 0) moveTo(p.x * w, p.y * h) else lineTo(p.x * w, p.y * h) }
            close()
        }, ink)
    }

    /** [picture], che dentro le bande nere ha la forma [aspect], coi [patches] sopra: un'immagine nuova, o la stessa se non ce ne sono. */
    fun draw(picture: Bitmap, patches: List<PatchNow>, pose: Pose, aspect: Float?): Bitmap {
        if (patches.isEmpty()) return picture
        val out = picture.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val to = place(out.width, out.height, aspect ?: (out.width.toFloat() / out.height))
        for (p in patches) {
            val b = load(p, pose, to.width().roundToInt().coerceAtLeast(1), to.height().roundToInt().coerceAtLeast(1))
            canvas.drawBitmap(b, null, to, Paint(Paint.FILTER_BITMAP_FLAG))
            b.recycle()
        }
        return out
    }

    /** Il contrario di [Sources.posed]: da come si vede a com'è nel file. */
    fun unposed(b: Bitmap, pose: Pose): Bitmap = if (!pose.changes) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply {
        if (pose.mirror) postScale(-1f, 1f)
        postRotate(-pose.turn.toFloat())
    }, true)
}

/**
 * I fotogrammi ritoccati di un pezzo, sull'immagine appena messa dritta: dopo vengono le zone nascoste, e poi tutto il resto. [patches] dà quelli dell'istante del
 * montaggio. Esportando ([strict]) uno che non si può disegnare ferma tutto; guardando manca e basta.
 */
internal class PatchEffect(private val aspect: Float?, private val pose: Pose, private val strict: Boolean, private val patches: (Long) -> List<PatchNow>) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : BaseGlShaderProgram(false, 1) {
        private val painter = gl { PatchPainter(strict) }
        private var width = 1
        private var height = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            width = inputWidth
            height = inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) = gl {
            val target = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, target, 0)
            painter.draw(inputTexId, target[0], width, height, aspect, pose, patches(presentationTimeUs))
        }

        override fun release() {
            super.release()
            gl { painter.release() }
        }
    }

    private fun <T> gl(block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        throw e as? VideoFrameProcessingException ?: VideoFrameProcessingException(e)
    }
}

/** Mette i ritocchi su una texture, col contesto OpenGL di chi chiama. Di ognuno si tiene una texture sola, grande quanto serve: si rifà solo se cambiano i buchi. */
internal class PatchPainter(private val strict: Boolean) {
    private val copy = fullProgram(SecondProgram.VERTEX, COPY)
    private val blend = fullProgram(SecondProgram.VERTEX, BLEND)

    /** Dall'usata meno di recente. */
    private val textures = LinkedHashMap<PatchNow, Int>(8, .75f, true)
    private val broken = HashSet<File>()
    private var made = Triple(0, 0, Pose())

    /** Mette [input] nel framebuffer [target], di [width]×[height], coi [patches] sopra. [aspect] è la forma dell'immagine dentro le bande nere. */
    fun draw(input: Int, target: Int, width: Int, height: Int, aspect: Float?, pose: Pose, patches: List<PatchNow>) {
        if (patches.isNotEmpty() && aspect == null && strict) throw IOException("aspect")
        val to = PatchPictures.place(width, height, aspect ?: (width.toFloat() / height))
        val now = Triple(to.width().roundToInt().coerceAtLeast(1), to.height().roundToInt().coerceAtLeast(1), pose)
        if (now != made) {
            drop(0)
            made = now
        }
        // prima le texture: farne una cambia quella legata
        val ready = patches.mapNotNull(::texture)
        GlUtil.focusFramebufferUsingCurrentContext(target, width, height)
        copy.use()
        copy.setSamplerTexIdUniform("uTexSampler", input, 0)
        copy.quad()
        if (ready.isEmpty()) return
        GLES20.glEnable(GLES20.GL_BLEND)
        // una Bitmap ha i colori già moltiplicati
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        try {
            for (texture in ready) {
                blend.use()
                blend.setSamplerTexIdUniform("uPatch", texture, 0)
                blend.setFloatsUniform("uPlace", floatArrayOf(to.left / width, to.top / height, to.width() / width, to.height() / height))
                blend.quad()
            }
        } finally {
            GLES20.glDisable(GLES20.GL_BLEND)
        }
        // da fermo l'anteprima ridisegna due fotogrammi vicini: quello appena passato si tiene ancora
        drop(patches.size + 1)
    }

    private fun texture(p: PatchNow): Int? {
        textures[p]?.let { return it }
        if (p.file in broken) return null
        return try {
            val b = PatchPictures.load(p, made.third, made.first, made.second)
            GlUtil.createTexture(b).also {
                b.recycle()
                textures[p] = it
            }
        } catch (e: Exception) {
            if (strict) throw e
            broken += p.file
            AppLog.error("CasadocStudio", LogEvent.TRIM, e)
            null
        }
    }

    /** Ne restano al più [keep]. */
    private fun drop(keep: Int) {
        val all = textures.entries.iterator()
        while (textures.size > keep) all.next().let {
            GlUtil.deleteTexture(it.value)
            all.remove()
        }
    }

    fun release() {
        drop(0)
        copy.delete()
        blend.delete()
    }

    private companion object {
        const val COPY = """
precision highp float;
uniform sampler2D uTexSampler;
varying vec2 vPos;
void main() { gl_FragColor = texture2D(uTexSampler, vPos); }"""

        // la prima riga di una Bitmap è quella in alto
        const val BLEND = """
precision highp float;
uniform sampler2D uPatch;
uniform vec4 uPlace;
varying vec2 vPos;
void main() {
  vec2 p = (vec2(vPos.x, 1.0 - vPos.y) - uPlace.xy) / uPlace.zw;
  if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) discard;
  gl_FragColor = texture2D(uPatch, p);
}"""
    }
}
