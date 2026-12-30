package net.maxeo.casadoc.ui.collage

import android.net.Uri
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.collage.Collage
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import java.io.File

/** La voce «Collage» dei menu, se i [files] scelti sono da 2 a 9 foto. */
fun collageActions(model: AppViewModel, files: List<File>, onChosen: () -> Unit = {}): List<MenuAction> =
    if (files.size !in Collage.LEAST..Collage.MOST || files.any { FileTypes.of(it.name)?.kind != FileKind.PHOTO }) emptyList()
    else listOf(MenuAction(Icons.Grid, tr(R.string.collage_title)) {
        onChosen()
        model.collage.start(files.map(Uri::fromFile))
    })
