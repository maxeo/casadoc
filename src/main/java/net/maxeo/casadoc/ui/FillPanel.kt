package net.maxeo.casadoc.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.FieldKind
import net.maxeo.casadoc.pdf.FieldNames
import net.maxeo.casadoc.pdf.FormField
import net.maxeo.casadoc.pdf.FormNames
import net.maxeo.casadoc.pdf.FormStep
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.TextShape
import java.time.LocalDate

/** Che cosa si può fare dal riquadro in basso di un modulo; [write] è per quello che si scrive a mano, [set] per una scelta. */
class FillActions(val write: (FormField, String) -> Unit, val set: (FormField, String) -> Unit, val sign: () -> Unit, val go: (Int) -> Unit, val close: () -> Unit)

/** La data più lunga, «27.12.2026»: in un campo più corto non ci sta. */
private const val DATE_LENGTH = 10

/**
 * Il campo [at] di [steps], da compilare sotto il foglio, che resta in vista; [names] arriva dopo, letto dal testo delle pagine. Con [low] c'è
 * poco posto, per la tastiera o perché il telefono è di traverso, e per scrivere basta una riga. [asked] cresce quando si vuole la tastiera.
 */
@Composable
fun FillPanel(steps: List<FormStep>, at: Int, names: FormNames?, fill: PdfFill?, low: Boolean, asked: Int, actions: FillActions) {
    val step = steps[at]
    val field = step.field
    val value = fill?.valueOf(field) ?: field.value
    val known = names?.fields?.get(field.name)
    val title = known ?: if (field.kind == FieldKind.SIGNATURE) stringResource(R.string.pdf_signature) else stringResource(R.string.pdf_field_of, at + 1, steps.size)
    val last = at == steps.lastIndex
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp), MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = if (low) 6.dp else 12.dp)) {
                val slim = low && field.kind == FieldKind.TEXT
                if (!slim) Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).semantics(mergeDescendants = true) {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        // «Campo 2 di 6» lo dice già
                        if (known != null || field.kind == FieldKind.SIGNATURE) Text(stringResource(R.string.common_position, at + 1, steps.size), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    IconAction(Icons.Close, stringResource(R.string.pdf_fields_close), onClick = actions.close)
                }
                when (field.kind) {
                    // sempre la stessa casella, da un campo all'altro: la tastiera non si chiude e si riapre
                    FieldKind.TEXT -> Writing(field, value, title, slim, last, asked, field.date || names != null && (if (known == null) !field.multiline else FieldNames.isDate(known)), actions, { actions.go(at + 1) }) { ends ->
                        Moves(at, last, slim, ends, actions)
                    }
                    FieldKind.CHOICE -> Options(field.options, value, low, false) { actions.set(field, it) }
                    FieldKind.SIGNATURE -> Button(actions.sign, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(if (fill?.signatures?.get(field.name)?.signature == null && field.ink == null) R.string.pdf_sign_with_finger else R.string.pdf_sign_again)) }
                    else -> if (step.isChoice) Options(step.boxes.distinctBy { it.option }.mapIndexed { i, b -> b.option to (names?.options?.get(b) ?: stringResource(R.string.pdf_choice_of, i + 1)) }, value, low, field.kind == FieldKind.CHECK) { actions.set(field, it) }
                    else {
                        val on = step.box.option
                        Row(Modifier.fillMaxWidth().toggleable(value == on, role = Role.Checkbox) { actions.set(field, if (it) on else PdfForm.OFF) }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Checkbox(value == on, null)
                            Text(stringResource(R.string.pdf_make_check), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                if (field.kind != FieldKind.TEXT) Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (last) Text(stringResource(if (steps.any { it.missing(fill?.valueOf(it.field) ?: it.field.value) }) R.string.pdf_fields_missing else R.string.pdf_fields_done),
                        Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    else Spacer(Modifier.weight(1f))
                    Moves(at, last, false, field.kind != FieldKind.SIGNATURE, actions)
                }
            }
        }
    }
}

