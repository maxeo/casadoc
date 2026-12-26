package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.video.VideoProjects
import java.io.File

/** I video da montare: quale progetto è aperto nell'editor, e se sopra c'è la fotocamera. */
class VideoStudio(app: CasadocApp) {
    val projects = VideoProjects(File(app.filesDir, "video-projects"))

    /** Il progetto aperto nell'editor. */
    var open by mutableStateOf<String?>(null)
    var camera by mutableStateOf<CameraTarget?>(null)
}

/** La fotocamera aperta: le riprese vanno in fondo a [project], o in un progetto nuovo se è null. */
data class CameraTarget(val project: String?)
