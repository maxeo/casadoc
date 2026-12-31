package net.maxeo.casadoc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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

/**
 * «Copia», «Seleziona tutto» e «Leggi ad alta voce» accanto al testo scelto: sopra, o sotto le maniglie se sopra non c'è posto. Restano sempre fra [top] e [bottom],
 * lo spazio occupato dalle barre, anche quando il testo esce dallo schermo.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PickedMenu(text: PageText, picked: PickedText, spot: () -> PageSpot?, top: Dp, bottom: Dp, onCopy: () -> Unit, onPage: () -> Unit, onRead: (() -> Unit)?) {
    val areas = remember(text, picked) { text.areas(picked.from, picked.to) }
    if (areas.isEmpty()) return
    Surface(Modifier.layout { measurable, limits ->
        val menu = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
        layout(limits.maxWidth, limits.maxHeight) {
            val s = spot() ?: return@layout
            val edge = 8.dp.toPx()
            val first = top.toPx() + edge
            val last = (limits.maxHeight - bottom.toPx() - edge - menu.height).coerceAtLeast(first)
            val above = s.top + areas.minOf { it.top } * s.height - edge - menu.height
            val below = s.top + areas.maxOf { it.bottom } * s.height + 28.dp.toPx()
            val middle = s.left + (areas.minOf { it.left } + areas.maxOf { it.right }) / 2 * s.width
            val x = (middle - menu.width / 2).coerceIn(edge, (limits.maxWidth - menu.width - edge).coerceAtLeast(edge))
            menu.place(x.roundToInt(), (if (above >= first) above else below).coerceIn(first, last).roundToInt())
        }
    }, RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 6.dp) {
        // con le scritte grandi va a capo: nessuna voce resta nascosta
        FlowRow(Modifier.padding(horizontal = 6.dp)) {
            MenuText(R.string.common_copy, onCopy)
            MenuText(R.string.files_select_all, onPage)
            if (onRead != null) MenuText(R.string.viewer_read_aloud, onRead)
        }
    }
}

@Composable
private fun MenuText(label: Int, onClick: () -> Unit) = TextButton(onClick, Modifier.height(48.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
    Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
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
