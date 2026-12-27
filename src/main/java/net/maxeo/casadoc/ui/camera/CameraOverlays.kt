package net.maxeo.casadoc.ui.camera

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.LevelReader
import net.maxeo.casadoc.camera.Tilt
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Icons
import kotlin.math.abs
import kotlin.math.roundToInt

internal val Sun = Icons.stroke("Sun", "M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 3v2M12 19v2M3 12h2M19 12h2M5.600 5.600 7 7M17 17l1.400 1.400M18.400 5.600 17 7M7 17l-1.400 1.400")
private val Straight = Color(0xFF6DE789)

internal fun SensorManager.levelSensor(): Sensor? = getDefaultSensor(Sensor.TYPE_GRAVITY) ?: getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

/** «+0,7»: quanto si schiarisce, in diaframmi. */
internal fun stops(value: Float) = (if (value > 0) "+" else "") + Formats.number(value.toDouble(), 1)

/** Le linee dei terzi. */
@Composable
internal fun BoxScope.Thirds() = Canvas(Modifier.matchParentSize()) {
    val line = Color.White.copy(alpha = .55f)
    for (i in 1..2) {
        val x = size.width * i / 3
        val y = size.height * i / 3
        drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    }
}

/** La linea dell'orizzonte vero, fra due tacche ferme: quando il telefono è dritto si uniscono e diventano verdi. */
@Composable
internal fun BoxScope.LevelLine() {
    val context = LocalContext.current
    var tilt by remember { mutableStateOf<Tilt?>(null) }
    LifecycleResumeEffect(context) {
        val manager = context.getSystemService(SensorManager::class.java)
        val reader = LevelReader()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) { tilt = reader.read(event.values[0], event.values[1]) }
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.levelSensor()?.let { manager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
        onPauseOrDispose { manager.unregisterListener(listener) }
    }
    val now = tilt ?: return
    val words = if (now.straight) stringResource(R.string.cam_level_straight) else stringResource(R.string.cam_level_tilted, abs(now.degrees).roundToInt().coerceAtLeast(1))
    Canvas(Modifier.matchParentSize().semantics { contentDescription = words }) {
        val color = if (now.straight) Straight else Color.White
        val half = minOf(size.width, size.height) * .16f
        val gap = 10.dp.toPx()
        val tick = 18.dp.toPx()
        fun line(from: Float, to: Float) {
            // un filo scuro sotto: si vede anche sul cielo
            drawLine(Color.Black.copy(alpha = .4f), Offset(center.x + from, center.y), Offset(center.x + to, center.y), 4.dp.toPx(), StrokeCap.Round)
            drawLine(color, Offset(center.x + from, center.y), Offset(center.x + to, center.y), 2.dp.toPx(), StrokeCap.Round)
        }
        rotate(if (now.straight) 0f else now.degrees) { line(-half, half) }
        line(-half - gap - tick, -half - gap)
        line(half + gap, half + gap + tick)
    }
}

/** Il cursore col sole accanto al cerchio del fuoco: in su schiarisce, in giù scurisce. */
@Composable
internal fun ExposureSlider(c: CameraController, modifier: Modifier) {
    val range = c.exposureRange
    val current by rememberUpdatedState(c)
    val name = stringResource(R.string.video_brightness)
    val words = stops(c.exposureStops)
    val painter = rememberVectorPainter(Sun)
    Canvas(modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var value = current.exposure.toFloat()
            verticalDrag(down.id) { change ->
                val steps = current.exposureRange
                value = (value - change.positionChange().y / (size.height - 24.dp.toPx()) * (steps.last - steps.first)).coerceIn(steps.first.toFloat(), steps.last.toFloat())
                change.consume()
                current.expose(value.roundToInt())
            }
        }
    }.clearAndSetSemantics {
        contentDescription = name
        stateDescription = words
        progressBarRangeInfo = ProgressBarRangeInfo(c.exposure.toFloat(), range.first.toFloat()..range.last.toFloat(), (range.last - range.first - 1).coerceAtLeast(0))
        setProgress { c.expose(it.roundToInt()); true }
    }) {
        val sun = 24.dp.toPx()
        val part = 1f - (c.exposure - range.first).toFloat() / (range.last - range.first)
        val y = sun / 2 + (size.height - sun) * part
        val line = Glow.copy(alpha = .8f)
        if (y > sun * .7f) drawLine(line, Offset(center.x, 0f), Offset(center.x, y - sun * .7f), 2.dp.toPx(), StrokeCap.Round)
        if (y < size.height - sun * .7f) drawLine(line, Offset(center.x, y + sun * .7f), Offset(center.x, size.height), 2.dp.toPx(), StrokeCap.Round)
        translate(center.x - sun / 2, y - sun / 2) { with(painter) { draw(Size(sun, sun), colorFilter = ColorFilter.tint(Glow)) } }
    }
}
