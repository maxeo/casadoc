package net.maxeo.casadoc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.pdf.PageText
import kotlin.math.roundToInt

/** Il testo scelto col dito in una pagina di un PDF: i caratteri da [from] a [to] escluso. */
data class PickedText(val page: Int, val from: Int, val to: Int)

internal val PICKED = Color(0xFFA8D1FF)

/** Le due maniglie che allungano o accorciano [picked]; [spot] dice dov'è adesso la pagina, null se non si vede. */
@Composable
internal fun PdfHandles(text: PageText, picked: PickedText, spot: () -> PageSpot?, onChange: (PickedText) -> Unit) {
    Handle(text, picked, true, spot, onChange)
    Handle(text, picked, false, spot, onChange)
}

@Composable
private fun Handle(text: PageText, picked: PickedText, start: Boolean, spot: () -> PageSpot?, onChange: (PickedText) -> Unit) {
    val now by rememberUpdatedState(picked)
    val where by rememberUpdatedState(spot)
    val change by rememberUpdatedState(onChange)
    val color = MaterialTheme.colorScheme.primary
    val label = stringResource(if (start) R.string.pdf_selection_start else R.string.pdf_selection_end)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }

    /** Il bordo del testo a cui sta attaccata, sullo schermo; [middle]: a metà della riga invece che sotto. */
    fun edge(p: PickedText, middle: Boolean): Offset? {
        val s = where() ?: return null
        val a = text.edge(p.from, p.to, start) ?: return null
        return Offset(s.left + (if (start) a.left else a.right) * s.width, s.top + (if (middle) (a.top + a.bottom) / 2 else a.bottom) * s.height)
    }
    Canvas(Modifier.offset { edge(picked, false)?.let { IntOffset((it.x - 24.dp.toPx()).roundToInt(), it.y.roundToInt()) } ?: IntOffset(-10_000, 0) }
        .size(48.dp).semantics { contentDescription = label }.onGloballyPositioned { place[0] = it }.pointerInput(text, start) {
            // la maniglia si muove col testo scelto: il dito si misura sullo schermo, non su di lei
            fun onScreen(at: Offset) = place[0]?.takeIf { it.isAttached }?.localToRoot(at)
            var grip: Offset? = null
            detectDragGestures({ at -> grip = onScreen(at)?.let { f -> edge(now, true)?.minus(f) } }) { c, _ ->
                c.consume()
                val at = onScreen(c.position)?.plus(grip ?: return@detectDragGestures) ?: return@detectDragGestures
                val s = where() ?: return@detectDragGestures
                val i = text.boundary((at.x - s.left) / s.width, (at.y - s.top) / s.height, s.height / s.width) ?: return@detectDragGestures
                val p = now
                val next = if (start) p.copy(from = minOf(i, p.to - 1)) else p.copy(to = maxOf(i, p.from + 1))
                if (next != p && text.text.substring(next.from, next.to).isNotBlank()) change(next)
            }
        }) {
        val r = 10.dp.toPx()
        val x = size.width / 2
        drawCircle(color, r, Offset(if (start) x - r else x + r, r))
        drawRect(color, Offset(if (start) x - r else x, 0f), Size(r, r))
    }
}
