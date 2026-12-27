package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.requireSpace
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Porta un documento dalla libreria alla cassaforte e ritorno. Prima la copia, riletta e confrontata; poi una riga in `moving`; solo allora
 * si toglie l'originale. In ogni momento il documento c'è intero almeno una volta. [forget] toglie quello che l'app ricorda dei file in chiaro
 * (miniature, testo riconosciuto, posizioni): si può chiamare due volte per gli stessi.
 */
class VaultMoves(private val folder: VaultFolder, private val library: Library, private val forget: (List<File>) -> Unit) {
    private fun filesOf(home: File) = home.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(home).invariantSeparatorsPath }.toList()

    // misure e date soltanto: resta un momento sul disco in chiaro, e l'impronta di un nome si può indovinare
    private fun stamp(home: File) = MessageDigest.getInstance("SHA-256").digest(filesOf(home).joinToString("\n") { "${it.length()}|${it.lastModified()}" }.toByteArray()).hex()

    /**
     * Finisce gli spostamenti rimasti a metà, anche a cassaforte chiusa: da chiamare all'avvio, prima che si usi la libreria. Se le chiavi non
     * si leggono, o sono di una versione più nuova, non tocca niente.
     */
    fun settle() = folder.working {
        folder.keys()
        library.atomically { folder.moves.all().forEach(::finish) }
        // quello che resta in arrivo non è mai stato verificato, e l'originale c'è ancora
        for (f in folder.incoming.listFiles().orEmpty()) folder.disk.delete(f)
    }

    private fun home(document: String): File? = listOf(library.home(document), File(library.trash, document)).firstOrNull { it.isDirectory }

    private fun finish(x: Move) = when (x.kind) {
        Move.Kind.IN -> finishIn(x)
        Move.Kind.OUT -> finishOut(x)
        // eliminato per sempre: se i file ci sono ancora se ne vanno adesso
        Move.Kind.GONE -> folder.remove(x.item)
    }

    private fun finishIn(x: Move) {
        val disk = folder.disk
        val sealed = File(folder.items, x.item)
        val staged = File(folder.incoming, x.item)
        val home = home(x.document)
        if (!sealed.isDirectory && staged.isDirectory) disk.move(staged, sealed)
        if (home != null && sealed.isDirectory) {
            if (stamp(home) != x.stamp) {
                // cambiato dopo la verifica: vale l'originale
                folder.remove(x.item)
            } else {
                val files = filesOf(home)
                forget(files)
                disk.outside { library.remove(home) }
                VaultDisk.syncOnly(home.parentFile!!)
                forget(files)
            }
        }
        folder.moves.change(remove = x)
    }

    private fun finishOut(x: Move) {
        if (home(x.document) == null) return folder.moves.change(remove = x)
        folder.remove(x.item)
        folder.moves.change(remove = x, add = Move(Move.Kind.GONE, x.item))
    }

    /** Il catalogo di quello che è uscito: vuole la chiave. */
    private fun settle(store: SealedStore) {
        val before = folder.moves.all()
        settle()
        if (before.any { it.kind != Move.Kind.GONE }) store.load(tidy = false)
        for (x in folder.moves.all()) if (x.kind == Move.Kind.GONE) {
            store.drop(x.item)
            folder.moves.change(remove = x)
        }
    }

    /** Mette [document] nella cassaforte, nella sua cartella [into], e ne dà l'id lì dentro. */
    fun moveIn(store: SealedStore, document: String, into: String?, progress: Progress = Progress()): String = folder.working {
        settle(store)
        repeat(TRIES) {
            val home = library.home(document)
            val (stamp, sources) = library.atomically {
                if (!library.present(document)) throw VaultException(VaultProblem.GONE)
                stamp(home) to filesOf(home).map { f -> source(home, f, into) }
            }
            fun same() = library.atomically { home.isDirectory && stamp(home) == stamp }
            val staged = try {
                store.stage(sources, progress = progress)
            } catch (e: IOException) {
                // un file sostituito mentre lo si leggeva: da capo con quello nuovo
                if (!same()) return@repeat
                throw e
            }
            val line = Move(Move.Kind.IN, staged.item.id, document, stamp)
            val moved = try {
                library.atomically {
                    if (!same()) false else {
                        folder.moves.change(add = line)
                        finishIn(line)
                        true
                    }
                }
            } catch (e: Exception) {
                back(line, staged, e)
                true
            }
            if (moved) {
                // se intanto si è chiusa lo si troverà riaprendo
                runCatching { store.adopt(staged.item) }
                return@working staged.item.id
            }
            store.discard(staged)
        }
        throw VaultException(VaultProblem.CHANGING)
    }

    // un passo non è riuscito: se l'originale c'è ancora si torna indietro, se no è già dentro e resta solo da togliere la riga
    private fun back(line: Move, staged: SealedStore.Staged, e: Exception) = library.atomically {
        if (home(line.document) == null) return@atomically
        // se nemmeno la riga si toglie, si finirà lo spostamento la prossima volta: la copia deve restare
        runCatching { folder.moves.change(remove = line) }.onFailure { throw e }
        runCatching { folder.disk.delete(if (staged.home.exists()) staged.home else File(folder.items, line.item)) }
        throw e
    }

    private fun source(home: File, f: File, into: String?): SealedSource {
        val path = f.relativeTo(home).invariantSeparatorsPath
        val modified = f.lastModified()
        // la cartella scritta nelle cose dell'app è della libreria: qui dentro ce n'è un'altra
        val info = if (path == Library.INFO) runCatching { Json.parse(f.readText()) as JsonObject }.getOrNull() else null
        if (info != null) return SealedSource(path, Json.write(if (into == null) info.without("folder") else info.with("folder", JsonText(into))).toByteArray(), modified, near = true)
        return SealedSource(path, f.length(), modified, near = path == "${Library.CONTENT}/${CasadocFormat.MANIFEST}") { f.inputStream() }
    }

    /** Rimette [item] nella libreria, nella cartella [into] o con [trashed] nel cestino, e ne dà l'id di là. */
    fun moveOut(store: SealedStore, item: String, into: String?, progress: Progress = Progress(), trashed: Boolean = false): String = folder.working {
        settle(store)
        val x = store.item(item)
        library.requireSpace(x.size)
        val temp = library.atomically { library.temporary().also { it.mkdirs() } }
        try {
            var done = 0L
            for (e in x.entries) if (!e.derived) {
                val target = File(temp, e.path)
                target.parentFile!!.mkdirs()
                export(store, item, e, target) { n ->
                    done += n
                    progress.step(done, x.size * 2, e.path.substringAfterLast('/'))
                }
            }
            for (d in temp.walkBottomUp()) if (d.isDirectory) VaultDisk.syncOnly(d)
            val document = UUID.randomUUID().toString()
            val line = Move(Move.Kind.OUT, item, document)
            library.atomically {
                val at = library.readFolders()[into]?.id
                library.refile(temp, at)
                // nel cestino conta da adesso: coi giorni di prima potrebbe sparire al prossimo avvio
                if (trashed) library.write(File(temp, Library.DELETED), library.moment())
                else library.plain(temp)?.let { f -> library.called(f, library.TakenNames().take(f.name, at)) }
                val home = if (trashed) File(library.trash.also { it.mkdirs() }, document) else library.home(document)
                try {
                    folder.moves.change(add = line)
                    folder.disk.outside { library.move(temp, home) }
                } catch (e: Exception) {
                    if (!home.exists()) {
                        runCatching { folder.moves.change(remove = line) }
                        throw e
                    }
                }
                VaultDisk.syncOnly(home.parentFile!!)
                // fuori c'è già, intero: se la copia cifrata non si toglie adesso, la riga dice di farlo la prossima volta
                runCatching {
                    finishOut(line)
                    store.drop(item)
                    folder.moves.change(remove = Move(Move.Kind.GONE, item))
                }
            }
            document
        } finally {
            temp.deleteRecursively()
        }
    }

    /** Scrive in [target], in chiaro, un file di [item]; poi lo rilegge e lo confronta. */
    private fun export(store: SealedStore, item: String, e: SealedEntry, target: File, meter: (Int) -> Unit) {
        FileOutputStream(target).use { out ->
            store.stream(item, e.path).use { it.pour(out, meter) }
            out.fd.sync()
        }
        val hash = MessageDigest.getInstance("SHA-256")
        target.inputStream().use { it.pour(DigestOutputStream(Nowhere, hash), meter) }
        if (hash.digest().hex() != e.sha256) throw VaultException(VaultProblem.DAMAGED)
        target.setLastModified(e.modified)
    }

    private companion object {
        const val TRIES = 3
    }
}
