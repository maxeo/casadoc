package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.edit.office.OfficeWork
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.SheetRow
import java.io.File
import java.time.LocalDate

private val NewFile.icon get() = when (this) {
    NewFile.NOTES -> Icons.Document
    NewFile.TEXT -> Icons.Letter
    NewFile.MARKDOWN -> Icons.Heading
    NewFile.TABLE -> Icons.Grid
    NewFile.SCAN -> Icons.Scan
    NewFile.PHOTO -> Icons.Photo
    NewFile.VIDEO -> Icons.Film
    NewFile.PDF -> Icons.Gallery
    NewFile.RECORDING -> Icons.Mic
    NewFile.TEMPLATE -> Icons.Templates
}

/** Il nome proposto, con la data di oggi. */
internal fun baseName(kind: NewFile) = tr(kind.proposal, longDay(LocalDate.now().toString()))

/** Che cosa creare, e poi come si chiama; [propose] aggiusta il nome proposto (per esempio se è già preso), con [start] si è già scelto che cosa, con [onFolder] c'è anche la cartella. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewFileSheet(title: String, kinds: List<NewFile>, onDismiss: () -> Unit, propose: (String) -> String = { it }, start: NewFile? = null, onFolder: (() -> Unit)? = null, onCreate: (NewFile, String) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf(start) }
    val kind = chosen
    if (kind == null) ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (onFolder != null) SheetRow(Icons.NewFolder, stringResource(R.string.common_new_folder)) {
                onDismiss()
                onFolder()
            }
            for (k in kinds) SheetRow(k.icon, stringResource(k.title), stringResource(k.detail)) {
                if (k.asksName) chosen = k
                else {
                    onDismiss()
                    onCreate(k, baseName(k))
                }
            }
        }
    } else {
        val base = remember(kind) { baseName(kind) }
        val name = remember(kind) { propose(if (kind.extension == null) base else "$base.${kind.extension}") }
        // si seleziona solo il nome: l'estensione si vede, e si può cambiare
        NameDialog(stringResource(kind.title), stringResource(if (kind.extension == null) R.string.common_title else R.string.common_name), name, stringResource(R.string.common_create), onDismiss, name.length - (kind.extension?.length?.plus(1) ?: 0)) { onCreate(kind, it) }
    }
}

/** «Aggiungi pagine» nel menu di un PDF: un allegato del casadoc [document], o un file di Documenti col suo percorso in [item]. */
fun addPagesAction(model: AppViewModel, file: File, document: String?, item: String) = MenuAction(Icons.Scan, tr(R.string.scan_add_pages)) {
    if (model.locks.of(file)?.open?.access?.edit == false) model.say(UiText(R.string.pdftools_owner_needed))
    else if (model.pdfFill?.changed == true) model.say(UiText(R.string.pdf_save_first)) else model.photoPdf.scan(PagesGoal.Append(document, item))
}

/** «Modifica» nel menu di un file, se si può; altrimenti niente. */
fun editActions(model: AppViewModel, target: EditTarget?, name: String, type: String = ""): List<MenuAction> =
    if (target == null) emptyList() else listOf(MenuAction(Icons.Edit, tr(R.string.common_edit)) {
        if (OfficeWork.offers(name)) model.office.open(target, name) else model.editing.open(target, name, type)
    })
