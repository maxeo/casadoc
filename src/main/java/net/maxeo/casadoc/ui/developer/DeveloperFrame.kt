package net.maxeo.casadoc.ui.developer

import android.content.ComponentCallbacks2
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.developer.DeveloperTool
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.developer.FrameRate
import net.maxeo.casadoc.developer.PreviewData
import net.maxeo.casadoc.developer.PreviewReading
import kotlin.math.roundToInt

/** Intorno a tutta l'app: il contatore, e la striscia che ricorda le simulazioni accese. Spenti non fanno niente. */
@Composable
fun Reserved.DeveloperFrame(content: @Composable () -> Unit) {
    val active = DeveloperTools.active
    val simulated = DeveloperItem.entries.filter { it.tool?.simulated == true && it.tool in active }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // sotto c'è la striscia: la barra del telefono la lascia libera lei
            Box(Modifier.weight(1f).fillMaxWidth().then(if (simulated.isEmpty()) Modifier else Modifier.consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) { content() }
            if (simulated.isNotEmpty()) {
                val names = simulated.map { stringResource(it.title) }.joinToString(" · ")
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).windowInsetsPadding(WindowInsets.navigationBars).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.dev_simulating, names), Modifier.weight(1f).padding(vertical = 4.dp),
                        MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.labelMedium)
                    // da qui, perché con lo spazio esaurito da un documento non salvato non si esce
                    TextButton({ simulated.forEach { DeveloperTools.set(it.tool!!, false) } }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) {
                        Text(stringResource(R.string.dev_turn_off))
                    }
                }
            }
        }
        if (DeveloperTool.COUNTER in active) Counter()
    }
    if (DeveloperTool.LOW_MEMORY in active) Trimming()
}

/** Ripete l'avviso di Android: chi lo ascolta (WebView, Compose, i lettori) lascia andare quello che può. */
@Composable
private fun Reserved.Trimming() {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(activity) {
        while (true) {
            activity.application.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            activity.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            delay(10_000)
        }
    }
}

private class CounterReading(val fps: Int, val late: Int, val memory: Int)

@Composable
private fun Reserved.Counter() {
    val window = LocalActivity.current?.window ?: return
    val frames = remember { FrameRate() }
    var reading by remember { mutableStateOf(CounterReading(0, 0, 0)) }
    DisposableEffect(window) {
        val thread = HandlerThread("CasaDoc-frames").apply { start() }
        @Suppress("DEPRECATION")
        val budget = (1_000_000_000L / (window.windowManager.defaultDisplay.refreshRate.takeIf { it > 1 } ?: 60f)).toLong()
        val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            val took = m.getMetric(FrameMetrics.TOTAL_DURATION)
            val limit = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE).takeIf { it > 0 } ?: budget else budget
            frames.add(System.nanoTime(), took > limit)
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
        onDispose {
            window.removeOnFrameMetricsAvailableListener(listener)
            thread.quitSafely()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val (fps, late) = frames.read(System.nanoTime())
            val heap = Runtime.getRuntime().run { totalMemory() - freeMemory() } + Debug.getNativeHeapAllocatedSize()
            // a schermo fermo l'unico fotogramma è quello di questo riquadro
            reading = CounterReading(if (fps <= 2) 0 else fps, late, (heap shr 20).toInt())
            delay(1000)
        }
    }
    // la posizione è una frazione dello spazio libero: girando il telefono il riquadro resta dentro
    var x by rememberSaveable { mutableFloatStateOf(1f) }
    var y by rememberSaveable { mutableFloatStateOf(.12f) }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        var size by remember { mutableStateOf(IntSize.Zero) }
        val freeX = (constraints.maxWidth - size.width).coerceAtLeast(1)
        val freeY = (constraints.maxHeight - size.height).coerceAtLeast(1)
        val text = stringResource(R.string.dev_fps, reading.fps) + "\n" + stringResource(R.string.dev_late, reading.late) + "\n" + stringResource(R.string.dev_memory, reading.memory)
        val name = stringResource(R.string.dev_counter)
        Text(text, Modifier.offset { IntOffset((x * freeX).roundToInt(), (y * freeY).roundToInt()) }.onSizeChanged { size = it }
            .pointerInput(freeX, freeY) {
                detectDragGestures { change, by ->
                    change.consume()
                    x = (x + by.x / freeX).coerceIn(0f, 1f)
                    y = (y + by.y / freeY).coerceIn(0f, 1f)
                }
            }.background(Color.Black.copy(alpha = .72f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 6.dp).widthIn(max = 220.dp)
            .clearAndSetSemantics { contentDescription = "$name: $text" }, Color.White, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
    }
}

/** La riga sopra l'anteprima dell'editor video, se accesa. */
@Composable
fun Reserved.PreviewDataLine() {
    if (!DeveloperTools.on(DeveloperTool.PREVIEW_DATA)) return
    var reading by remember { mutableStateOf<PreviewReading?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            reading = PreviewData.read()
            delay(500)
        }
    }
    val r = reading ?: return
    Text(listOf(if (r.width > 0) "${r.width}×${r.height}" else "–", stringResource(R.string.dev_fps, r.fps), stringResource(R.string.dev_lost, r.lost)).joinToString(" · "),
        Modifier.fillMaxWidth().background(Color.Black).padding(horizontal = 8.dp, vertical = 2.dp), Color.White, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
}
