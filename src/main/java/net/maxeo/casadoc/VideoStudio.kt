package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.camera.ProjectExit
import net.maxeo.casadoc.camera.SavedTake
import net.maxeo.casadoc.video.VideoProjects
import java.io.File

/** I video da montare: quale progetto è aperto nell'editor, e se sopra c'è la fotocamera. */
class VideoStudio(app: CasadocApp) {
    val projects = VideoProjects(File(app.filesDir, "video-projects"))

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
