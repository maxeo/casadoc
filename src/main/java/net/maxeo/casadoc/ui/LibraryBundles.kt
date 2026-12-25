package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.files.CompressDialog

/** Quello che si sta per fare con dei documenti e delle cartelle: un casadoc, o se no un archivio. */
class BundleAsk(val documents: List<String>, val folders: List<String>, val casadoc: Boolean)

/** «Comprimi» e «Metti in un casadoc»; [onDone] quando si è cominciato. */
fun bundleActions(model: AppViewModel, documents: List<String>, folders: List<String>, onDone: () -> Unit = {}, ask: (BundleAsk) -> Unit): List<MenuAction> {
    val quick = model.app.settings.quickFormat
    return listOf(
        MenuAction(Icons.Archive, tr(R.string.files_compress_to, quick.extension)) {
            model.bundles.compress(documents, folders, model.bundles.archiveName(documents, folders), quick)
            onDone()
        },
        MenuAction(Icons.Archive, tr(R.string.files_create_archive_menu)) { ask(BundleAsk(documents, folders, casadoc = false)) },
        MenuAction(Icons.Document, tr(R.string.library_put_in_casadoc)) { ask(BundleAsk(documents, folders, casadoc = true)) },
    )
}

@Composable
fun BundleDialog(model: AppViewModel, ask: BundleAsk, onDismiss: () -> Unit, onDone: () -> Unit = {}) {
    if (ask.casadoc) NameDialog(stringResource(R.string.library_put_in_casadoc), stringResource(R.string.common_title), model.bundles.title(ask.documents, ask.folders), stringResource(R.string.common_create), onDismiss) {
        model.bundles.putInCasadoc(ask.documents, ask.folders, it)
        onDone()
    } else CompressDialog(model.bundles.archiveName(ask.documents, ask.folders), onDismiss) { name, format, level, password ->
        model.bundles.compress(ask.documents, ask.folders, name, format, level, password)
        onDone()
    }
}
