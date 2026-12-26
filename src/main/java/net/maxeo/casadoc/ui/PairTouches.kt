package net.maxeo.casadoc.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairStep
import net.maxeo.casadoc.video.PairTarget

/** [press] dice che cosa si tiene premuto, e null quando si lascia; [fingers] se si sta sistemando l'immagine. */
@Composable
internal fun Modifier.pairTouches(
    viewport: PairRect = PairRect.FULL,
    hit: (PairPoint, reach: Float) -> PairTarget?,
    tap: (PairTarget, PairPoint) -> Unit = { _, _ -> },
    drag: (PairTarget, PairStep) -> Unit,
    press: (PairTarget?) -> Unit = {},
    fingers: (Boolean) -> Unit = {},
    finish: (Boolean) -> Unit = {},
): Modifier {
    val hitNow by rememberUpdatedState(hit)
    val tapNow by rememberUpdatedState(tap)
    val dragNow by rememberUpdatedState(drag)
    val pressNow by rememberUpdatedState(press)
    val fingersNow by rememberUpdatedState(fingers)
    val finishNow by rememberUpdatedState(finish)
    return pointerInput(viewport) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = size.width * viewport.width
                val height = size.height * viewport.height
                if (width <= 0 || height <= 0) return@awaitEachGesture
                fun source(p: Offset) = PairPoint((p.x - size.width * viewport.left) / width, (p.y - size.height * viewport.top) / height)
                val point = source(down.position)
                val target = hitNow(point, 24.dp.toPx() / height) ?: return@awaitEachGesture
                var blocked = down.isConsumed
                var moved = false
                var multiple = false
                var changing = false
                var released = false
                if (!blocked) pressNow(target)
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) {
                            released = true
                            val up = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                            if (!blocked && !moved && !multiple && up?.isConsumed == false) {
                                up.consume()
                                tapNow(target, point)
                            }
                            break
                        }
                        if (pressed >= 2) {
                            if (!multiple) {
                                multiple = true
                                fingersNow(true)
                            }
                            val delta = event.calculatePan()
                            val zoom = event.calculateZoom()
                            val turn = event.calculateRotation()
                            if (delta != Offset.Zero || zoom != 1f || turn != 0f) {
                                changing = true
                                dragNow(target, PairStep(delta.x / width, delta.y / height, zoom, true, turn, source(event.calculateCentroid())))
                            }
                            event.changes.forEach { it.consume() }
                        } else if (!multiple) {
                            val current = event.changes.firstOrNull { it.id == down.id }
                            val distance = current?.let { it.position - down.position } ?: Offset.Zero
                            if (!moved && distance.getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                if (!blocked && target == PairTarget.Line) fingersNow(true)
                            }
                            if (!blocked && moved && target !is PairTarget.Shot && current != null) {
                                val delta = current.position - current.previousPosition
                                changing = true
                                dragNow(target, PairStep(delta.x / width, delta.y / height, at = source(current.position)))
                                current.consume()
                            } else {
                                val main = awaitPointerEvent(PointerEventPass.Main)
                                blocked = blocked || main.changes.any { it.id == down.id && it.isConsumed }
                            }
                        } else {
                            // alzato un dito, la linea continua a seguire l'altro
                            val current = event.changes.first { it.pressed }
                            val delta = current.position - current.previousPosition
                            if (target == PairTarget.Line && delta != Offset.Zero) {
                                dragNow(target, PairStep(delta.x / width, delta.y / height, at = source(current.position)))
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (true)
                } finally {
                    pressNow(null)
                    fingersNow(false)
                    if (changing) finishNow(released)
                }
            }
        } finally {
            fingersNow(false)
        }
    }
}
