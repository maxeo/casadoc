package net.maxeo.casadoc

import android.provider.MediaStore
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.books.NarratedBook
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Le miniature e gli ascolti preparati se ne vanno col loro file: quando non c'è più, e quando si chiude la cartella col lucchetto in cui sta. Il
 * nome di una miniatura comincia con un'impronta di chi è, che non si può rileggere: qui si tiene di chi è ognuna, finché c'è.
 */
class CacheTraces(private val app: CasadocApp) {
    private val list = File(app.cacheDir, "thumbnail-owners")
    private val audio = File(app.cacheDir, "audio")
    private val books = File(app.cacheDir, "books-audio")

    /** Per impronta, l'id del documento o il percorso del file del telefono. */
    private val owners by lazy { read() }

    private val asked = MutableStateFlow(0)
    @Volatile private var waiting = false

    /** Da adesso. Dal thread principale. */
    fun follow() {
        app.scope.launch {
            merge(app.revision, app.files.revision, asked).conflate().collect {
                try {
                    withContext(Dispatchers.IO) { tidy() }
                } catch (e: IOException) {
                    // una cache: al prossimo giro si riprova
                    AppLog.warning(TAG, LogEvent.FILE_IO, e)
                } catch (e: RuntimeException) {
                    AppLog.warning(TAG, LogEvent.FILE_IO, e)
                }
                // mentre si lavora su tanti file basta ogni tanto
                delay(1000)
            }
        }
    }

    /** Un ascolto è finito: la sua copia, se la cartella intanto si è chiusa, aspettava solo lui. */
    fun released() {
        if (waiting) asked.value++
    }

    // ---------------------------------------------------------------- di chi sono

    /** Prima di scrivere una miniatura di [owner], che viene da [of]. Bloccante. */
    @Synchronized fun keep(owner: String) {
        if (owner in owners) return
        add(mapOf(owner to (seen[owner] ?: return)))
    }

    /** Se di [owner] si può tenere qualcosa: c'è ancora, e non è chiuso. Bloccante. */
    fun stays(owner: String): Boolean {
        val name = synchronized(this) { owners[owner] } ?: seen[owner] ?: return true
        return Places().have(name) && !shut(name)
    }

    private fun add(more: Map<String, String>) = try {
        DataOutputStream(FileOutputStream(list, true).buffered()).use { out -> more.values.forEach(out::writeUTF) }
        owners += more
    } catch (e: IOException) {
        AppLog.warning(TAG, LogEvent.FILE_IO, e)
    }

    private fun read(): HashMap<String, String> {
        val out = HashMap<String, String>()
        if (list.isFile) try {
            DataInputStream(list.inputStream().buffered()).use { while (true) it.readUTF().let { name -> out[hash(name)] = name } }
        } catch (e: EOFException) {
            // finito
        } catch (e: IOException) {
            AppLog.warning(TAG, LogEvent.FILE_IO, e)
        }
        return out
    }

    @Synchronized private fun drop(gone: Set<String>) {
        if (!owners.keys.removeAll(gone)) return
        val temp = File(list.path + ".part")
        DataOutputStream(temp.outputStream().buffered()).use { out -> owners.values.forEach(out::writeUTF) }
        if (!temp.renameTo(list)) throw IOException("elenco non scritto")
    }

    /** Quelle fatte prima che se ne tenesse il conto: si cercano fra i documenti e fra i file del telefono, per non rifarle tutte. */
    private fun earlier(unknown: Set<String>, binned: List<File>): Map<String, String> {
        val out = HashMap<String, String>()
        fun found(name: String) = hash(name).let { if (it in unknown) out[it] = name }
        app.library.home("x").parentFile!!.list()?.forEach(::found)
        for (b in binned) (b.resolve(DOCUMENTS).list().orEmpty().asList() + b.name).forEach(::found)
        if (out.size < unknown.size && PhoneStorage(app).granted()) {
            val path = MediaStore.Files.FileColumns.DATA
            app.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(path), null, null, null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let(::found) }
        }
        return out
    }

    // ---------------------------------------------------------------- che cosa resta

    /** Dove può stare un file, guardato una volta per giro. */
    private inner class Places {
        val binned by lazy { app.library.trash.listFiles().orEmpty().asList() }
        private val roots by lazy { PhoneStorage(app).let { s -> if (s.granted()) s.volumes().map { it.root } else emptyList() } }

        /** Anche nel Cestino, da solo o con la sua cartella. Di una scheda tolta, o senza il permesso, non si sa: il file può esserci ancora. */
        fun have(name: String): Boolean {
            if (name.startsWith("/")) return File(name).let { f -> f.exists() || !f.startsWith(app.dataDir) && roots.none(f::startsWith) }
            return app.library.home(name).isDirectory || binned.any { it.name == name || it.resolve("$DOCUMENTS/$name").isDirectory }
        }
    }

    private fun shut(name: String) = app.lock.run { if (name.startsWith("/")) shut(File(name)) else shut(name) }

    /** Toglie quello dei file che non ci sono più o che sono chiusi, e quello di cui non si sa di chi è. */
    internal suspend fun tidy() {
        val places = Places()
        val made = Thumbnails.owners(app)
        val known = synchronized(this) {
            val unknown = made - owners.keys
            if (unknown.isNotEmpty()) earlier(unknown, places.binned).let { if (it.isNotEmpty()) add(it) }
            HashMap(owners)
        }
        val gone = known.filterValues { !places.have(it) || shut(it) }.keys
        // una nata adesso non è fra quelle guardate
        Thumbnails.forget(app, gone + (made - known.keys))
        if (gone.isNotEmpty()) drop(gone)

        waiting = false
        suspend fun over(file: File) = Library.ownerIn(file.path).let { !places.have(it) || shut(it) && !used(file) }
        SeekableAudio.drop(SeekableAudio.sources(audio).filter { over(it) }.toSet(), audio)
        NarratedBook.drop(NarratedBook.sources(books).filter { over(it) }.toSet(), books)
    }

    /** Lo si sta ascoltando: resta fino alla fine, come l'ascolto. */
    private suspend fun used(file: File) = withContext(Dispatchers.Main) {
        app.player.run { file == this@run.file && state.value.key != null } || app.fileAudio.state.value.file == file || app.books.session?.path == file.path
    }.also { if (it) waiting = true }

    companion object {
        private const val TAG = "CasadocCache"

        // dove il Cestino tiene i documenti di una cartella
        private const val DOCUMENTS = "documents"

        private val seen = LruCache<String, String>(5000)

        /** L'impronta di chi è [file]: il suo documento, che resta lo stesso anche se cambia nome, o il suo percorso. Non legge niente. */
        fun of(file: File): String = Library.ownerIn(file.path).let { name -> hash(name).also { seen.put(it, name) } }

        private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
