package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.LiveText
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons

private val FORMATS = listOf(
    Triple("bold", R.string.document_bold, Icons.Bold), Triple("italic", R.string.document_italic, Icons.Italic), Triple("bullet", R.string.document_list, Icons.List),
    Triple("number", R.string.edit_numbered_list, Icons.Numbered), Triple("task", R.string.document_checkbox, Icons.Todo), Triple("quote", R.string.document_quote, Icons.Quote),
    Triple("link", R.string.edit_link, Icons.Link),
)

// quelli che sulla tastiera del telefono stanno due pagine più in là, col nome che legge TalkBack
private val SYMBOLS = listOf(
    "{" to R.string.edit_open_brace, "}" to R.string.edit_close_brace, "[" to R.string.edit_open_bracket, "]" to R.string.edit_close_bracket,
    "(" to R.string.edit_open_parenthesis, ")" to R.string.edit_close_parenthesis, "<" to R.string.edit_less_than, ">" to R.string.edit_greater_than,
    "/" to R.string.edit_slash, "\\" to R.string.edit_backslash, "\"" to R.string.edit_double_quote, "'" to R.string.edit_apostrophe,
    "=" to R.string.edit_equals, ";" to R.string.edit_semicolon, ":" to R.string.edit_colon,
)

/** I pulsanti di quello che si scrive, sopra la tastiera: i segni del Markdown, o i caratteri scomodi del codice. */
@Composable
fun TextBar(live: LiveText, settings: AppSettings) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val state = live.state
    fun run(command: String, argument: String? = null) {
        live.page?.run(command, argument)
    }

    val tint = MaterialTheme.colorScheme.onSurface
    if (live.markdown) {
        // un titolo di qualunque grandezza si toglie; se ne mette uno medio
        val heading = state.formats.firstOrNull { it.startsWith("h") && it.length == 2 }
        FormatButton(Icons.Heading, stringResource(R.string.document_heading), heading != null) { run("format", heading ?: "h2") }
        for ((command, label, icon) in FORMATS) FormatButton(icon, stringResource(label), command in state.formats) { run("format", command) }
    }
    IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = state.undo, tint = tint) { run("undo") }
    IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = state.redo, tint = tint) { run("redo") }
    if (live.mode == TextMode.CODE) {
        if (!live.markdown) {
            Symbol("Tab", stringResource(R.string.edit_tab_key)) { run("tab") }
            for ((symbol, label) in SYMBOLS) Symbol(symbol, stringResource(label)) { run("insert", symbol) }
        }
        FormatButton(Icons.Search, stringResource(R.string.edit_find_replace), state.searching) { run("search") }
        FormatButton(Icons.Wrap, stringResource(R.string.edit_wrap), settings.wrapCode) {
            settings.wrapCode(!settings.wrapCode)
            run("wrap", if (settings.wrapCode) "on" else null)
        }
    }
}

@Composable
private fun FormatButton(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).toggleable(on, role = Role.Switch) { onClick() },
    Alignment.Center,
) { Icon(icon, label, Modifier.size(24.dp), if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) }

@Composable
private fun Symbol(text: String, label: String, onClick: () -> Unit) = TextButton(onClick, Modifier.size(if (text.length > 1) 56.dp else 44.dp, 48.dp), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(0.dp)) {
    Text(text, Modifier.clearAndSetSemantics { contentDescription = label }, MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontFamily = if (text.length > 1) null else FontFamily.Monospace)
}

/** Fra il testo impaginato e gli stessi segni come codice. */
@Composable
fun CodeSwitch(code: Boolean, onClick: () -> Unit) = FormatButton(Icons.Code, stringResource(if (code) R.string.edit_back_to_text else R.string.edit_show_code), code, onClick)
