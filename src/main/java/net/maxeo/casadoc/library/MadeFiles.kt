package net.maxeo.casadoc.library

import net.maxeo.casadoc.files.entries
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Le immagini che l'editor video fa per un progetto: fermi, foto modificate, ritagli. Stanno in `shots/made` e un progetto le cita come gli altri suoi file.
 * Nascono solo con [make], e nessuno le elimina a mano: due progetti possono avere la stessa, e annullando può servire ancora. Se ne occupa [tidy].
 */
class MadeFiles(private val library: Library) {
    /** Appena fatte: finché non si è visto un progetto che le cita, non averne nessuno non vuol dire che non servono. */
    private val fresh = ConcurrentHashMap.newKeySet<String>()
    private val holders = CopyOnWriteArrayList<() -> Collection<File>>()

    /** Una nuova, con dentro quello che scrive [write]: prende il suo nome solo intera. */
    fun make(extension: String, write: (File) -> Unit): File {
        require(EXTENSION.matches(extension))
        val folder = checkNotNull(library.projects).made
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cartella dei file fatti")
        val name = UUID.randomUUID().toString()
        val aside = File(folder, "$name.part")
        val file = File(folder, "$name.$extension")
        fresh += aside.name
        fresh += file.name
        try {
            write(aside)
            if (aside.length() == 0L) throw IOException("file vuoto")
            RandomAccessFile(aside, "rw").use { it.fd.sync() }
            if (!aside.renameTo(file)) throw IOException("file non messo al suo posto")
            return file
        } catch (e: Throwable) {
            aside.delete()
            fresh -= file.name
            throw e
        } finally {
            fresh -= aside.name
        }
    }

    /** Finché non si chiude quello che restituisce, quelle che dà [files] non si toccano: i passi da annullare, i pezzi copiati. */
    fun hold(files: () -> Collection<File>): AutoCloseable {
        holders += files
        return AutoCloseable { holders -= files }
    }

    /** Mentre [block] legge i file di un progetto, per esempio esportandolo, non se ne toglie nessuna. */
    fun <T> using(block: () -> T): T = checkNotNull(library.projects).reading(block)

    /** I [files] sono entrati nel loro documento: chi li usa ha la copia di lì. */
    fun entered(files: Collection<File>) {
        val own = files.filter { it.parentFile == library.projects?.made }
        if (own.isEmpty()) return
        own.forEach { fresh -= it.name }
        tidy()
    }

    /** Quello che si stava facendo coi [files] non è andato in porto: se non li cita nessuno se ne vanno subito. */
    fun unused(files: Collection<File>) {
        files.forEach { fresh -= it.name }
        tidy()
    }

    /** Toglie quelle che non cita più nessuno. Se qualcosa non si legge non toglie niente: si riprova la prossima volta. Bloccante. */
    fun tidy() {
        val place = library.projects ?: return
        try {
            library.atomically {
                // di un ripristino rimasto a metà ci sono già i file, e non ancora i progetti
                if (Files.exists(library.restored.toPath()) || Files.notExists(place.made.toPath())) return@atomically
                place.changing {
                    // prima l'elenco: una fatta da adesso in poi non c'è
                    val all = place.made.entries().filter { it.isFile }
                    if (all.isEmpty()) return@changing
                    val new = HashSet(fresh)
                    val names = all.mapTo(HashSet()) { it.name }
                    // prima le bozze dell'editor di foto, perché da lì si passa al montaggio e mai il contrario; l'editor due volte: intanto un progetto può passare
                    // dal disco all'editor, o tornare indietro
                    val cited = place.drafted(names) + held() + place.citing(names) + held()
                    for (f in all) if (f.name !in cited && f.name !in new) f.delete()
                    fresh -= cited
                }
            }
        } catch (e: IOException) {
            return
        }
    }

    private fun held(): Set<String> = holders.flatMapTo(HashSet()) { all -> all().map { it.name } }

    private companion object {
        val EXTENSION = Regex("[a-z0-9]{1,10}")
    }
}
