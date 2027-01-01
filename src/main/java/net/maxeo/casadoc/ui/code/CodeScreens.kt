package net.maxeo.casadoc.ui.code

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesViewModel

/** «Leggi un codice» e «Crea un codice», sopra il resto. */
@Composable
fun CodeScreens(reserved: Reserved?, model: AppViewModel, files: FilesViewModel) {
    val tool = model.codes.open ?: return
    BackHandler(onBack = model.codes::back)
    if (tool != Tool.READ_CODE) CreateCodeScreen(model, files) else if (reserved != null) ReadCodeScreen(reserved, model)
}
