package net.maxeo.casadoc

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.MontageCover
import net.maxeo.casadoc.studio.MontageWork
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.VideoProject
import java.io.File

/** Dove si salvano i montaggi aperti, sul telefono o in un browser. Dal thread principale, salvo [cover]. */
class MontageDesk(private val app: CasadocApp) {
    private val sources = Sources(app)
    val projects = StudioProjects(File(app.filesDir, "video-projects"), app.library, ::cover)
    internal val voices = VoiceFiles(app)

    internal fun cover(project: VideoProject, target: File) = MontageCover.write(sources, project, target)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private var saving: Job? = null

    /** Scrive [p], com'è adesso [w]; se non si riesce lo dice a chi ospita. [done] quando sul disco c'è l'ultimo passo. */
    fun save(w: MontageWork, p: VideoProject, done: () -> Unit = {}) {
        val previous = saving
        saving = app.scope.launch(writer) {
            previous?.join()
            val saved = runCatching { projects.save(p) }
            val names = if (w.document) projects.names(p.id) else emptyMap()
            withContext(Dispatchers.Main) {
                saved.onSuccess {
                    w.names = names
                    val moved = projects.moved(p.id)
                    w.moved(moved)
                    voices.entered(moved.keys)
                    if (moved.isNotEmpty()) app.scope.launch(Dispatchers.IO) { app.made.entered(moved.keys) }
                    w.savedNow(it)
                    if (w.saved) done()
                }.onFailure { w.host.say((it as? ShownProblem)?.text ?: UiText(R.string.studio_not_saved)) }
            }
        }
    }

    /** Aspetta che l'ultimo passo sia su disco. */
    suspend fun flush() {
        saving?.join()
    }

    /** L'editor si è chiuso sul montaggio [id]: di un documento si rifà l'immagine, e si toglie quello che non serve più. */
    suspend fun finish(id: String) {
        withContext(Dispatchers.IO) { runCatching { projects.finish(id) } }
        app.changed()
    }
}
