package net.maxeo.casadoc.ui.photoedit

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** Quello che il dito copre, due volte più grande e in un angolo; [radius] è quello del pennello. */
@Composable
internal fun BoxScope.Loupe(view: SurfaceView?, finger: Offset, radius: Float) {
    val density = LocalDensity.current
    val side = with(density) { 60.dp.roundToPx() }
    val image = remember(side) { Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888) }
    var turn by remember { mutableIntStateOf(0) }
    // dove cade il dito dentro il pezzo copiato: ai bordi non sta più in mezzo
    var spot by remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    val now by rememberUpdatedState(finger)
    LaunchedEffect(view, side) {
        val hand = Handler(Looper.getMainLooper())
        while (view != null) {
            withFrameNanos { }
            if (view.width < side || view.height < side || !view.holder.surface.isValid) continue
            val at = now
            val left = (at.x - side / 2f).roundToInt().coerceIn(0, view.width - side)
            val top = (at.y - side / 2f).roundToInt().coerceIn(0, view.height - side)
            val done = suspendCancellableCoroutine { c ->
                try {
                    PixelCopy.request(view, Rect(left, top, left + side, top + side), image, { if (c.isActive) c.resume(it) }, hand)
                } catch (e: IllegalArgumentException) {
                    // lo schermo se n'è appena andato
                    if (c.isActive) c.resume(PixelCopy.ERROR_SOURCE_INVALID)
                }
            }
            if (done == PixelCopy.SUCCESS) {
                spot = Offset(at.x - left, at.y - top)
                turn++
            }
        }
    }
    if (turn == 0) return
    val near = with(density) { 180.dp.toPx() }
    Canvas(Modifier.align(if (finger.x < near && finger.y < near) Alignment.TopEnd else Alignment.TopStart).padding(12.dp).size(120.dp).clip(CircleShape).border(2.dp, Color.White, CircleShape)) {
        turn.let { drawRect(Color.Black) }
        drawImage(image.asImageBitmap(), IntOffset.Zero, IntSize(side, side), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()))
        val k = size.width / side
        drawCircle(Color.Black.copy(alpha = 0.6f), radius * k, spot * k, style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, radius * k, spot * k, style = Stroke(1.5.dp.toPx()))
    }
}
