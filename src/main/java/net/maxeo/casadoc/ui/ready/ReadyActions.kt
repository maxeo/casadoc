package net.maxeo.casadoc.ui.ready

import android.net.Uri
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import java.io.File

/** La voce «Crea un video» dei menu, se i [files] scelti sono almeno due, tutti foto o video. */
fun readyVideoActions(model: AppViewModel, files: List<File>, onChosen: () -> Unit = {}): List<MenuAction> =
    if (files.size < 2 || files.any { FileTypes.of(it.name)?.kind.let { k -> k != FileKind.PHOTO && k != FileKind.VIDEO } }) emptyList()
    else listOf(MenuAction(Icons.Film, tr(R.string.ready_title)) {
        onChosen()
        model.ready.start(files.map(Uri::fromFile))
    })
