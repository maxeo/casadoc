package net.maxeo.casadoc.ui.files

import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.Arrival
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.RemoteTransfer
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException

/** Dov'è finito quello che si è salvato: [shown] per dirlo, [file] se è sul telefono; [rescued] se il collegamento non rispondeva ed è finito in Download. */
class Delivered(val shown: String, val file: File? = null, val rescued: Boolean = false)

/**
 * L'unica strada per scrivere nel posto scelto col selettore. Sul telefono con [NewPlace.Phone.create]: il file compare solo intero e un nome
 * già preso non si tocca. Verso Download, senza l'accesso ai file, con MediaStore; verso un collegamento con [RemoteTransfer], dopo averlo
 * preparato intero in [work]. Lì un nome già preso si tiene, e il nuovo ne prende uno libero. La copia provvisoria va via sempre. Bloccante.
 */
class Delivery(private val operations: FileOperations, private val work: File, private val outside: Outside) {
    /** Quello che serve di Android e dei collegamenti; nelle prove lo fa una cartella. */
    interface Outside {
        /** La cima della memoria in cui sta [folder]. */
        fun volumeOf(folder: File): File

        fun <T> remote(account: String, block: (RemoteStore) -> T): T

        /** Mette [file], o la cartella, in Download con MediaStore; dà dove è finito. */
        fun downloads(file: File, progress: Progress): String

        /** Perché si veda subito, anche dal computer. */
        fun scan(files: Collection<File>)
    }

    /** Scrive con [write] un file [name] di circa [size] byte in [to]. Con [rescue], se il collegamento non risponde il file va in Download. */
    fun deliver(name: String, size: Long, to: SavePlace, progress: Progress, rescue: Boolean = false, write: (File) -> Unit): Delivered {
        FileNames.problem(name)?.let { throw FileProblem(it) }
        if (to is SavePlace.Phone) return phone(to.folder, name, size, write = write)
        return staged(name, size) { file ->
            write(file)
            send(file, to, progress, rescue)
        }
    }

    /** Porta [file], o una cartella con quello che ha dentro, in [to] col nome [name]; [file] resta dov'è. */
    fun deliverFile(file: File, to: SavePlace, progress: Progress, name: String = file.name, rescue: Boolean = false): Delivered {
        FileNames.problem(name)?.let { throw FileProblem(it) }
        if (to is SavePlace.Phone) return phone(to.folder, name, measure(file), file.isDirectory) { copy(file, it, progress) }
        if (file.name == name) return send(file, to, progress, rescue)
        return staged(name, measure(file)) { copy ->
            copy(file, copy, progress)
            send(copy, to, progress, rescue)
        }
    }

    private fun phone(folder: File, name: String, size: Long, isFolder: Boolean = false, write: (File) -> Unit): Delivered {
        val place = NewPlace.Phone(folder, outside.volumeOf(folder))
        val made = if (!isFolder) place.create(name, size, operations, write) else {
            if (!folder.isDirectory && !folder.mkdirs()) throw FileProblem(UiText(R.string.files_target_gone))
            operations.requireSpace(folder, size)
            operations.create(folder, name, isFolder = true, write = write)
        }
        outside.scan(made.walk().toList())
        return Delivered(folder.name, made)
    }

