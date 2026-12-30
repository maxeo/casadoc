package net.maxeo.casadoc.books

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.files.Unfinished
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.book.BookPage
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Quello che si è letto di un file di libro: si tiene nella cache finché il file non cambia. */
class Scanned(
    val path: String, val size: Long, val modified: Long, val key: String, val title: String, val author: String,
    val audio: Boolean, val cover: Boolean, val document: String? = null, val folder: String? = null,
    /** Ha dentro anche l'audio. */
    val narrated: Boolean = false,
)

/**
 * Lo scaffale: i libri in Documenti e sul telefono, senza spostarli né copiarli, e gli audiolibri aggiunti a mano. Titoli, autori e
 * copertine si leggono in sottofondo e si tengono in una cache privata, così lo scaffale si apre subito; al giro dopo si rilegge solo
 * quello che è cambiato.
 */
class ShelfScan(private val app: CasadocApp, private val store: BookStore) {
    private val folder = File(app.cacheDir, "books")
    private val cache = File(folder, "shelf.json")
    private val covers = File(folder, "covers")
    private val tried = Unfinished(File(folder, "tried"), "${BuildConfig.VERSION_CODE}")

    /** null finché non si è letta la cache. */
    var books by mutableStateOf<List<ShelfBook>?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set

    /** Quanto ci ha messo la cache ad arrivare sullo schermo, in millisecondi: per le prove. */
    var shownIn = 0L
        private set

    private var scanned: List<Scanned> = emptyList()
    private var job: Job? = null

    fun coverOf(key: String) = File(covers, "$key.jpg")

    private var again = false

    fun refresh() {
        if (job?.isActive == true) {
            again = true
            return
        }
        again = false
        job = app.scope.launch {
            val began = System.nanoTime()
            if (books == null) {
                scanned = withContext(Dispatchers.IO) { readCache() }
                publish()
                shownIn = (System.nanoTime() - began) / 1_000_000
            }
            scanning = true
            try {
                withContext(Dispatchers.IO) { scan() }
            } catch (e: IOException) {
                AppLog.warning(TAG, LogEvent.BOOK_SHELF, e)
            } finally {
                scanning = false
            }
            publish()
            if (again) {
                job = null
                refresh()
            }
        }
    }

    /** Il ricordo di un libro è cambiato (avanzamento, collegamenti): si rifà l'elenco senza rileggere i file. */
    fun changed() {
        if (books != null) app.scope.launch { publish() }
    }

    private suspend fun publish() {
        val list = withContext(Dispatchers.IO) { combine(scanned, store.all()) }
        books = list
    }

    /** Lo scaffale da quello che si è letto e da quello che si ricorda. */
    private fun combine(found: List<Scanned>, records: Map<String, BookRecord>): List<ShelfBook> {
        // un audio collegato a un libro sta con lui, non da solo
        val linked = records.values.filter { !it.own }.flatMap { it.audio?.files.orEmpty() }.toSet()
        return found.distinctBy { it.key }.filter { !it.audio || it.path !in linked || records[it.key]?.own == true }.map { s ->
            val r = records[s.key]
            val kind = when {
                s.audio -> BookKind.LISTEN
                r?.audio != null || s.narrated -> BookKind.BOTH
                else -> BookKind.READ
            }
            ShelfBook(s.key, s.title, s.author, s.path, kind, coverOf(s.key).takeIf { s.cover }?.path, r?.progress ?: 0.0, r?.opened ?: 0, s.document, s.folder, r?.chapterTitle.orEmpty())
        }
    }

    // ---------------------------------------------------------------- lettura dei file

