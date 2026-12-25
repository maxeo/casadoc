package net.maxeo.casadoc

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import java.io.File
import java.util.UUID

/** Una foto o un video nuovi, fatti con la fotocamera del telefono: il file nasce sulla memoria in cui resterà, così poi basta spostarlo. */
class CameraMaking(private val model: AppViewModel, private val saved: SavedStateHandle) {
    /** Lo scatto da chiedere alla fotocamera. */
    class Shot(val uri: Uri, val video: Boolean)

    private val _shots = Channel<Shot>(Channel.CONFLATED)
    val shots = _shots.receiveAsFlow()

    // resta scritto anche se lo stato della schermata si perde: serve a non lasciare in giro un file che nessuno aspetta più
    private val pending = model.app.getSharedPreferences("camera", Context.MODE_PRIVATE)

    init {
        if (saved.get<String>(SHOT) == null) model.app.scope.launch { withContext(Dispatchers.IO) { discard(pending.getString(SHOT, null)) } }
    }

    private fun discard(path: String?) {
        if (path == null) return
        File(path).delete()
        if (pending.getString(SHOT, null) == path) pending.edit().remove(SHOT).commit()
    }

    /** Apre la fotocamera; [name] è il nome di quello che nascerà in [place]. */
    fun start(video: Boolean, name: String, place: NewPlace) = model.task {
        val extension = if (video) "mp4" else "jpg"
        val file = withContext(Dispatchers.IO) {
            discard(pending.getString(SHOT, null))
            val file = when (place) {
                is NewPlace.Phone -> place.shot(extension)
                is NewPlace.Documents -> File(File(model.app.filesDir, "shots").also { it.mkdirs() }, "${UUID.randomUUID()}.$extension")
            }
            pending.edit().putString(SHOT, file.path).commit()
            file
        }
        saved[SHOT] = file.path
        saved[NAME] = Library.fileName(name, ".$extension")
        saved[PLACE] = place.encoded()
        _shots.send(Shot(ShareOptions.uri(model.app, file, file.name), video))
    }

    /** La fotocamera si è chiusa; [done] falso se si è annullato, e allora non resta niente. */
    fun finish(done: Boolean) {
        val path = saved.get<String>(SHOT) ?: return
        val name = saved.get<String>(NAME)!!
        val place = NewPlace.decode(saved.get<ArrayList<String>>(PLACE)!!)
        saved[SHOT] = null
        model.task {
            val shot = File(path)
            try {
                if (!done) return@task
                if (withContext(Dispatchers.IO) { shot.length() } == 0L) throw FileProblem(UiText(R.string.library_camera_empty))
                when (place) {
                    is NewPlace.Documents -> {
                        val id = withContext(Dispatchers.IO) { model.app.library.createFile(shot, name, place.folder) }
                        model.openEntry(id)
                    }
                    is NewPlace.Phone -> {
                        val file = withContext(Dispatchers.IO) { place.land(shot, name) }
                        model.editing.changed(file)
                        model.say(UiText(R.string.library_saved_as, file.name))
                    }
                }
            } finally {
                model.app.scope.launch { withContext(Dispatchers.IO) { discard(path) } }
            }
        }
    }

    private companion object {
        const val SHOT = "cameraShot"
        const val NAME = "cameraName"
        const val PLACE = "cameraPlace"
    }
}
