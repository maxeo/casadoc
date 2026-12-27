package net.maxeo.casadoc.camera

import android.media.MediaScannerConnection
import java.io.File
import java.util.UUID
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ui.edit.baseName

/** Mette una foto al suo posto, col nome [name] o uno libero; rende il file se è finita fra quelli del telefono. */
internal fun land(app: CasadocApp, shot: File, name: String, place: NewPlace): File? {
    val file = Library.fileName(name, ".jpg")
    return when (place) {
        is NewPlace.Documents -> {
            app.library.createFile(shot, file, place.folder)
            null
        }
        is NewPlace.Phone -> place.land(shot, file)
    }
}

/** Le foto scattate mentre si registra: ognuna è già al suo posto prima che la ripresa finisca. */
internal class Snapshots(private val app: CasadocApp, private val place: NewPlace) {
    fun file(): File = when (place) {
        is NewPlace.Phone -> place.shot("jpg")
        is NewPlace.Documents -> File(File(app.filesDir, "shots").also { it.mkdirs() }, "${UUID.randomUUID()}.jpg")
    }

    fun keep(shot: File) {
        val landed = land(app, shot, baseName(NewFile.PHOTO), place)
        if (landed == null) app.changed() else MediaScannerConnection.scanFile(app, arrayOf(landed.path), null, null)
    }
}
