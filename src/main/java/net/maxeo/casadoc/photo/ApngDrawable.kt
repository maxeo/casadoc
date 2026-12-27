package net.maxeo.casadoc.photo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.photo.decode.Apng
import net.maxeo.casadoc.photo.decode.Input
import java.io.Closeable
import java.io.IOException

/** Un png animato: un thread suo compone i fotogrammi, qui si disegna l'ultimo pronto. */
class ApngDrawable(file: Content, private val width: Int, private val height: Int) : Drawable(), Animatable, Closeable {
    private val input = Input(file)
    private val animation = Apng.open(input, Photos.embedded) ?: throw IOException("animazione")
    private val thread = HandlerThread("apng").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(android.os.Looper.getMainLooper())
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    @Volatile private var running = false
    private var shown = 0
    private val frames = Array(2) { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
    private var front = 0

    val bitmap get() = frames[front]

    private var delay = 0
    private var next = 0L

    init {
        delay = animation.next()
        frames[0].setPixels(animation.canvas, 0, width, 0, 0, width, height)
        setBounds(0, 0, width, height)
    }

    private val step = object : Runnable {
        override fun run() {
            if (!running) return
            // [plays] zero: senza fine
            if (++shown >= animation.count * animation.plays && animation.plays > 0) {
                running = false
                return
            }
            try {
                delay = animation.next()
            } catch (e: Exception) {
                // rovinato più avanti: resta l'ultimo fotogramma
                running = false
                return
            } catch (e: OutOfMemoryError) {
                running = false
                return
            }
            val back = 1 - front
            frames[back].setPixels(animation.canvas, 0, width, 0, 0, width, height)
            main.post {
                front = back
                invalidateSelf()
                // il prossimo si prepara solo dopo che questo è a schermo, sull'altra bitmap
                next = maxOf(next + delay, SystemClock.uptimeMillis())
                worker.postAtTime(this, next)
            }
        }
    }

    override fun start() {
        if (running || !thread.isAlive) return
        running = true
        next = SystemClock.uptimeMillis() + delay
        worker.postAtTime(step, next)
    }

    override fun stop() {
        running = false
        worker.removeCallbacks(step)
    }

    override fun isRunning() = running

    override fun draw(canvas: Canvas) = canvas.drawBitmap(bitmap, null, bounds, paint)

    override fun getIntrinsicWidth() = width
    override fun getIntrinsicHeight() = height
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Lo vuole Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun close() {
        stop()
        worker.post { input.close() }
        thread.quitSafely()
    }
}
