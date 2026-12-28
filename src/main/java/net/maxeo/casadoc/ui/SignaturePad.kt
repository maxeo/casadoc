package net.maxeo.casadoc.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.Content
import net.maxeo.casadoc.pdf.PdfEditing
import net.maxeo.casadoc.pdf.Signature
import net.maxeo.casadoc.pdf.Spot

val INK = Color(PdfEditing.INK[0], PdfEditing.INK[1], PdfEditing.INK[2])

private val strokesSaver = listSaver<List<List<Spot>>, FloatArray>(
    save = { all -> all.map { s -> FloatArray(s.size * 2) { if (it % 2 == 0) s[it / 2].x else s[it / 2].y } } },
    restore = { all -> all.map { a -> List(a.size / 2) { Spot(a[it * 2], a[it * 2 + 1]) } } },
)

/** Dove si firma col dito, a tutto schermo e di traverso. [before] sono i tratti già fatti, da ritoccare; la firma non si conserva
 *  da una volta all'altra. */
@Composable
fun SignaturePad(before: List<List<Spot>>, onClose: () -> Unit, onDone: (Content.Ink) -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    val pen = with(LocalDensity.current) { 4.dp.toPx() }
    LightSystemIcons(false)
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { Pad(before, pen, onClose) { onDone(Content.Ink(it, Signature.of(it, pen))) } }
}

@Composable
private fun ColumnScope.Pad(before: List<List<Spot>>, pen: Float, onClose: () -> Unit, onDone: (List<List<Spot>>) -> Unit) {
    var strokes by rememberSaveable(stateSaver = strokesSaver) { mutableStateOf(before) }
    var current by remember { mutableStateOf<List<Spot>>(emptyList()) }
    SidewaysScreen()
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconAction(Icons.Back, stringResource(R.string.document_signature_back), onClick = onClose)
        Text(stringResource(R.string.document_signature_hint), Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        IconAction(Icons.Undo, stringResource(R.string.document_signature_undo), enabled = strokes.isNotEmpty()) { strokes = strokes.dropLast(1) }
        TextButton({ strokes = emptyList() }, Modifier.heightIn(min = 48.dp), enabled = strokes.isNotEmpty()) { Text(stringResource(R.string.document_signature_clear)) }
        Button({ onDone(strokes) }, Modifier.heightIn(min = 48.dp), enabled = strokes.isNotEmpty()) { Text(stringResource(R.string.common_done), style = MaterialTheme.typography.titleMedium) }
    }
    Box(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
        Surface(Modifier.fillMaxSize(), MaterialTheme.shapes.medium, Color.White) {
            Canvas(Modifier.fillMaxSize().clipToBounds().border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium)
                .semantics { contentDescription = tr(R.string.document_signature_box) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        current = listOf(Spot(down.position.x, down.position.y))
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            current = current + change.historical.map { Spot(it.position.x, it.position.y) } + Spot(change.position.x, change.position.y)
                            change.consume()
                            if (!change.pressed) break
                        }
                        strokes = strokes + listOf(current)
                        current = emptyList()
                    }
                }) {
                val line = size.height * 0.72f
                drawLine(Color(0xFFB9C4BF), Offset(24.dp.toPx(), line), Offset(size.width - 24.dp.toPx(), line), 1.dp.toPx())
                for (s in strokes + listOf(current)) inkStroke(s.map { Offset(it.x, it.y) }, pen)
            }
        }
    }
}

/** Finché c'è, lo schermo sta di traverso, anche se la rotazione è bloccata; poi torna com'era. */
@Composable
private fun SidewaysScreen() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val activity = view.context as? Activity ?: return@DisposableEffect onDispose { }
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { activity.requestedOrientation = before }
    }
}

// la stessa curva che finisce nel PDF (PdfEditing)
fun DrawScope.inkStroke(p: List<Offset>, width: Float) {
    if (p.isEmpty()) return
    if (p.size == 1) return drawCircle(INK, width / 2, p[0])
    val path = Path().apply {
        moveTo(p[0].x, p[0].y)
        for (i in 1 until p.size - 1) quadraticTo(p[i].x, p[i].y, (p[i].x + p[i + 1].x) / 2, (p[i].y + p[i + 1].y) / 2)
        lineTo(p.last().x, p.last().y)
    }
    drawPath(path, INK, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
