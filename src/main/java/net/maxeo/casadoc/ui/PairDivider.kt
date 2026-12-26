package net.maxeo.casadoc.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLook

/** La linea fra le due metà: una maniglia al centro e, finché si tiene premuta, la linea illuminata. Nel video non c'è. */
@Composable
internal fun PairDivider(geometry: PairGeometry, look: PairLook, held: Boolean, modifier: Modifier = Modifier) {
    val glow by animateFloatAsState(if (held) 1f else 0f, label = "line")
    Canvas(modifier.fillMaxSize()) {
        val (a, b) = geometry.line(look).ends() ?: return@Canvas
        val from = Offset(a.x * size.width, a.y * size.height)
        val to = Offset(b.x * size.width, b.y * size.height)
        if (glow > 0) {
            drawLine(Color.White.copy(alpha = .16f * glow), from, to, 18.dp.toPx())
            drawLine(Color.White.copy(alpha = .28f * glow), from, to, 8.dp.toPx())
            drawLine(Color.White.copy(alpha = .95f * glow), from, to, 2.dp.toPx())
        }
        val center = (from + to) / 2f
        val length = (to - from).getDistance()
        if (length <= 0) return@Canvas
        val half = (to - from) / length * minOf(length / 2, 18.dp.toPx())
        drawLine(Color.Black.copy(alpha = .35f), center - half, center + half, 7.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White.copy(alpha = .75f + .25f * glow), center - half, center + half, 4.dp.toPx(), StrokeCap.Round)
    }
}
