package net.maxeo.casadoc

import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.archive.RoomyOutput
import net.maxeo.casadoc.convert.ConvertRun
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.studio.ExchangeMedia
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.video.exchange.Arrived
import net.maxeo.casadoc.video.exchange.ProjectArrival
import net.maxeo.casadoc.video.exchange.ProjectImport
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.util.UUID

/** Il progetto di un altro editor video che si sta per aprire; [look] mostra il file com'è, se si è arrivati aprendolo. */
class FoundProject(val file: File, val import: ProjectImport, internal val copied: Boolean, val look: (() -> Unit)?) {
    val name = import.name.ifBlank { file.nameWithoutExtension }
}

/** Apre i progetti degli altri editor video (`video/exchange/`) e ne fa dei montaggi. */
class ProjectImporting(private val model: AppViewModel) {
    private val app = model.app

    /** Quello di cui si chiede che cosa fare. */
    var found by mutableStateOf<FoundProject?>(null)
        private set

    /** Dei montaggi appena creati, che cosa non è passato: si dice quando si aprono. */
    val reports = mutableStateMapOf<String, Arrived>()

    private val videos get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc")

    /** Il posto dei file, come lo si dice a chi legge. */
    val place get() = "${videos.parentFile?.name}/${videos.name}"

    /** Il progetto scelto dall'elenco dei montaggi: se non è del telefono prima si copia. */
    fun pick(uri: Uri) {
        val own = ShareOptions.phoneFile(app, uri)
        val shown = own?.name ?: model.describe(uri).first
        model.runWork(UiText(R.string.library_opening_named, shown)) { progress ->
            val file = own ?: copy(uri, progress)
            var kept = own != null
            try {
                val import = ProjectImport.open(file)
                progress.step(1, 1, "")
                withContext(Dispatchers.Main) { found = FoundProject(file, import, own == null, null) }
                kept = true
                null
            } catch (e: UnreadableException) {
                UiText.plain(e.message!!)
            } finally {
                if (!kept) file.parentFile?.deleteRecursively()
            }
        }
    }

    private fun copy(uri: Uri, progress: Progress): File {
        if (uri.scheme != "content") throw CasadocException(UiText(R.string.library_not_a_file))
        val (name, size) = model.describe(uri)
        val file = File(File(app.shareFolder(), UUID.randomUUID().toString()).also { it.mkdirs() }, Library.fileName(name, ""))
        try {
            (app.contentResolver.openInputStream(uri) ?: throw CasadocException(UiText(R.string.common_file_gone))).use { input ->
                RoomyOutput(file).use { out ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        progress.step(done, size, name)
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                    }
                }
            }
            return file
        } catch (e: Exception) {
            file.parentFile?.deleteRecursively()
            throw e
        }
    }

    /** Se [file], che si sta aprendo, è un progetto si chiede che cosa farne, e [look] lo mostra com'è; se no, o se non si legge, dà falso e si apre come sempre. */
    internal suspend fun offer(file: File, look: () -> Unit): Boolean {
        val import = withContext(Dispatchers.IO) {
            if (!ProjectImport.recognizes(file)) null else try {
                ProjectImport.open(file)
            } catch (e: UnreadableException) {
                null
            } catch (e: java.io.IOException) {
                null
            }
        } ?: return false
        found = FoundProject(file, import, false, look)
        return true
    }

    fun look() {
        val f = found ?: return
        found = null
        f.look?.invoke()
    }

    fun dismiss() {
        found?.let(::forget)
        found = null
    }

    // la copia di un file di un'altra app può pesare giga: non aspetta la prossima pulizia
    private fun forget(f: FoundProject) {
        if (f.copied || ConvertRun.passing(app.cacheDir, f.file)) app.scope.launch(Dispatchers.IO) { f.file.parentFile?.takeIf { it.parentFile == app.shareFolder() }?.deleteRecursively() }
    }

    /** Crea il montaggio, come le altre operazioni sui file: va avanti anche uscendo dall'app, e si annulla. Poi lo apre, se intanto non si fa altro. */
    fun make() {
        val f = found ?: return
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        found = null
        val studio = model.studio
        // da lì si vede a che punto è
        if (studio.open == null) model.videoEditor.listOpen = true
        app.files.start(UiText(R.string.projectimport_making, f.name)) { progress ->
            try {
                val media = ExchangeMedia(app)
                val volume = Environment.getExternalStorageDirectory()
                val made = ProjectArrival(videos, FileOperations({ volume }), media::info, File(app.filesDir, "video-projects/missing")).bring(f.import, f.name, progress, studio.projects::save)
                made.folder?.let { folder -> MediaScannerConnection.scanFile(app, folder.listFiles().orEmpty().map { it.path }.toTypedArray(), null, null) }
                app.scope.launch(Dispatchers.Main) { arrived(made) }
                null
            } finally {
                forget(f)
            }
        }
    }

    private fun arrived(made: Arrived) {
        if (made.notes.isNotEmpty() || made.missing.isNotEmpty() || made.unreadable.isNotEmpty()) reports[made.project.id] = made
        val studio = model.studio
        if (studio.open == null && studio.camera == null && !model.busy && model.videoEditor.listOpen) studio.open = made.project.id
        else app.files.say(Notice(UiText(R.string.projectimport_made, made.project.name)))
    }
}