/** Al campo di prima e al seguente; all'ultimo, se [ends], si chiude. */
@Composable
private fun RowScope.Moves(at: Int, last: Boolean, slim: Boolean, ends: Boolean, actions: FillActions) {
    IconAction(Icons.Back, stringResource(R.string.pdf_field_previous), enabled = at > 0) { actions.go(at - 1) }
    when {
        !last && slim -> IconAction(Icons.Right, stringResource(R.string.pdf_field_next)) { actions.go(at + 1) }
        !last -> Button({ actions.go(at + 1) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.pdf_field_next), maxLines = 1) }
        ends && slim -> IconAction(Icons.Check, stringResource(R.string.common_done), onClick = actions.close)
        ends -> Button(actions.close, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_done), maxLines = 1) }
    }
}

/** Dove si scrive: quello che si batte è già sul foglio. Un segno che nemmeno il telefono sa disegnare si rifiuta con un avviso. */
@Composable
private fun Writing(field: FormField, value: String, title: String, slim: Boolean, last: Boolean, asked: Int, today: Boolean, actions: FillActions, onNext: () -> Unit, moves: @Composable RowScope.(Boolean) -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var text by rememberSaveable(field.name, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val most = field.maxLength
    LaunchedEffect(field.name, asked) {
        focus.requestFocus()
        keyboard?.show()
    }
    fun change(next: TextFieldValue) {
        val clean = next.text.replace('\t', ' ').let { if (field.multiline) it else it.replace('\n', ' ') }
        // più lungo di quanto ammette il modulo può esserlo già: allora si può solo accorciare
        if (most != null && clean.length > most && clean.length >= text.text.length) return
        val bad = TextShape.unwritable(clean)
        if (bad != null && bad !in text.text) return Toast.makeText(context, tr(R.string.pdf_character_unsupported, bad), Toast.LENGTH_LONG).show()
        text = next.copy(text = clean)
        if (clean != value) actions.write(field, clean)
    }
    val box = @Composable { modifier: Modifier ->
        OutlinedTextField(text, ::change, modifier.focusRequester(focus).semantics { contentDescription = title },
            label = if (slim) { { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) } } else null,
            singleLine = !field.multiline, minLines = if (field.multiline && !slim) 2 else 1, maxLines = if (!field.multiline) 1 else if (slim) 2 else 4,
            supportingText = if (most == null || slim) null else { { Text(stringResource(R.string.pdf_characters_of, text.text.length, most)) } },
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (field.multiline) ImeAction.Default else if (last) ImeAction.Done else ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { keyboard?.hide() }))
    }
    val date = @Composable {
        val label = stringResource(R.string.pdf_today)
        if (today && (most == null || most >= DATE_LENGTH)) OutlinedButton({
            val now = Formats.numericDate(LocalDate.now())
            val from = text.selection.min
            change(TextFieldValue(text.text.replaceRange(from, text.selection.max, now), TextRange(from + now.length)))
        }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = label }) { Text(stringResource(R.string.pdf_today_short), maxLines = 1) }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // col testo grande su uno schermo stretto i pulsanti non starebbero su una riga
        val narrow = maxWidth / LocalDensity.current.fontScale < 230.dp
        if (slim) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            box(Modifier.weight(1f))
            if (!narrow && this@BoxWithConstraints.maxWidth > 420.dp) date()
            moves(true)
        } else Column {
            box(Modifier.fillMaxWidth())
            if (narrow) date()
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (!narrow) date()
                Spacer(Modifier.weight(1f))
                moves(true)
            }
        }
    }
}

/** Una scelta fra [options] (valore e scritta); con [optional] ritoccando quella scelta si toglie. */
@Composable
private fun Options(options: List<Pair<String, String>>, chosen: String, low: Boolean, optional: Boolean, onPick: (String) -> Unit) {
    val list = rememberLazyListState(options.indexOfFirst { it.first == chosen }.coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = if (low) 112.dp else 220.dp), list) {
        itemsIndexed(options) { _, (value, label) ->
            val on = value == chosen
            Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { onPick(if (on && optional) PdfForm.OFF else value) }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RadioButton(on, null)
                Text(label, Modifier.weight(1f).padding(vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
