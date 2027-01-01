package net.maxeo.casadoc.camera

import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.TextureView
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.gl.Egl
import net.maxeo.casadoc.photoedit.gl.Program
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.camera.LiveShader
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.Graded
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.IntBuffer
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Quanto costa un filtro dal vivo, sulla fotocamera vera a tutto schermo: niente, la matrice degli effetti di sempre, lo shader sulla vista e un
 * passaggio OpenGL fra la fotocamera e lo schermo. Da lanciare a mano su un telefono, con `-e filterSeconds 120`: senza, ogni modo dura 5 secondi e
 * i numeri non dicono niente. `-e filterModes shader` ne prova uno solo. I risultati vanno nel registro (`FilterSpeed`).
 */
@RunWith(AndroidJUnit4::class)
class FilterSpeedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val arguments = InstrumentationRegistry.getArguments()
    private val seconds = arguments.getString("filterSeconds")?.toInt() ?: 5
    private val metrics = HandlerThread("misure").apply { start() }

    private fun heat() = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
    private fun List<Double>.at(part: Double) = if (isEmpty()) 0.0 else sorted()[((size - 1) * part).toInt()]

    @Test fun modes() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.CAMERA")
        val manager = app.getSystemService(CameraManager::class.java)
        val lens = frameLens(manager)
        assumeTrue("nessuna fotocamera", lens != null)
        instrumentation.runOnMainSync { app.settings.introSeen() }
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val wanted = arguments.getString("filterModes")?.split(',') ?: listOf("niente", "matrice", "shader", "opengl", "niente")
            for (mode in wanted) if (mode != "shader" || Build.VERSION.SDK_INT >= 33) measure(activity, manager, lens!!, mode)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            metrics.quitSafely()
        }
    }

    private fun measure(activity: MainActivity, manager: CameraManager, lens: Lens, mode: String) {
        val live = if (mode == "shader" && Build.VERSION.SDK_INT >= 33) LiveShader(Mood.CINEMA).effect(1f) else null
        val shown = AtomicInteger()
        val gpu = Collections.synchronizedList(ArrayList<Double>())
        val total = Collections.synchronizedList(ArrayList<Double>())
        val ready = CountDownLatch(1)
        var texture: SurfaceTexture? = null
        lateinit var view: TextureView
        val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            total += m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6
            if (Build.VERSION.SDK_INT >= 31) gpu += m.getMetric(FrameMetrics.GPU_DURATION) / 1e6
        }
        instrumentation.runOnMainSync {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            view = TextureView(activity)
            view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { texture = t; ready.countDown() }
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture) = true
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) { shown.incrementAndGet() }
            }
            if (mode == "matrice") view.setLayerPaint(Paint().apply { colorFilter = ColorMatrixColorFilter(CameraFilter(Mood.CINEMA).matrix()) })
            if (live != null && Build.VERSION.SDK_INT >= 31) view.setRenderEffect(live)
            activity.setContentView(view, ViewGroup.LayoutParams(-1, -1))
        }
        assertTrue("la vista", ready.await(20, TimeUnit.SECONDS))
        val pass = if (mode == "opengl") GlPass(texture!!, view.width, view.height) else null
        val broken = AtomicInteger()
        val camera = FrameCamera(Reserved(activity), manager, { _, _, _ -> }, { broken.incrementAndGet() })
        try {
            camera.open(lens, pass?.input ?: texture!!)
            val end = SystemClock.elapsedRealtime() + 20_000
            while (shown.get() < 5 && SystemClock.elapsedRealtime() < end) SystemClock.sleep(20)
            assertTrue("$mode: nessun fotogramma", shown.get() >= 5 && broken.get() == 0)
            SystemClock.sleep(1000)
            val before = heat()
            val from = shown.get()
            activity.window.addOnFrameMetricsAvailableListener(listener, Handler(metrics.looper))
            val start = SystemClock.elapsedRealtime()
            SystemClock.sleep(seconds * 1000L)
            val fps = (shown.get() - from) * 1000.0 / (SystemClock.elapsedRealtime() - start)
            activity.window.removeOnFrameMetricsAvailableListener(listener)
            val room = if (Build.VERSION.SDK_INT >= 30) app.getSystemService(PowerManager::class.java).getThermalHeadroom(0) else Float.NaN
            Log.i("FilterSpeed", "%-8s %.1f fotogrammi/s; GPU mediana %.1f ms, 95%% %.1f; fotogramma intero mediana %.1f ms, 95%% %.1f; passaggio %.1f ms; batteria %.1f → %.1f °C, calore %.2f".format(
                mode, fps, gpu.toList().at(.5), gpu.toList().at(.95), total.toList().at(.5), total.toList().at(.95), pass?.times?.toList()?.at(.5) ?: 0.0, before, heat(), room))
            if (view.width > 0) instrumentation.runOnMainSync {
                view.getBitmap(view.width / 4, view.height / 4)?.let { b -> File(app.filesDir, "filter-$mode.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
        } finally {
            camera.close()
            pass?.close()
        }
    }

    /** L'altra strada: la fotocamera scrive in una texture nostra, uno shader ci passa il cubo e il risultato va nella vista. */
    private class GlPass(private val out: SurfaceTexture, width: Int, height: Int) : AutoCloseable {
        private val thread = HandlerThread("passaggio").apply { start() }
        private val handler = Handler(thread.looper)
        val times: MutableList<Double> = Collections.synchronizedList(ArrayList())
        lateinit var input: SurfaceTexture
        private lateinit var egl: Egl
        private lateinit var program: Program

        /** Un fotogramma già in coda può arrivare dopo la chiusura. */
        private var open = true

        init {
            run {
                egl = Egl()
                out.setDefaultBufferSize(width, height)
                egl.show(out)
                program = Program(TEXT)
                val names = IntArray(2).also { GLES30.glGenTextures(2, it, 0) }
                val all = listOf(Graded(Filter(Mood.CINEMA)))
                val n = Grade.side(all)
                val cube = Grade.cube(all)
                val sheet = IntArray(n * 8 * n * ((n + 7) / 8))
                for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) cube[(b * n + g) * n + r].let { p ->
                    sheet[(b / 8 * n + g) * n * 8 + b % 8 * n + r] = (p and 0xff00ff00.toInt()) or (p and 255 shl 16) or (p shr 16 and 255)
                }
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, names[1])
                for (k in listOf(GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_TEXTURE_MAG_FILTER)) GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, k, GLES30.GL_LINEAR)
                GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, n * 8, n * ((n + 7) / 8), 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, IntBuffer.wrap(sheet))
                input = SurfaceTexture(names[0])
                input.setOnFrameAvailableListener(frame@{
                    if (!open) return@frame
                    val start = System.nanoTime()
                    input.updateTexImage()
                    GLES30.glViewport(0, 0, width, height)
                    program.use()
                    program.texture("uImage", 0, names[0], GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
                    program.texture("uCube", 1, names[1])
                    program.floats("uSize", width.toFloat(), height.toFloat())
                    program.draw()
                    GLES30.glFinish()
                    times += (System.nanoTime() - start) / 1e6
                    egl.swap()
                }, handler)
            }
        }

        private fun run(block: () -> Unit) {
            val done = CountDownLatch(1)
            var error: Throwable? = null
            handler.post { runCatching(block).onFailure { error = it }; done.countDown() }
            check(done.await(20, TimeUnit.SECONDS))
            error?.let { throw it }
        }

        override fun close() {
            run { open = false; input.setOnFrameAvailableListener(null); input.release(); egl.close() }
            thread.quitSafely()
        }
    }

    private companion object {
        const val TEXT = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uImage;
uniform sampler2D uCube;
uniform vec2 uSize;
out vec4 color;
void main() {
  vec3 c = clamp(texture(uImage, gl_FragCoord.xy / uSize).rgb, 0.0, 1.0);
  vec2 size = vec2(textureSize(uCube, 0));
  float n = size.x / 8.0;
  vec3 q = c * (n - 1.0);
  float low = min(floor(q.b), n - 2.0);
  vec3 near = texture(uCube, (vec2(mod(low, 8.0), floor(low / 8.0)) * n + q.rg + 0.5) / size).rgb;
  vec3 far = texture(uCube, (vec2(mod(low + 1.0, 8.0), floor((low + 1.0) / 8.0)) * n + q.rg + 0.5) / size).rgb;
  color = vec4(mix(near, far, q.b - low), 1.0);
}"""
    }
}
