package net.maxeo.casadoc.ui

import net.maxeo.casadoc.l10n.UiText
import java.io.File

/**
 * Un avviso in basso; con [file], appena salvato, propone di andare a vederlo nella sua cartella, con [folder] di aprire quella cartella di
 * Documenti, con [retry] di riprovare, con [undo] di tornare indietro.
 */
class Notice(val text: UiText, val file: File? = null, val folder: String? = null, val retry: (() -> Unit)? = null, val videoExport: Boolean = false,
             val undo: (() -> Unit)? = null)
