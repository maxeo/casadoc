package net.maxeo.casadoc.ui.files

import android.os.FileObserver
import java.io.File

/** Avvisa quando in [folder] cambia qualcosa, anche per mano di altre app. Va tenuto da parte: se nessuno lo tiene smette di guardare. */
class FolderObserver(folder: File, private val changed: () -> Unit) :
    FileObserver(folder, CREATE or DELETE or MOVED_FROM or MOVED_TO or CLOSE_WRITE or DELETE_SELF or MOVE_SELF) {
    override fun onEvent(event: Int, path: String?) = changed()
}
