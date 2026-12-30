package net.maxeo.casadoc

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.ReadyItem
import net.maxeo.casadoc.studio.ReadyReader
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.vault.VaultShares
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.ready.Alike
import net.maxeo.casadoc.video.ready.Choices
import net.maxeo.casadoc.video.ready.Material
import net.maxeo.casadoc.video.ready.ReadyVideo
import net.maxeo.casadoc.video.ready.Song
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** Il video che si sta preparando: quello che si è letto, le scelte, e il montaggio che ne viene. */
class ReadySession(val files: List<File>) {
    /** Quanti si sono letti; null quando ha finito. */
    var reading by mutableStateOf<Int?>(0)
        internal set
    var materials by mutableStateOf(emptyList<Material>())
        internal set

    /** I nomi di quelli che non si aprono. */
    var lost by mutableStateOf(emptyList<String>())
        internal set

    /** Le foto lasciate fuori perché quasi uguali a un'altra, e i video troppo corti. */
    var alike by mutableStateOf(0)
        internal set
    var short by mutableStateOf(0)
        internal set

    var choices by mutableStateOf(Choices(ReadyVideo.LENGTHS[1], VideoShape.VERTICAL))
        internal set
    var music by mutableStateOf<Song?>(null)
        internal set

    /** Si sta ascoltando la musica scelta. */
    var listening by mutableStateOf(false)
        internal set

    /** Il montaggio delle ultime scelte, e quanti non ci stanno. */
    var project by mutableStateOf<VideoProject?>(null)
        internal set
    var left by mutableStateOf(0)
        internal set

    /** Qualcosa è stato cambiato a mano: chiudendo si chiede. */
    var touched by mutableStateOf(false)
        internal set

    internal val id = VideoProjects.newId()

    /** Le foto messe sul loro sfondo, per file e forma: rifacendo il video non si rifanno. */
    internal val backdrops = ConcurrentHashMap<Pair<File, VideoShape>, File>()
}

/** «Crea un video»: legge le foto e i video scelti, ascolta la musica, e tiene pronto il montaggio per guardarlo e aprirlo nell'editor. */
class ReadyMaking(private val model: AppViewModel) {
    private val app = model.app
    private val sources = Sources(app)

    var session by mutableStateOf<ReadySession?>(null)
        private set

    private var reading: Job? = null
    private var making: Job? = null
    private var listening: Job? = null
    private var saving: Job? = null
    private var holding: AutoCloseable? = null

    /** Comincia coi file scelti. */
    fun start(uris: List<Uri>) {
        if (uris.isEmpty() || session != null) return
        // una foto o un video della Cassaforte non esce da lì
        if (uris.any { VaultShares.isOurs(app, it) }) return model.say(UiText(R.string.vault_items_already_inside))
        val lost = ArrayList<String>()
        val files = uris.mapNotNull { uri ->
            val own = uri.takeIf { it.scheme == "file" || it.authority == "${app.packageName}.files" }?.path?.let(::File)?.takeIf { it.isFile }
            // un file di un'altra app non dura: il montaggio lo perderebbe
            own.also { if (it == null) lost += runCatching { model.describe(uri).first }.getOrNull() ?: uri.lastPathSegment.orEmpty() }
        }.distinct()
        if (files.isEmpty()) return model.say(UiText(R.string.ready_lost, lost.joinToString()))
        val s = ReadySession(files.take(MOST))
        s.lost = lost
        session = s
        holding = app.made.hold { s.backdrops.values + s.project?.files.orEmpty() }
        if (files.size > MOST) model.say(UiText(R.string.ready_too_many, MOST))
        reading = model.viewModelScope.launch { read(s) }
    }

    private suspend fun read(s: ReadySession) {
        val items = ArrayList<ReadyItem>()
        for ((i, file) in s.files.withIndex()) {
            // una per volta, e anche dentro un video ci si può fermare
            val item = withContext(Dispatchers.IO) {
                val job = coroutineContext
                ReadyReader(sources) { job.ensureActive() }.read(file)
            }
            if (item == null) s.lost = s.lost + file.name else items += item
            s.reading = i + 1
        }
        val (materials, alike, short) = withContext(Dispatchers.Default) {
            val extra = Alike.extra(items.mapNotNull { i -> i.print?.let { i.material.file to it } }.toMap())
            val kept = items.map { it.material }.filter { it.file !in extra }
            Triple(kept.filter(ReadyVideo::fits), extra.size, kept.count { !ReadyVideo.fits(it) })
        }
        if (s.lost.isNotEmpty()) model.say(UiText(R.string.ready_lost, s.lost.joinToString()))
        if (materials.isEmpty()) {
            if (s.lost.isEmpty()) model.say(UiText(R.string.ready_nothing))
            return close()
        }
        s.materials = materials
        s.alike = alike
        s.short = short
        s.choices = s.choices.copy(length = ReadyVideo.usualLength(materials), shape = ReadyVideo.usualShape(materials))
        s.reading = null
        remake(s)
    }