    private fun <T> staged(name: String, size: Long, block: (File) -> T): T {
        val stage = File(work, UUID.randomUUID().toString())
        try {
            if (!stage.mkdirs()) throw FileProblem(UiText(R.string.files_cannot_write_here))
            operations.requireSpace(stage, size)
            return block(File(stage, FileNames.clean(name)))
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun send(file: File, to: SavePlace, progress: Progress, rescue: Boolean): Delivered = when (to) {
        is SavePlace.Phone -> phone(to.folder, file.name, measure(file), file.isDirectory) { copy(file, it, progress) }
        SavePlace.Downloads -> Delivered(outside.downloads(file, progress))
        is SavePlace.Remote -> try {
            upload(file, to, progress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!rescue) throw e
            Delivered(outside.downloads(file, progress), rescued = true)
        }
    }

    private fun upload(file: File, to: SavePlace.Remote, progress: Progress): Delivered {
        val o = outside.remote(to.account) { store ->
            // la cima la sa solo il servizio, una volta collegato
            val way = to.steps.map { it.id.ifEmpty { store.root } }
            RemoteTransfer(operations, work, progress) { KEEP_BOTH }.upload(listOf(file), Arrival.Remote(store, way, to.steps.last().name), false)
        }
        if (o.cancelled) throw CancellationException()
        o.failures.firstOrNull()?.let { throw FileProblem(it.reason) }
        if (o.done == 0) throw FileProblem(UiText(R.string.files_failed))
        return Delivered(to.steps.last().name)
    }

    companion object {
        // un file che c'è già non si sovrascrive mai
        private val KEEP_BOTH = Answer(Choice.KEEP_BOTH, true)

        fun measure(file: File): Long = if (file.isDirectory) file.walk().filter { it.isFile }.sumOf { it.length() } else file.length()

        /** Copia [from], file o cartella, in [to], che non c'è ancora; si può annullare a ogni pezzo. */
        fun copy(from: File, to: File, progress: Progress) {
            val total = measure(from)
            var done = 0L
            fun one(source: File, target: File) {
                if (source.isDirectory) {
                    if (!target.isDirectory && !target.mkdirs()) throw IOException("mkdir")
                    for (c in source.listFiles().orEmpty().sortedBy { it.name }) one(c, File(target, c.name))
                    return
                }
                source.inputStream().use { input ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            progress.step(done, total, source.name)
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                        }
                        out.fd.sync()
                    }
                }
            }
            one(from, to)
        }
    }
}

/** Quello che serve a [Delivery] nell'app. */
class AppOutside(private val app: CasadocApp) : Delivery.Outside {
    private val storage = PhoneStorage(app)

    override fun volumeOf(folder: File): File = storage.volumes().map { it.root }.filter { folder.startsWith(it) }.maxByOrNull { it.path.length } ?: storage.primary

    override fun <T> remote(account: String, block: (RemoteStore) -> T): T = app.remotes.use(account, block)

    override fun downloads(file: File, progress: Progress): String {
        val resolver = app.contentResolver
        val created = ArrayList<android.net.Uri>()
        val top = if (file.isDirectory) FileNames.clean(file.name) else null
        try {
            val sources = if (file.isDirectory) file.walk().filter { it.isFile }.toList() else listOf(file)
            val total = sources.sumOf { it.length() }
            var done = 0L
            var shown = file.name
            for (f in sources) {
                val inside = if (top == null) "" else listOf(top, f.parentFile!!.relativeTo(file).invariantSeparatorsPath).filter { it.isNotEmpty() }.joinToString("/")
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                    // con un tipo generico il nome resta com'è
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, listOf(Environment.DIRECTORY_DOWNLOADS, inside).filter { it.isNotEmpty() }.joinToString("/"))
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("non creato")
                created += uri
                (resolver.openOutputStream(uri, "w") ?: throw IOException("non scritto")).use { out ->
                    f.inputStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            progress.step(done, total, f.name)
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                        }
                    }
                }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                // se il nome c'era già Android ne ha dato un altro
                if (top == null) shown = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: f.name
            }
            return "${Environment.DIRECTORY_DOWNLOADS}/${top ?: shown}"
        } catch (e: Throwable) {
            // niente resti a metà
            for (u in created.asReversed()) runCatching { resolver.delete(u, null, null) }
            throw e
        }
    }

    override fun scan(files: Collection<File>) = storage.scan(files)
}

/** La [Delivery] dell'app. */
fun CasadocApp.delivery(): Delivery = AppOutside(this).let { Delivery(FileOperations(it::volumeOf), remoteWork(), it) }
