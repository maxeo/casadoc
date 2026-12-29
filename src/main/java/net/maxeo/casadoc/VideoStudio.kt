package net.maxeo.casadoc

import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.camera.ProjectExit
import net.maxeo.casadoc.camera.SavedTake
import net.maxeo.casadoc.camera.Snapshots
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.studio.MontageCover
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** I video da montare: quale progetto è aperto nell'editor, e se sopra c'è la fotocamera. */
class VideoStudio(private val app: CasadocApp) {
    private val sources = Sources(app)

    /** A che punto è la copia di un file nuovo dentro il documento che si monta; null se non se ne copia. */
    var copying by mutableStateOf<Float?>(null)
        private set
    val projects = StudioProjects(File(app.filesDir, "video-projects"), app.library, ::cover) { copying = it }

    internal fun cover(project: VideoProject, target: File) = MontageCover.write(sources, project, target)

    internal val voices = VoiceFiles(app)

    /** Elimina il progetto [id] e quello che era solo suo. */
    internal fun delete(id: String) {
        projects.delete(id)
        app.made.tidy()
    }

    private val takes = File(app.filesDir, "shots/document")

    /** Dove registrare per il progetto [id]: null è la galleria. Per un documento, che può essere protetto, è una cartella nostra. */
    internal fun recordingFile(id: String?): File? {
        if (id == null || !projects.isDocument(id)) return null
        takes.deleteRecursively()
        takes.mkdirs()
        return File(takes, "CasaDoc_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))}.mp4")
    }

    /** Le foto scattate montando il progetto [id] vanno dove vanno le sue riprese: con un documento nella sua cartella, se no nella galleria. */
    internal fun snaps(id: String?) = Snapshots(app, if (id != null && projects.isDocument(id)) NewPlace.Documents(app.library.folderOf(id))
        else NewPlace.Phone(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "CasaDoc"), Environment.getExternalStorageDirectory()))

    /** Il progetto aperto nell'editor. */
    var open by mutableStateOf<String?>(null)
    private var activeCamera by mutableStateOf<CameraTarget.Project?>(null)
    var camera: CameraTarget.Project?
        get() = activeCamera
        set(value) {
            activeCamera = value
            cameraExit = value?.let { ProjectExit(it.id) }
            lastTake = null
        }
    internal var cameraExit: ProjectExit? = null
        private set
    internal var lastTake by mutableStateOf<SavedTake?>(null)
    internal var playback by mutableStateOf<File?>(null)
    internal var exported by mutableStateOf<File?>(null)
    internal var capturedProject by mutableStateOf<String?>(null)
}

sealed interface CameraTarget {
    data class Project(val id: String?) : CameraTarget
    data class Photo(val file: File) : CameraTarget
    data class Video(val file: File) : CameraTarget
}