    private suspend fun scan() {
        val known = scanned.associateBy { it.path }
        val out = ArrayList<Scanned>()
        val candidates = ArrayList<Candidate>()
        // Documenti: le voci che sono file di libri
        for (d in runCatching { app.library.list() }.getOrDefault(emptyList())) {
            val f = d.file ?: continue
            if (Books.isText(f.name) || FileTypes.extensionOf(f.name) in AudioBook.EXTENSIONS) candidates += Candidate(f, d.id, d.folder)
        }
        // il telefono, se si può leggere
        val storage = PhoneStorage(app)
        if (storage.granted()) for (v in storage.volumes()) walk(v.root) { candidates += Candidate(it, null, null) }
        // gli audiolibri aggiunti a mano
        for ((key, r) in store.all()) if (r.own) r.audio?.files?.firstOrNull()?.let { candidates += Candidate(File(it), null, null, key, r.audio.files.size > 1) }
        var fresh = 0
        var saved = System.nanoTime()
        for (c in candidates.distinctBy { it.file.path }) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val f = c.file
            val size = f.length()
            val modified = f.lastModified()
            if (size <= 0) continue
            val old = known[f.path]
            val read = if (old != null && old.size == size && old.modified == modified && (c.key == null || old.key == c.key)) old else first(c, size, modified).also { fresh++ }
            out += Scanned(read.path, read.size, read.modified, read.key, read.title, read.author, read.audio, read.cover, c.document, c.folder, read.narrated)
            // i primi arrivano subito sullo schermo
            if (read !== old && fresh % 25 == 0) {
                scanned = out + rest(out)
                withContext(Dispatchers.Main) { publish() }
            }
            // se l'app si chiude prima della fine non si ricomincia da capo
            if (read !== old && System.nanoTime() - saved > SAVE_EVERY) {
                writeCache(out + rest(out))
                saved = System.nanoTime()
            }
        }
        scanned = out
        writeCache(out)
    }

    // quello che si sapeva già dei file non ancora guardati
    private fun rest(out: List<Scanned>): List<Scanned> {
        val done = out.mapTo(HashSet()) { it.path }
        return scanned.filter { it.path !in done }
    }

    /** Un file nuovo o cambiato: se non finisce mai di leggersi, o fa cadere l'app, resta sullo scaffale col suo nome e non si riprova. */
    private suspend fun first(c: Candidate, size: Long, modified: Long): Scanned {
        val key = Integer.toHexString(c.file.path.hashCode()) + "-$size-$modified"
        if (!tried.begin(key)) return unreadable(c, size, modified)
        return try {
            Unfinished.within(MAX_READING) { read(c, size, modified) }
        } catch (e: IOException) {
            unreadable(c, size, modified)
        } finally {
            // adesso lo ricorda la cache
            tried.end(key, failed = false)
        }
    }

    private fun unreadable(c: Candidate, size: Long, modified: Long) = unreadable(c.file, size, modified).let {
        if (AudioBook.isAudio(c.file.name)) Scanned(it.path, size, modified, c.key ?: Books.audioKey(listOf(c.file)), it.title, "", true, false) else it
    }

    private class Candidate(val file: File, val document: String?, val folder: String?, val key: String? = null, val many: Boolean = false)

    private fun read(c: Candidate, size: Long, modified: Long): Scanned {
        val f = c.file
        if (AudioBook.isAudio(f.name)) {
            val key = c.key ?: Books.audioKey(listOf(f))
            var title = ""
            var author = ""
            var picture: ByteArray? = null
            try {
                MediaMetadataRetriever().use { r ->
                    r.setDataSource(f.path)
                    val album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
                    val own = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                    // di un audiolibro in più file il titolo è quello dell'album
                    title = (if (c.many || FileTypes.extensionOf(f.name) in AudioBook.EXTENSIONS) album ?: own else own ?: album).orEmpty()
                    author = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty()
                    picture = r.embeddedPicture
                }
            } catch (e: Exception) {
                // senza tag resta il nome
            }
            if (picture == null) picture = f.parentFile?.listFiles()?.firstOrNull { it.isFile && it.nameWithoutExtension.lowercase() in setOf("cover", "folder", "copertina") && it.extension.lowercase() in setOf("jpg", "jpeg", "png") }
                ?.takeIf { it.length() < MAX_COVER }?.readBytes()
            val shown = title.trim().ifEmpty { if (c.many) f.parentFile?.name.orEmpty() else f.nameWithoutExtension }
            return Scanned(f.path, size, modified, key, shown.take(MAX_NAME), author.trim().take(MAX_NAME), true, picture?.let { writeCover(key, it) } == true)
        }
        return try {
            Readers.open(f, f.name).use { source ->
                val book = (source as? BookPage)?.book ?: return@use unreadable(f, size, modified)
                val key = BookStore.keyOf(book.id)
                val bytes = book.cover?.removePrefix("res/")?.let { runCatching { source.resource(it)?.bytes }.getOrNull() }
                Scanned(f.path, size, modified, key, book.title.ifBlank { f.nameWithoutExtension }.take(MAX_NAME), book.author.take(MAX_NAME), false, bytes?.let { writeCover(key, it) } == true, narrated = book.narration != null)
            }
        } catch (e: Exception) {
            unreadable(f, size, modified)
        } catch (e: OutOfMemoryError) {
            unreadable(f, size, modified)
        }
    }

    // si vede lo stesso: aprendolo si saprà perché non si legge
    private fun unreadable(f: File, size: Long, modified: Long) = Scanned(f.path, size, modified, BookStore.keyOf("file:${f.path}"), f.nameWithoutExtension, "", false, false)

    /** La copertina, piccola, nella cache; vero se c'è. */
    private fun writeCover(key: String, bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= COVER_WIDTH) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val height = (decoded.height.toLong() * COVER_WIDTH / decoded.width).toInt().coerceIn(1, COVER_WIDTH * 3)
        val small = if (decoded.width > COVER_WIDTH) Bitmap.createScaledBitmap(decoded, COVER_WIDTH, height, true) else decoded
        return try {
            covers.mkdirs()
            val target = coverOf(key)
            val temp = File(target.path + ".part")
            temp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            temp.renameTo(target)
        } catch (e: IOException) {
            false
        } finally {
            if (small !== decoded) small.recycle()
            decoded.recycle()
        }
    }

    /** I file di libri e gli `.m4b` sotto [root]: fuori i nascosti, i cestini, `Android/data` e `Android/obb`. */
    private fun walk(root: File, found: (File) -> Unit) {
        val top = root.toPath()
        try {
            Files.walkFileTree(top, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                    val f = dir.toFile()
                    return if (dir != top && (f.name.startsWith('.') || Trash.owns(f) || Trash.isSystem(f) || FileTree.isReserved(f))) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                    val name = file.fileName.toString()
                    if (a.isRegularFile && !name.startsWith('.') && (Books.isText(name) || FileTypes.extensionOf(name) in AudioBook.EXTENSIONS)) found(file.toFile())
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE
            })
        } catch (e: IOException) {
            // una memoria tolta mentre si guarda
        }
    }

    // ---------------------------------------------------------------- cache

    private fun readCache() = readCache(cache)
    private fun writeCache(list: List<Scanned>) = writeCache(cache, list)

    companion object {
        /**
         * Toglie dallo scaffale, dalle copertine e da [store] i libri che entrano in cassaforte, anche letti quando avevano un altro nome; [folder]
         * è la cartella della cache.
         */
        fun forget(folder: File, store: BookStore, files: List<File>) {
            tidy(folder)
            val owners = files.map { Library.ownerIn(it.path) }.toSet()
            val cache = File(folder, "shelf.json")
            val known = readCache(cache)
            val (gone, others) = known.partition { Library.ownerIn(it.path) in owners }
            if (gone.isNotEmpty()) writeCache(cache, others)
            // uno mai passato dallo scaffale può essere stato letto lo stesso
            val read = files.filter { f -> gone.none { it.path == f.path } && f.isFile }.mapNotNull { f ->
                if (AudioBook.isAudio(f.name)) Books.audioKey(listOf(f)) else if (Books.isText(f.name)) runCatching { Readers.open(f, f.name).use { (it as? BookPage)?.book?.id?.let(BookStore::keyOf) } }.getOrNull() else null
            }
            for (key in gone.map { it.key } + read) {
                store.remove(key)
                File(folder, "covers/$key.jpg").delete()
                File(folder.parentFile, "books-audio").listFiles { f -> f.name.startsWith(key) }?.forEach { it.deleteRecursively() }
            }
        }

        /** Butta le copertine di nessuno: un audiolibro che cambia nome ne ha una nuova. Quelle più nuove della cache sono di un giro non finito. */
        fun tidy(folder: File) {
            val cache = File(folder, "shelf.json")
            val written = cache.lastModified()
            val known = readCache(cache).mapTo(HashSet()) { "${it.key}.jpg" }
            File(folder, "covers").listFiles { f -> f.name !in known && f.lastModified() < written }?.forEach { it.delete() }
        }

        private fun readCache(cache: File): List<Scanned> {
            val items = try {
                if (cache.length() > MAX_CACHE) emptyList() else (Json.parse(cache.readText()) as? JsonArray)?.items.orEmpty()
            } catch (e: OutOfMemoryError) {
                emptyList()
            } catch (e: IOException) {
                emptyList()
            } catch (e: JsonException) {
                emptyList()
            }
            return items.mapNotNull { v ->
                val o = v as? JsonObject ?: return@mapNotNull null
                fun long(n: String) = (o[n] as? JsonNumber)?.let { runCatching { it.raw.toLong() }.getOrNull() }
                // la cache di prima non diceva se c'è l'audio dentro: quegli epub si rileggono
                val path = o["p"].text ?: return@mapNotNull null
                Scanned(path, if (o["n"] == null && FileTypes.extensionOf(path) == "epub") -1 else long("s") ?: 0, long("m") ?: 0, o["k"].text ?: return@mapNotNull null, o["t"].text.orEmpty().take(MAX_NAME), o["a"].text.orEmpty().take(MAX_NAME),
                    (o["u"] as? JsonBool)?.value == true, (o["c"] as? JsonBool)?.value == true, o["d"].text, o["f"].text, (o["n"] as? JsonBool)?.value == true)
            }
        }

        private fun writeCache(cache: File, list: List<Scanned>) {
            try {
                cache.parentFile?.mkdirs()
                val temp = File(cache.path + ".part")
                temp.writeText(Json.compact(JsonArray(list.map { s ->
                    JsonObject("p" to JsonText(s.path), "s" to JsonNumber(s.size), "m" to JsonNumber(s.modified), "k" to JsonText(s.key), "t" to JsonText(s.title), "a" to JsonText(s.author),
                        "u" to JsonBool(s.audio), "c" to JsonBool(s.cover), "d" to s.document?.let(::JsonText), "f" to s.folder?.let(::JsonText), "n" to JsonBool(s.narrated))
                })))
                temp.renameTo(cache)
            } catch (e: IOException) {
                // la prossima volta si rilegge tutto
            }
        }

        private const val TAG = "CasadocBooks"
        private const val COVER_WIDTH = 300
        private const val MAX_NAME = 300
        private const val MAX_CACHE = 32L shl 20
        private const val SAVE_EVERY = 5_000_000_000L

        /** Per un libro, in millisecondi. */
        private const val MAX_READING = 60_000L
        private const val MAX_COVER = 8L shl 20
    }
}
