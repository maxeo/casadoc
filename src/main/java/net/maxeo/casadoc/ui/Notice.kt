package net.maxeo.casadoc.ui

import net.maxeo.casadoc.l10n.UiText
import java.io.File

/**
 * Un avviso in basso; con [file], appena salvato, propone di andare a vederlo nella sua cartella, con [document] di andare a vedere quella voce di Documenti, con
 * [folder] di aprire quella sua cartella, con [retry] di riprovare, con [undo] di tornare indietro.
 */
class Notice(val text: UiText, val file: File? = null, val folder: String? = null, val retry: (() -> Unit)? = null, val videoExport: Boolean = false,
             val undo: (() -> Unit)? = null, val document: String? = null)
