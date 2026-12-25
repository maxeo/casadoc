package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Trash
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Un file da tenere nell'indice, com'è adesso sul disco. */
class Found(val path: String, val size: Long, val modified: Long) {
    val photo get() = FileTexts.isPhoto(path.substringAfterLast('/'))

    /** Una foto ricevuta in un'altra app, come WhatsApp: ce ne sono a migliaia, e aspettano che siano lette le altre. */
    val received get() = photo && MEDIA in path.replace('\\', '/')

    private companion object {
        const val MEDIA = "/Android/media/"
    }
}

/** Che cosa l'indice sa di un file. */
class Known(val id: Long, val size: Long, val modified: Long, val state: State, val recognized: Boolean) {
    enum class State {
        /** Il testo c'è. */
        READ,

        /** Non si legge: finché non cambia non ci si riprova. */
        FAILED,

        /** Ha delle pagine che sono immagini, lette senza riconoscimento. */
        SCANNED,

        /** Si era cominciato a leggerlo: se resta scritto, l'app è caduta lì. */
        STARTED,
    }
}

/** Che cosa è cambiato sul telefono dall'ultima volta. */
class Changes(val read: List<Found>, val gone: List<Long>, val moved: Map<Long, String>, val total: Int)

object IndexScan {
    /** I file sotto [root] di cui si può cercare il testo. Fuori i nascosti, i cestini, `Android/data` e `Android/obb` e, con le [photos], quelle sotto un `.nomedia`. */
    fun walk(root: File, photos: Boolean, check: () -> Unit, visit: (Found) -> Unit) {
        val top = root.toPath()
        // la cartella più alta col suo `.nomedia`: da lì in giù niente foto
        var silent: Path? = null
        Files.walkFileTree(top, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                check()
                val f = dir.toFile()
                if (dir != top && (f.name.startsWith('.') || Trash.owns(f) || Trash.isSystem(f) || FileTree.isReserved(f))) return FileVisitResult.SKIP_SUBTREE
                if (photos && silent == null && File(f, ".nomedia").exists()) silent = dir
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                val name = file.fileName.toString()
                if (!a.isRegularFile || name.startsWith('.') || !FileTexts.supports(name, a.size())) return FileVisitResult.CONTINUE
                if (!FileTexts.isPhoto(name) || photos && silent == null) visit(Found(file.toString(), a.size(), a.lastModifiedTime().toMillis()))
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE

            override fun postVisitDirectory(dir: Path, e: IOException?): FileVisitResult {
                if (dir == silent) silent = null
                return FileVisitResult.CONTINUE
            }
        })
    }

    /**
     * Confronta quello che c'è sotto [roots] con [known]. Un file spostato o rinominato si riconosce da misura, data e tipo, se intanto
     * il vecchio è sparito e non ci sono dubbi su quale sia: il suo testo si tiene. Prima si leggono i documenti, poi le foto, per
     * ultime quelle ricevute nelle altre app; sempre dai più recenti.
     */
    fun compare(found: List<Found>, known: Map<String, Known>, roots: List<File>, photos: Boolean): Changes {
        val here = found.mapTo(HashSet(found.size * 2)) { it.path }
        // di una scheda SD tolta non si butta niente
        val tops = roots.map { it.path.trimEnd('/', File.separatorChar) + File.separatorChar }
        val gone = known.filter { (path, _) -> path !in here && tops.any(path::startsWith) }
        val fresh = found.filter { f ->
            val k = known[f.path]
            k == null || k.size != f.size || k.modified != f.modified || k.state == Known.State.STARTED || photos && k.state == Known.State.SCANNED || !photos && k.recognized
        }
        fun key(path: String, size: Long, modified: Long) = "$size:$modified:${path.substringAfterLast('.', "")}"
        val before = gone.filter { it.value.state != Known.State.STARTED && !(photos && it.value.state == Known.State.SCANNED) && (photos || !it.value.recognized) }.entries.groupBy { (path, k) -> key(path, k.size, k.modified) }
        val now = fresh.filter { it.path !in known }.groupBy { key(it.path, it.size, it.modified) }
        val moved = HashMap<Long, String>()
        for ((key, old) in before) {
            val new = now[key].orEmpty()
            if (old.size != 1 || new.size != 1) continue
            val (was, k) = old[0]
            val to = new[0].path
            // o lo stesso nome altrove, o un altro nome nella stessa cartella
            if (was.substringAfterLast(File.separatorChar) == to.substringAfterLast(File.separatorChar) || File(was).parent == File(to).parent) moved[k.id] = to
        }
        val kept = moved.values.toSet()
        return Changes(fresh.filter { it.path !in kept }.sortedWith(compareBy<Found> { it.photo }.thenBy { it.received }.thenByDescending { it.modified }), gone.values.map { it.id }.filter { it !in moved }, moved, found.size)
    }
}
