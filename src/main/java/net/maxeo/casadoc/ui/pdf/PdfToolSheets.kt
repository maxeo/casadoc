package net.maxeo.casadoc.ui.pdf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.io.File
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.PdfTool
import net.maxeo.casadoc.PdfToolUse
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.pdf.tools.ShrinkLevel
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.edit.ScanIcon

/** «Strumenti PDF» per il menu di un file aperto, con [pages] che ci aggiunge pagine, se si può; niente se non è un PDF. */
fun pdfToolActions(model: AppViewModel, file: File, place: PdfPlace, name: String = file.name, pages: MenuAction? = null): List<MenuAction> =
    if (FileTypes.of(file.name)?.kind != FileKind.PDF) emptyList() else listOf(MenuAction(Icons.Tool, tr(R.string.pdftools_title)) { model.pdfTools.start(file, place, name, addPages = pages?.run) })

/** «Unisci in un PDF» per i file scelti, se sono tutti PDF e almeno due; null fra i [files] è qualcosa che non è un file. */
fun pdfMergeActions(model: AppViewModel, files: List<File?>, place: PdfPlace, onDone: () -> Unit): List<MenuAction> {
    val all = files.filterNotNull()
    if (files.size < 2 || all.size != files.size || all.any { FileTypes.of(it.name)?.kind != FileKind.PDF }) return emptyList()
    return listOf(MenuAction(Icons.Tool, tr(R.string.pdftools_merge)) {
        model.pdfTools.startMerge(all, place)
        onDone()
    })
}