    /** Cambia le scelte: il montaggio si rifà subito. */
    fun choose(change: (Choices) -> Choices) {
        val s = session ?: return
        val next = change(s.choices)
        if (next == s.choices) return
        s.choices = next
        s.touched = true
        remake(s)
    }

    fun again() = choose { it.copy(variant = it.variant + 1) }

    /** La musica scelta: si ascolta per trovarne il ritmo. */
    fun music(uri: Uri) {
        val s = session ?: return
        if (VaultShares.isOurs(app, uri)) return model.say(UiText(R.string.vault_items_already_inside))
        val file = uri.path?.let(::File)?.takeIf { it.isFile }
        val name = file?.name ?: uri.lastPathSegment.orEmpty()
        listening?.cancel()
        s.listening = true
        listening = model.viewModelScope.launch {
            try {
                val song = file?.let { f ->
                    withContext(Dispatchers.IO) {
                        val job = coroutineContext
                        ReadyReader(sources) { job.ensureActive() }.song(f)
                    }
                }
                if (song == null) model.say(UiText(R.string.studio_no_audio, name)) else {
                    s.music = song
                    s.touched = true
                    remake(s)
                }
            } finally {
                s.listening = false
            }
        }
    }

    fun removeMusic() {
        val s = session ?: return
        listening?.cancel()
        s.listening = false
        s.music = null
        s.touched = true
        remake(s)
    }

    private fun remake(s: ReadySession) {
        if (s.reading != null) return
        making?.cancel()
        making = model.viewModelScope.launch {
            // scrivendo il titolo le lettere arrivano a raffica
            delay(250)
            val choices = s.choices
            val music = s.music
            val name = tr(R.string.edit_video_name, longDay(LocalDate.now().toString()))
            val made = withContext(Dispatchers.IO) {
                val ready = ReadyVideo.make(s.materials, music, choices, s.id, name) ?: return@withContext null
                val backed = HashMap<File, File>()
                for (m in s.materials.filter { m -> ReadyVideo.needsBackdrop(m, choices.shape) && ready.project.clips.any { it.file == m.file } }) {
                    ensureActive()
                    val key = m.file to choices.shape
                    val picture = s.backdrops[key]?.takeIf { it.isFile } ?: try {
                        app.made.make("jpg") { ReadyReader.backdrop(m.file, choices.shape, it) }.also { s.backdrops[key] = it }
                    } catch (e: Exception) {
                        // resta la foto com'è, tagliata ai lati
                        AppLog.error("CasadocReady", LogEvent.FILE_IO, e)
                        null
                    } catch (e: OutOfMemoryError) {
                        null
                    }
                    if (picture != null) backed[m.file] = picture
                }
                ready.project.withFiles { backed[it] ?: it } to ready.left
            } ?: return@launch
            s.project = made.first
            s.left = made.second
        }
    }

    /** Il montaggio diventa un progetto dell'editor, che si apre: lì si ritocca e si esporta. */
    fun edit() {
        val s = session ?: return
        val project = s.project ?: return
        // due tocchi di fila non fanno due progetti
        if (making?.isActive == true || saving?.isActive == true) return
        saving = model.task {
            val saved = model.videoEditor.writing { model.studio.projects.save(project.copy(id = VideoProjects.newId())) } ?: return@task
            close()
            model.studio.open = saved.id
        }
    }

    fun close() {
        reading?.cancel()
        making?.cancel()
        listening?.cancel()
        val s = session ?: return
        session = null
        holding?.close()
        holding = null
        // gli sfondi che nessun progetto usa se ne vanno subito
        val made = s.backdrops.values.toList()
        if (made.isNotEmpty()) app.scope.launch(Dispatchers.IO) { app.made.unused(made) }
    }

    companion object {
        /** Quante foto e video al massimo. */
        const val MOST = 200
    }
}
