package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * I file scaricati per guardarli, in [folder]: uno per versione, `collegamento/impronta/nome`. Oltre [limit] byte se ne vanno quelli usati
 * da più tempo, con [dispose]; [open] dice quali sono sullo schermo. Bloccante.
 */
class RemoteCache(private val folder: File, private val limit: Long = LIMIT, private val dispose: (File) -> Unit = { it.deleteRecursively() }, private val open: () -> Set<File> = { emptySet() }) {
    private fun place(account: String, e: RemoteEntry): File {
        val key = "${e.id}\n${e.version}\n${e.size}\n${e.modified}"
        return File(folder, "$account/" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) })
    }

    /** Il file scaricato, e com'era la voce in quel momento. */
    class Fetched(val file: File, val entry: RemoteEntry)

    /** [entry] sul telefono: la copia che c'è già, se è di quella versione, o una nuova. */
    fun fetch(account: String, store: RemoteStore, entry: RemoteEntry, progress: Progress): Fetched {
        // l'elenco può essere di un'ora fa: conta com'è adesso
        val now = store.entry(entry.id)
        val home = place(account, now)
        val file = File(home, FileNames.clean(entry.name))
        // senza versione, data e misura non si sa se è ancora lo stesso
        val known = now.version != null || now.modified != null && now.size != null
        if (known && file.isFile && !File(home, EDITED).exists()) {
            home.setLastModified(System.currentTimeMillis())
            return Fetched(file, now)
        }
        if (folder.usableSpace.let { it > 0 && it < (now.size ?: 0) + FileOperations.RESERVE }) throw FileProblem(UiText(R.string.common_no_space_on_phone))
        home.mkdirs()
        val part = File(home, PART)
        try {
            FileOutputStream(part).use { out ->
                store.read(entry.id).use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var done = 0L
                    while (true) {
                        progress.step(done, now.size ?: 0, entry.name)
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (now.size != null && done > now.size) break
                        out.write(buffer, 0, n)
                    }
                    if (now.size != null && done != now.size) throw RemoteException(RemoteProblem.BROKEN, "arrivati $done byte di ${now.size}")
                }
            }
            File(home, EDITED).delete()
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            part.delete()
        }
        trim(home)
        return Fetched(file, now)
    }

    /** La copia già scaricata di [entry] così com'è nell'elenco, se c'è e non è stata modificata qui; non chiede niente al servizio. */
    fun copyOf(account: String, entry: RemoteEntry): File? {
        if (entry.version == null && (entry.modified == null || entry.size == null)) return null
        val home = place(account, entry)
        return File(home, FileNames.clean(entry.name)).takeIf { it.isFile && !File(home, EDITED).exists() }
    }

    /** [file] è stato modificato qui: non è più la versione da cui viene, e la prossima volta si riscarica. */
    fun edited(file: File) {
        runCatching { File(file.parentFile, EDITED).createNewFile() }
    }

    private fun trim(keep: File) {
        val shown = open().mapNotNull { it.parentFile }.toSet()
        val all = folder.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }.map { home -> home to home.listFiles().orEmpty().sumOf { it.length() } }.sortedBy { it.first.lastModified() }
        var used = all.sumOf { it.second }
        for ((home, size) in all) {
            if (used <= limit) break
            if (home == keep || home in shown) continue
            dispose(home)
            used -= size
        }
    }

    fun forget(account: String) = dispose(File(folder, account))

    companion object {
        const val LIMIT = 500L * 1024 * 1024
        private const val PART = ".part"
        private const val EDITED = ".edited"
    }
}
