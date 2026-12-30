package net.maxeo.casadoc.ui.camera

import android.graphics.RenderEffect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.camera.CameraFilter
import net.maxeo.casadoc.retouch.Mood

/** Se questo telefono regge lo shader: quando non ce la fa, fino alla chiusura dell'app dal vivo si vedono i colori più vicini di una matrice. */
internal object LiveSpeed {
    var slow by mutableStateOf(false)

    /** Oltre questi millisecondi della scheda grafica per fotogramma, per metà dei fotogrammi, i 30 al secondo non ci stanno. */
    @Volatile var limit = 28.0
    private const val FRAMES = 60

    /** Quanti fotogrammi non si contano: aprendo la striscia o cambiando filtro c'è altro lavoro. */
    private const val SKIPPED = 30

    @RequiresApi(31)
    class Watch(private val window: Window) : Window.OnFrameMetricsAvailableListener, AutoCloseable {
        private val thread = HandlerThread("filtro-tempi").apply { start() }
        private val times = ArrayList<Double>()
        private var seen = 0

        init {
            window.addOnFrameMetricsAvailableListener(this, Handler(thread.looper))
        }

        override fun onFrameMetricsAvailable(window: Window, metrics: FrameMetrics, dropped: Int) {
            val ms = metrics.getMetric(FrameMetrics.GPU_DURATION) / 1e6
            // certi telefoni non lo misurano
            if (++seen <= SKIPPED || ms <= 0 || ms > 2000) return
            times += ms
            if (times.size < FRAMES) return
            if (times.sorted()[FRAMES / 2] > limit) slow = true
            times.clear()
        }

        override fun close() {
            runCatching { window.removeOnFrameMetricsAvailableListener(this) }
            thread.quitSafely()
        }
    }
}

/** [filter] fatto dallo shader; null finché non è pronto, dove Android non lo sa fare e per gli effetti che sono già una matrice. */
@Composable
internal fun liveFilter(filter: CameraFilter?): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    val mood = filter?.takeIf { it.visible && !LiveSpeed.slow }?.mood
    val made by produceState<Pair<Mood, LiveShader>?>(null, mood) {
        value = mood?.let { m -> withContext(Dispatchers.Default) { runCatching { m to LiveShader(m) }.getOrNull() } }
    }
    // appena cambiato, quello di prima non vale più
    val shader = made?.takeIf { it.first == mood }?.second
    val window = LocalActivity.current?.window
    DisposableEffect(window, shader != null) {
        val watch = if (window != null && shader != null) LiveSpeed.Watch(window) else null
        onDispose { watch?.close() }
    }
    val strength = filter?.strength ?: 0f
    return remember(shader, strength) { shader?.effect(strength) }
}