/** Tutto quello che gli strumenti PDF mostrano, sopra alle altre schermate. */
@Composable
fun PdfToolsHost(model: AppViewModel) {
    val tools = model.pdfTools
    tools.merge?.let { PdfMergeScreen(model, it) }
    tools.use?.let { u ->
        when {
            u.tool == null -> ToolSheet(u, tools::close, u.addPages?.let { add ->
                {
                    tools.close()
                    add()
                }
            }) { tools.choose(u, it) }
            u.locked == null -> ReadingDialog(tools::close)
            u.tool == PdfTool.LOCK -> LockDialog(u, tools::close) { tools.run(u) }
            // prima di tutto si apre: la password si chiede una volta, e si vede subito se è giusta
            u.checking && u.password.isEmpty() -> ReadingDialog(tools::close)
            u.locked == true && u.count == null -> OpenDialog(u, tools::close) { tools.open(u) }
            u.tool == PdfTool.UNLOCK -> LaunchedEffect(u) { tools.run(u) }
            u.tool == PdfTool.SPLIT -> if (u.count != null) PdfSplitScreen(model, u)
            else -> CompressDialog(u, tools::close) { tools.run(u) }
        }
    }
    val job by model.app.files.state.collectAsState()
    LaunchedEffect(job == null) { if (job == null) tools.watching = false }
    val now = job
    if (now != null && tools.watching) AlertDialog({ }, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(now.label.toString(), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val fraction = now.fraction
                if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
                Text("${((now.fraction ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ tools.watching = false }) { Text(stringResource(R.string.pdftools_background)) } },
        dismissButton = { TextButton(model.app.files::cancel) { Text(stringResource(R.string.common_cancel)) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolSheet(u: PdfToolUse, onDismiss: () -> Unit, onPages: (() -> Unit)?, onChoose: (PdfTool) -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.pdftools_title), Modifier.padding(horizontal = 24.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.pdftools_original), Modifier.padding(horizontal = 24.dp, vertical = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (u.signed) Banner(Icons.Warning, stringResource(R.string.pdftools_signed), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            if (onPages != null) SheetRow(ScanIcon, stringResource(R.string.scan_add_pages), stringResource(R.string.pdftools_add_pages_detail), onPages)
            SheetRow(Icons.Grid, stringResource(R.string.pdftools_split), stringResource(R.string.pdftools_split_detail)) { onChoose(PdfTool.SPLIT) }
            SheetRow(Icons.Archive, stringResource(R.string.pdftools_compress), stringResource(R.string.pdftools_compress_detail)) { onChoose(PdfTool.COMPRESS) }
            // finché non si è guardato il file non si sa quale delle due
            when (u.locked) {
                true -> SheetRow(Icons.Lock, stringResource(R.string.pdftools_unlock), stringResource(R.string.pdftools_unlock_detail)) { onChoose(PdfTool.UNLOCK) }
                false -> SheetRow(Icons.Lock, stringResource(R.string.pdftools_lock), stringResource(R.string.pdftools_lock_detail)) { onChoose(PdfTool.LOCK) }
                null -> Spacer(Modifier.height(60.dp))
            }
            Spacer(Modifier.height(16.dp))
        }
    }

/**
 * Una finestra coi pulsanti sempre in vista e il resto che scorre; quando fra la tastiera e lo schermo di traverso resta poco posto
 * scorre tutta, se no per i campi non ce ne sarebbe. Cambiano solo i modificatori: rifare i campi farebbe perdere il fuoco.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ToolDialog(title: String, action: String, enabled: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit, content: @Composable () -> Unit) =
    BasicAlertDialog(onDismiss, Modifier.safeDrawingPadding(), DialogProperties(decorFitsSystemWindows = false)) {
        BoxWithConstraints {
            val tight = maxHeight < 320.dp
            Surface(shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor) {
                Column((if (tight) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(24.dp), Arrangement.spacedBy(16.dp)) {
                    Text(title, Modifier.semantics { heading() }, AlertDialogDefaults.titleContentColor, style = MaterialTheme.typography.headlineSmall)
                    Column(if (tight) Modifier else Modifier.weight(1f, false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                        CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) { content() }
                    }
                    FlowRow(Modifier.align(Alignment.End), Arrangement.spacedBy(8.dp, Alignment.End)) {
                        TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) }
                        TextButton(onConfirm, enabled = enabled) { Text(action) }
                    }
                }
            }
        }
    }

@Composable
private fun ReadingDialog(onDismiss: () -> Unit) = AlertDialog(onDismiss, properties = DialogProperties(dismissOnClickOutside = false),
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.pdftools_reading), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })

@Composable
private fun CompressDialog(u: PdfToolUse, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    ToolDialog(stringResource(R.string.pdftools_compress), stringResource(R.string.pdftools_compress), true, onDismiss, onConfirm) {
        Column(Modifier.selectableGroup()) {
            for (l in ShrinkLevel.entries) Row(Modifier.fillMaxWidth().selectable(u.level == l, role = Role.RadioButton) { u.level = l }.heightIn(min = 56.dp).padding(vertical = 6.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                RadioButton(u.level == l, null)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(when (l) { ShrinkLevel.LIGHT -> R.string.pdftools_light; ShrinkLevel.MEDIUM -> R.string.pdftools_medium; ShrinkLevel.STRONG -> R.string.pdftools_strong }), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(when (l) { ShrinkLevel.LIGHT -> R.string.pdftools_light_detail; ShrinkLevel.MEDIUM -> R.string.pdftools_medium_detail; ShrinkLevel.STRONG -> R.string.pdftools_strong_detail }),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (u.locked == true) Text(stringResource(R.string.pdftools_same_password), style = MaterialTheme.typography.bodyMedium)
    }

@Composable
private fun LockDialog(u: PdfToolUse, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val long = u.password.toByteArray().size > PdfTools.MAX_PASSWORD_BYTES
    val different = u.repeated.isNotEmpty() && !u.password.startsWith(u.repeated)
    val ready = u.password.isNotEmpty() && u.password == u.repeated && !long
    val focus = remember { FocusRequester() }
    ToolDialog(stringResource(R.string.pdftools_lock), stringResource(R.string.pdftools_lock), ready, onDismiss, onConfirm) {
        SecretField(u.password, stringResource(R.string.pdftools_password), if (long) stringResource(R.string.pdftools_password_too_long) else null, Modifier.focusRequester(focus)) { u.password = it }
        SecretField(u.repeated, stringResource(R.string.pdftools_password_repeat), if (different) stringResource(R.string.pdftools_password_different) else null, onDone = { if (ready) onConfirm() }) { u.repeated = it }
        Banner(Icons.Warning, stringResource(R.string.pdftools_password_forget))
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun OpenDialog(u: PdfToolUse, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    PasswordDialog(u.name, u.password, { u.password = it }, u.problem, u.checking, onDismiss, onConfirm = onConfirm)

/** Chiede la password di un PDF; [problem] dice perché quella di prima non andava. */
@Composable
internal fun PasswordDialog(name: String, password: String, onChange: (String) -> Unit, problem: UiText?, busy: Boolean, onDismiss: () -> Unit, fraction: Float? = null, onConfirm: () -> Unit) {
    val focus = remember { FocusRequester() }
    val ready = password.isNotEmpty() && !busy
    ToolDialog(stringResource(R.string.pdftools_password_title), stringResource(R.string.pdftools_continue), ready, onDismiss, onConfirm) {
        Text(stringResource(R.string.pdftools_password_for, name), style = MaterialTheme.typography.bodyLarge)
        SecretField(password, stringResource(R.string.pdftools_password), problem?.toString(), Modifier.focusRequester(focus), { if (ready) onConfirm() }, onChange)
        if (busy) if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
private fun SecretField(value: String, label: String, problem: String?, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    // ruotando il telefono il cursore resta dov'era; quello che si è scritto sta in chi chiama, e qui non si salva
    var from by rememberSaveable { mutableIntStateOf(value.length) }
    var to by rememberSaveable { mutableIntStateOf(value.length) }
    var composition by remember { mutableStateOf<TextRange?>(null) }
    OutlinedTextField(TextFieldValue(value, TextRange(from, to), composition), {
        from = it.selection.start
        to = it.selection.end
        composition = it.composition
        onChange(it.text)
    }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        isError = problem != null, supportingText = problem?.let { { Text(it) } },
        trailingIcon = { IconAction(Icons.Eye, stringResource(if (shown) R.string.pdftools_password_hide else R.string.pdftools_password_show), tint = if (shown) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) { shown = !shown } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), keyboardActions = KeyboardActions { onDone() })
}
