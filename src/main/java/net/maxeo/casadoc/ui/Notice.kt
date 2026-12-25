package net.maxeo.casadoc.ui

import net.maxeo.casadoc.l10n.UiText
import java.io.File

/** Un avviso in basso; con [file], appena salvato, propone di andare a vederlo nella sua cartella. */
class Notice(val text: UiText, val file: File? = null)
