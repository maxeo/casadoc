@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** Gli effetti su un'immagine ferma, con lo stesso shader del video: per le miniature e per i fermi di dissolvenze e tendine. */
internal object LookPictures {
    /**
     * [picture] con ognuno degli insiemi di effetti di [looks]; [aspect] è la forma dell'immagine senza le bande nere, [fileTime] l'istante del file.
     * Il colore tolto diventa trasparente. Bloccante.
     */
    fun render(picture: Bitmap, looks: List<List<Effect>>, aspect: Float?, fileTime: Long = 0): List<Bitmap> = offscreen(picture) { from, w, h -> draw(from, w, h, looks, aspect, fileTime) }

    fun render(picture: Bitmap, look: List<Effect>, aspect: Float?, fileTime: Long) = render(picture, listOf(look), aspect, fileTime).single()

    /** [draw] riceve [picture] in una texture, e disegna in un framebuffer della stessa misura, già pronto; ha un contesto OpenGL e un thread suoi. Bloccante. */
    fun <T> offscreen(picture: Bitmap, draw: (texture: Int, width: Int, height: Int) -> T): T {
        // un thread suo: chi chiama può essere quello di OpenGL di Media3, col suo contesto
        val work = FutureTask { inContext(picture, draw) }
        Thread(work, "look-pictures").start()
        try {
            return work.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun <T> inContext(picture: Bitmap, draw: (Int, Int, Int) -> T): T {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val surface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        try {
            val w = picture.width
            val h = picture.height
            val from = GlUtil.createTexture(picture)
            val to = GlUtil.createTexture(w, h, false)
            GlUtil.focusFramebufferUsingCurrentContext(GlUtil.createFboForTexture(to), w, h)
            GlUtil.clearFocusedBuffers()
            return draw(from, w, h)
        } finally {
            // con il contesto se ne vanno anche texture e framebuffer
            GlUtil.destroyEglSurface(display, surface)
            GlUtil.destroyEglContext(EGL14.eglGetCurrentDisplay().takeIf { it != EGL14.EGL_NO_DISPLAY } ?: display, context)
        }
    }

    private fun draw(from: Int, w: Int, h: Int, looks: List<List<Effect>>, aspect: Float?, fileTime: Long): List<Bitmap> {
        val buffer = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, it, 0) }[0]
        // un programma solo per tutte: compilarlo è la parte più lenta
        var on = emptyList<Effect>()
        val project = VideoProject("", "", listOf(Clip("", File(""), fileTime, fileTime + 1)))
        val program = LookEffect(ClipLooks(project, 0) { on }, null, null, LookEffect.Part.COLORS, aspect = aspect, onTop = { true }) { it }.program()
        try {
            program.configure(w, h)
            return looks.map { look ->
                on = look.map { it.during(fileTime, fileTime + 1) }
                GlUtil.focusFramebufferUsingCurrentContext(buffer, w, h)
                GlUtil.clearFocusedBuffers()
                program.drawFrame(from, 0)
                read(w, h, look.any { it.kind == EffectKind.KEY })
            }
        } finally {
            program.release()
        }
    }

    /** Quello che c'è nel framebuffer. La prima riga della texture è la prima della Bitmap: leggendo non c'è niente da capovolgere. */
    fun read(w: Int, h: Int, transparent: Boolean): Bitmap {
        val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        GlUtil.checkGlError()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        if (!transparent) {
            out.copyPixelsFromBuffer(pixels)
            return out
        }
        // una Bitmap vuole i colori già moltiplicati per la trasparenza: ci pensa setPixels
        val row = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = (y * w + x) * 4
                row[x] = (pixels[i + 3].toInt() and 255 shl 24) or (pixels[i].toInt() and 255 shl 16) or (pixels[i + 1].toInt() and 255 shl 8) or (pixels[i + 2].toInt() and 255)
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }
}
