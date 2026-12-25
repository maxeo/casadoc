package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.FileEditSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.CsvTable
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.AppMenu
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Note
import kotlin.math.roundToInt

private val CELL_WIDTH = 132.dp
private val CELL_HEIGHT = 48.dp
private val NUMBER_WIDTH = 48.dp

/** La griglia di un CSV: si tocca una cella e la si scrive nel campo in basso; toccando un numero o una lettera, righe e colonne. */
@Composable
fun TableEditor(session: FileEditSession, table: CsvTable) {
    var row by rememberSaveable { mutableIntStateOf(-1) }
    var column by rememberSaveable { mutableIntStateOf(-1) }
    // tolte delle righe o annullando, la cella scelta può non esserci più
    val chosen = row in 0 until table.rowCount && column in 0 until table.columnCount
    val list = rememberLazyListState()
    val cell = with(LocalDensity.current) { CELL_WIDTH.toPx() }
    var shift by rememberSaveable { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }
    val end = (table.columnCount * cell - width).coerceAtLeast(0f)
    val left = shift.coerceIn(0f, end)
    val scroll = rememberScrollableState { delta ->
        val before = shift.coerceIn(0f, end)
        shift = (before - delta).coerceIn(0f, end)
        before - shift
    }
    // si disegnano solo le colonne che si vedono
    val columns by remember(table.columnCount, cell, end) { derivedStateOf { (shift.coerceIn(0f, end) / cell).toInt().let { it..minOf(table.columnCount - 1, it + (width / cell).toInt() + 1) } } }
    fun choose(r: Int, c: Int) {
        row = r
        column = c
    }
    LaunchedEffect(session.added) {
        val (r, c) = session.added ?: return@LaunchedEffect
        choose(r ?: maxOf(row, 0), c ?: maxOf(column, 0))
        session.added = null
    }
    LaunchedEffect(row, column, width) {
        if (!chosen || width == 0) return@LaunchedEffect
        shift = shift.coerceIn(((column + 1) * cell - width).coerceAtLeast(0f), column * cell)
        val shown = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }
        if (shown == null || shown.offset < 0 || shown.offset + shown.size > list.layoutInfo.viewportEndOffset) list.scrollToItem(maxOf(0, row - 1))
    }

    Column(Modifier.fillMaxSize()) {
        if (table.rowCount == 0) Box(Modifier.weight(1f)) { Note(stringResource(R.string.edit_table_empty)) }
        else Column(Modifier.weight(1f).scrollable(scroll, Orientation.Horizontal)) {
            Row(Modifier.fillMaxWidth().height(CELL_HEIGHT).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Box(Modifier.width(NUMBER_WIDTH))
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds().onSizeChanged { width = it.width }) {
                    for (c in columns) HeaderCell(CsvTable.columnName(c), stringResource(R.string.edit_column, CsvTable.columnName(c)), chosen && c == column,
                        Modifier.offset { IntOffset((c * cell - left).roundToInt(), 0) }.width(CELL_WIDTH), listOf(
                            stringResource(R.string.edit_column_left) to { session.change { it.insertColumn(c) } },
                            stringResource(R.string.edit_column_right) to { session.change { it.insertColumn(c + 1) } },
                            stringResource(R.string.edit_column_delete) to { session.change { it.deleteColumn(c) } },
                        ))
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(bottom = 24.dp)) {
                items(table.rowCount) { r ->
                    Row(Modifier.fillMaxWidth().height(CELL_HEIGHT)) {
                        HeaderCell("${r + 1}", stringResource(R.string.edit_row, r + 1), chosen && r == row, Modifier.width(NUMBER_WIDTH).background(MaterialTheme.colorScheme.surfaceContainerHigh), listOf(
                            stringResource(R.string.edit_row_above) to { session.change { it.insertRow(r) } },
                            stringResource(R.string.edit_row_below) to { session.change { it.insertRow(r + 1) } },
                            stringResource(R.string.edit_row_delete) to { session.change { it.deleteRow(r) } },
                        ))
                        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                            for (c in columns) TableCell(table[r, c], "${CsvTable.columnName(c)}${r + 1}", chosen && r == row && c == column,
                                Modifier.offset { IntOffset((c * cell - left).roundToInt(), 0) }) { choose(r, c) }
                        }
                    }
                }
            }
        }
        if (chosen) CellBar(session, table, row, column, { choose(row, column + 1) }, { choose(row + 1, column) }) { choose(-1, -1) }
    }
}

@Composable
private fun HeaderCell(text: String, description: String, on: Boolean, modifier: Modifier, actions: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box(modifier.fillMaxHeight().clickable(onClickLabel = stringResource(R.string.edit_add_or_delete)) { open = true }.semantics { contentDescription = description }, Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        AppMenu(open, { open = false }) {
            actions.forEachIndexed { i, (label, run) ->
                DropdownMenuItem({ Text(label, style = MaterialTheme.typography.bodyLarge, color = if (i == actions.lastIndex) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }, {
                    open = false
                    run()
                })
            }
        }
    }
}

@Composable
private fun TableCell(text: String, name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.width(CELL_WIDTH).fillMaxHeight()
        .then(if (on) Modifier.background(MaterialTheme.colorScheme.primaryContainer).border(2.dp, MaterialTheme.colorScheme.primary) else Modifier.border(0.5.dp, MaterialTheme.colorScheme.outlineVariant))
        .clickable(onClickLabel = stringResource(R.string.common_edit), onClick = onClick).semantics {
            contentDescription = tr(R.string.edit_cell_content, name, text.ifEmpty { tr(R.string.edit_cell_empty) })
            selected = on
        }.padding(horizontal = 10.dp),
    Alignment.CenterStart,
) {
    Text(text.replace('\n', ' '), style = MaterialTheme.typography.bodyMedium, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onBackground,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Il campo della cella scelta, che può avere più righe, e i pulsanti per passare a quelle vicine. */
@Composable
private fun CellBar(session: FileEditSession, table: CsvTable, row: Int, column: Int, onRight: () -> Unit, onDown: () -> Unit, onClose: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    val focus = remember { FocusRequester() }
    var value by remember(row, column, session.redrawn) { mutableStateOf(table[row, column].let { TextFieldValue(it, TextRange(it.length)) }) }
    LaunchedEffect(row, column) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        OutlinedTextField(value, {
            value = it
            session.type(row, column, it.text)
        }, Modifier.weight(1f).focusRequester(focus), label = { Text(stringResource(R.string.edit_cell, "${CsvTable.columnName(column)}${row + 1}")) }, maxLines = 4, shape = MaterialTheme.shapes.small,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
        IconAction(Icons.Right, stringResource(R.string.edit_cell_right), enabled = column + 1 < table.columnCount, onClick = onRight)
        IconAction(Icons.Down, stringResource(R.string.edit_cell_below), enabled = row + 1 < table.rowCount, onClick = onDown)
        IconAction(Icons.Close, stringResource(R.string.edit_cell_close), onClick = onClose)
    }
}
