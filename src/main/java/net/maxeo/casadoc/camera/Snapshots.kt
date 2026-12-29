package net.maxeo.casadoc.camera

import android.media.MediaScannerConnection
import java.io.File
import java.util.UUID
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.l10n.tr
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

/** Il nome della foto senza filtro, salvata accanto a [name]. */
internal fun plainName(name: String) = tr(R.string.cam_plain_name, name)

/** Le foto scattate mentre si registra: ognuna è già al suo posto prima che la ripresa finisca. */
internal class Snapshots(private val app: CasadocApp, private val place: NewPlace) {
    fun file(): File = when (place) {
        is NewPlace.Phone -> place.shot("jpg")
        is NewPlace.Documents -> File(File(app.filesDir, "shots").also { it.mkdirs() }, "${UUID.randomUUID()}.jpg")
    }

    /** Mette al suo posto [shot] col [filter] che si vede nella ripresa, e con [both] anche senza. Falso se il filtro non si è riusciti a metterlo. */
    fun keep(shot: File, filter: CameraFilter?, both: Boolean): Boolean {
        val ready = developedFile(shot)
        try {
            val made = develop(shot, ready, null, filter, app.freeMemory())
            val name = baseName(NewFile.PHOTO)
            val landed = mutableListOf(land(app, made.file, name, place))
            if (made.filtered && both) landed += land(app, shot, plainName(name), place)
            if (null in landed) app.changed() else MediaScannerConnection.scanFile(app, landed.mapNotNull { it?.path }.toTypedArray(), null, null)
            return made.filtered || filter == null
        } finally {
            ready.delete()
        }
    }
}
