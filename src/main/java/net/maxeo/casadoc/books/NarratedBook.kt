package net.maxeo.casadoc.books

import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.view.book.BookNarration
import net.maxeo.casadoc.view.book.NarratedText
import java.io.File
import java.io.IOException

/**
 * L'audiolibro che sta dentro un epub, coi tempi del testo. Il lettore audio vuole dei file: quelli del libro si copiano in una cartella
 * della cache la prima volta che si ascolta, e ci restano finché non si ascolta un altro libro così.
 */
object NarratedBook {
    private const val FROM = "from"

    /** Bloccante: prepara l'audio in [root], nella cartella [key], che ricorda il libro [source]; [duration] legge quanto dura un file. Null se non c'è niente da sentire. */
    fun load(narration: BookNarration, titles: List<String>, root: File, key: String, source: File? = null, duration: (File) -> Double = AudioBook::duration): AudioBook? {
        val texts = narration.texts().filter { narration.size(it.audio) > 0 }
        val names = texts.map { it.audio }.distinct()
        if (names.isEmpty()) return null
        val folder = File(root, key)
        synchronized(this) {
            root.listFiles().orEmpty().filter { it.name != key }.forEach { it.deleteRecursively() }
            folder.mkdirs()
            source?.let { File(folder, FROM).writeText(it.path) }
            val files = names.mapIndexed { i, n -> File(folder, "$i." + n.substringAfterLast('/').substringAfterLast('.', "mp3").filter { it.isLetterOrDigit() }.take(5)) }
            val left = names.indices.filter { files[it].length() != narration.size(names[it]) }
            if (left.sumOf { narration.size(names[it]) } > folder.usableSpace - CasadocReader.RESERVE) throw FileProblem(UiText(R.string.common_no_space_on_phone))
            for (i in left) copy(narration, names[i], files[i])
            return book(texts, names, files, files.map(duration), titles)
        }
    }

    /** La cartella di [file], col libro che si riconosce da [book]. */
    fun key(book: String, file: File) = "$book-${file.length()}-${file.lastModified()}"

    /** Toglie da [root] l'audio copiato da [file], che dev'esserci ancora. */
    fun forget(file: File, root: File) {
        val end = key("", file)
        root.listFiles().orEmpty().filter { it.name.endsWith(end) }.forEach { it.deleteRecursively() }
    }

    /** I libri di cui c'è l'audio. */
    fun sources(root: File): List<File> = root.listFiles().orEmpty().mapNotNull(::source)

    /** Toglie l'audio di [files], e quello che non dice di chi è. */
    fun drop(files: Set<File>, root: File) = synchronized(this) {
        root.listFiles().orEmpty().filter { f -> source(f).let { it == null || it in files } }.forEach { it.deleteRecursively() }
    }

    private fun source(folder: File) = File(folder, FROM).takeIf { it.isFile }?.let { File(it.readText()) }

    private fun copy(narration: BookNarration, name: String, target: File) {
        val part = File(target.path + ".part")
        try {
            val source = narration.open(name) ?: throw IOException("manca una traccia")
            source.use { from -> part.outputStream().use { from.copyTo(it) } }
            if (!part.renameTo(target)) throw IOException("traccia non scritta")
        } finally {
            part.delete()
        }
    }

    /** Le parti da sentire: una per ogni pezzo di fila dello stesso capitolo nello stesso file. */
    internal fun book(texts: List<NarratedText>, names: List<String>, files: List<File>, durations: List<Double>, titles: List<String>): AudioBook {
        class Part(val chapter: Int, val file: Int, val start: Double, var end: Double)
        val parts = ArrayList<Part>()
        val cues = List(files.size) { ArrayList<Cue>() }
        val index = names.withIndex().associate { (i, n) -> n to i }
        for (t in texts) {
            val file = index.getValue(t.audio)
            val end = t.end ?: maxOf(t.start, durations[file])
            val last = parts.lastOrNull()
            if (last != null && last.chapter == t.chapter && last.file == file && t.start >= last.start) last.end = maxOf(last.end, end) else parts += Part(t.chapter, file, t.start, end)
            if (t.text.isNotBlank()) cues[file] += Cue(t.start, end, t.text)
        }
        // la parte che suona si cerca per tempo dentro il file
        parts.sortWith(compareBy({ it.file }, { it.start }))
        val sections = parts.map { AudioSection(it.file, it.start, it.end, titles.getOrNull(it.chapter).orEmpty()) }
        return AudioBook(files, durations, sections, cues.map { c -> c.sortedBy { it.start } }, parts.map { it.chapter })
    }
}
