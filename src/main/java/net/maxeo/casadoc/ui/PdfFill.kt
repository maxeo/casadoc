package net.maxeo.casadoc.ui

import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.Content
import net.maxeo.casadoc.pdf.FieldKind
import net.maxeo.casadoc.pdf.FormBox
import net.maxeo.casadoc.pdf.FormField
import net.maxeo.casadoc.pdf.Mark
import net.maxeo.casadoc.pdf.PdfForm

/** Quello che si è compilato nel modulo dell'allegato [item] e non è ancora salvato. */
class PdfFill(val item: String) {
    val values = mutableStateMapOf<String, String>()
    val signatures = mutableStateMapOf<String, Content.Ink>()
    /** Se la copia non si potrà più compilare: si chiede salvando. */
    var flat = false
    val changed get() = values.isNotEmpty() || signatures.isNotEmpty()

    // quelli scritti a mano: uno spazio in fondo, intanto che si scrive, ci può stare
    private val written = HashSet<String>()

    /** Quello che va nella copia. */
    fun finished(): Map<String, String> = values.mapValues { (name, value) -> if (name in written) value.trim() else value }

    fun write(field: FormField, value: String) {
        written += field.name
        set(field, value)
    }

    fun valueOf(field: FormField) = values[field.name] ?: field.value

    fun set(field: FormField, value: String) {
        if (value == field.value) values.remove(field.name) else values[field.name] = value
    }
}

/** Salvando un modulo: se i campi restano da compilare o, con true a [onSave], diventano parte della pagina. */
@Composable
fun SaveFormDialog(onDismiss: () -> Unit, onSave: (Boolean) -> Unit) = ConfirmDialog(stringResource(R.string.pdf_save_form_title), stringResource(R.string.pdf_save_form_text),
    stringResource(R.string.pdf_save_form_final), danger = false, onDismiss, stringResource(R.string.pdf_save_form_open) to { onSave(false) }) { onSave(true) }

@Composable
fun ChoiceDialog(title: String, options: List<Pair<String, String>>, chosen: String, onDismiss: () -> Unit, onPick: (String) -> Unit) = AlertDialog(onDismiss,
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
    text = {
        LazyColumn {
            items(options) { (value, label) ->
                Row(Modifier.fillMaxWidth().clickable { onPick(value) }.heightIn(min = 52.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    RadioButton(value == chosen, null)
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    })

/** Sulla pagina [page], grande [size]: i riquadri da compilare, se [boxes], e quello che si è già scritto. Il campo [now], che si sta compilando, è acceso. */
fun DrawScope.drawForm(form: PdfForm, page: Int, fill: PdfFill?, boxes: Boolean, size: Size, now: FormField? = null) {
    for (box in form.boxes) if (box.page == page) {
        val at = Offset(box.area.left * size.width, box.area.top * size.height)
        val area = Size((box.area.right - box.area.left) * size.width, (box.area.bottom - box.area.top) * size.height)
        val value = fill?.values?.get(box.field.name)
        val signature = fill?.signatures?.get(box.field.name)
        // un valore nuovo copre quello stampato sulla pagina
        if (value != null || signature?.signature != null && box.field.ink != null) drawRect(Color.White, at, area)
        if (boxes) {
            drawRect(Color(0xFFD6E6FF), at, area, blendMode = BlendMode.Multiply)
            drawRect(Color(0xFF7FA6E0), at, area, style = Stroke(0.7.dp.toPx()))
        }
        if (box.field === now) {
            val line = 2.5.dp.toPx()
            drawRect(Color(0xFF0B6B88), at - Offset(line / 2, line / 2), Size(area.width + line, area.height + line), style = Stroke(line))
        }
        when {
            signature?.signature != null -> {
                val a = box.area.fit(signature.signature.aspect, size.width / size.height)
                drawMark(Mark(0, page, a.left, a.top, a.right - a.left, a.bottom - a.top, signature), size)
            }
            box.field.kind == FieldKind.SIGNATURE -> if (boxes && box.field.ink == null) write(tr(R.string.pdf_signature), at, area, size, Color(0xFF3B6FB6), false)
            value == null -> Unit
            box.field.kind == FieldKind.CHECK || box.field.kind == FieldKind.RADIO -> if (value == box.option) drawMark(square(box, page, size), size)
            else -> write(if (box.field.kind == FieldKind.CHOICE) box.field.options.firstOrNull { it.first == value }?.second ?: value else value, at, area, size, Color.Black, box.field.multiline)
        }
    }
}

private fun square(box: FormBox, page: Int, size: Size) = box.area.fit(1f, size.width / size.height).let {
    Mark(0, page, it.left, it.top, it.right - it.left, it.bottom - it.top, Content.Check(false))
}

private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)

private fun DrawScope.write(text: String, at: Offset, area: Size, page: Size, color: Color, multiline: Boolean) {
    // al più 12 punti su un foglio A4, come fanno i moduli
    paint.textSize = minOf(maxOf(page.width, page.height) * 12 / 842, if (multiline) Float.MAX_VALUE else area.height * 0.72f)
    paint.color = android.graphics.Color.argb(255, (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
    val margin = paint.textSize * 0.2f
    clipRect(at.x, at.y, at.x + area.width, at.y + area.height) {
        val canvas = drawContext.canvas.nativeCanvas
        if (!multiline) canvas.drawText(text, at.x + margin, at.y + area.height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
        else {
            canvas.save()
            canvas.translate(at.x + margin, at.y + margin)
            StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, (area.width - 2 * margin).toInt())).setAlignment(Layout.Alignment.ALIGN_NORMAL).build().draw(canvas)
            canvas.restore()
        }
    }
}
