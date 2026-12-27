package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.files.Conflict
import net.maxeo.casadoc.files.Failure
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Outcome
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.isLink
import net.maxeo.casadoc.files.present
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CancellationException

/** Dove si copia: una cartella del telefono, o quella di un collegamento, che si chiama [name]. */
sealed interface Arrival {
    class Phone(val folder: File) : Arrival

    /** [way] sono le cartelle che portano lì, dalla radice, lei compresa. */
    class Remote(val store: RemoteStore, val way: List<String>, val name: String) : Arrival {
        val folder get() = way.last()
    }
}

/**
 * Copia e spostamento quando almeno una delle due parti è un collegamento. Come in [FileOperations] quello che arriva sul telefono prende il
 * suo nome solo quando è intero; di là ci pensa [RemoteStore.write]. Quello che si sposta si cancella un file per volta, dopo aver
 * riguardato la copia e l'originale; una cartella solo se è rimasta vuota. Fra due collegamenti si passa da un file in [work]. Bloccante.
 */
class RemoteTransfer(private val operations: FileOperations, private val work: File, private val progress: Progress, private val ask: (Conflict) -> Answer?) {
    val outcome = Outcome()

    /** Una cosa da copiare: un file del telefono, o una voce di [store]. */
    private class Item(val name: String, val folder: Boolean, val size: Long?, val file: File? = null, val store: RemoteStore? = null, val entry: RemoteEntry? = null) {
        /** Com'è nella finestra dei nomi doppi. */
        val shown get() = FileEntry(file ?: File(FileNames.clean(name)), folder, size ?: FileEntry.UNKNOWN, file?.lastModified() ?: entry?.modified ?: 0)
    }

    private var move = false
    private var rule: Choice? = null
    private var total = 0L
    private var done = 0L

    // quello che c'è nelle cartelle d'arrivo, per non richiederlo a ogni file
    private val known = HashMap<String, LinkedHashMap<String, RemoteEntry>>()

    fun upload(files: List<File>, to: Arrival.Remote, move: Boolean) = run(FileOperations.topmost(files).map(::itemOf), to, move)

    fun fetch(from: RemoteStore, entries: List<RemoteEntry>, to: Arrival, move: Boolean): Outcome {
        var wanted = entries
        if (to is Arrival.Remote && to.store === from) {
            // dentro sé stessa una cartella non finirebbe mai di copiarsi
            entries.firstOrNull { it.id in to.way }?.let { throw FileProblem(UiText(if (move) R.string.files_cannot_move_inside_itself else R.string.files_cannot_copy_inside_itself, it.name)) }
            if (move) wanted = progress.interruptible { names(to) }.values.map { it.id }.toSet().let { here -> entries.filter { it.id !in here } }
            if (wanted.isEmpty()) throw FileProblem(UiText(R.string.files_already_here))
        }
        return run(wanted.map { itemOf(from, it) }, to, move)
    }

    /** Fermarsi: con gli altri file andrebbe allo stesso modo. */
    private class Stop : Exception()

    private fun run(items: List<Item>, to: Arrival, move: Boolean): Outcome {
        this.move = move
        try {
            progress.interruptible {
                total = items.sumOf { if (same(it, to)) 0 else measure(it, 0) }
                if (to is Arrival.Phone) operations.requireSpace(to.folder, total)
                for (i in items) if (item(i, to, 0)) outcome.done++
            }
        } catch (e: CancellationException) {
            outcome.cancelled = true
        } catch (e: Stop) {
            // il perché è già fra i fallimenti
        }
        return outcome
    }

    private fun itemOf(f: File) = Item(f.name, f.isDirectory && !f.isLink(), if (f.isFile) f.length() else null, file = f)

    private fun itemOf(store: RemoteStore, e: RemoteEntry) = Item(e.name, e.folder, e.size, store = store, entry = e)

    // spostare nello stesso posto non porta byte in giro
    private fun same(i: Item, to: Arrival) = move && to is Arrival.Remote && i.store === to.store && RemoteFeature.MOVE in to.store.features

    private fun children(i: Item): List<Item> {
        if (i.file != null) return (i.file.listFiles() ?: throw FileProblem(UiText(R.string.files_read_failed))).sortedBy { it.name }.map(::itemOf)
        return i.store!!.all(i.entry!!.id) { progress.step(done, total, i.name) }.map { itemOf(i.store, it) }
    }

    private fun measure(i: Item, depth: Int): Long {
        progress.step(0, 0, i.name)
        if (!i.folder) return i.size ?: 0
        if (depth > MAX_DEPTH) return 0
        return children(i).sumOf { measure(it, depth + 1) }
    }

    /** Vero se [i] è arrivato tutto. */
    private fun item(i: Item, to: Arrival, depth: Int): Boolean {
        progress.step(done, total, i.name)
        val before = done
        return try {
            if (depth > MAX_DEPTH) throw FileProblem(UiText(R.string.cloud_too_deep))
            if (i.file?.isLink() == true) throw FileProblem(UiText(R.string.files_not_copyable, i.name))
            if (to is Arrival.Phone) down(i, to.folder, depth) else up(i, to as Arrival.Remote, depth)
        } catch (e: RemoteException) {
            progress.step(done, total, i.name)
            failed(i, RemoteTexts.of(e))
            if (e.problem in FATAL) throw Stop()
            false
        } catch (e: FileProblem) {
            failed(i, e.text)
        } catch (e: IOException) {
            progress.step(done, total, i.name)
            failed(i, UiText(R.string.files_read_write_failed))
        } finally {
            // saltati o falliti, i loro byte non arriveranno più
            if (!i.folder) done = before + (i.size ?: (done - before))
        }
    }

    private fun failed(i: Item, reason: UiText): Boolean {
        outcome.failures += Failure(i.name, reason)
        return false
    }

    // ---------------------------------------------------------------- verso il telefono

    private fun down(i: Item, folder: File, depth: Int): Boolean {
        val name = FileNames.clean(i.name)
        val target = File(folder, name)
        var replacing = false
        if (target.present()) when (decide(Conflict(i.shown, FileEntry.of(target)))) {
            Choice.SKIP -> return skipped()
            Choice.REPLACE -> if (i.folder) return inside(i, Arrival.Phone(target), depth) else replacing = true
            Choice.KEEP_BOTH -> {}
        }
        if (i.folder) {
            val made = synchronized(this) { FileNames.free(folder, name, true).also { if (!it.mkdir()) throw FileProblem(UiText(R.string.files_cannot_create_folder_here)) } }
            outcome.changed += made
            return inside(i, Arrival.Phone(made), depth)
        }
        val arrived = operations.create(folder, name, false, replacing) { download(i, it) }
        i.entry!!.modified?.let { arrived.setLastModified(it) }
        outcome.changed += arrived
        if (move) {
            // una misura che non si sa non basta per cancellare
            if (arrived.length() != i.size) throw FileProblem(UiText(R.string.files_copied_original_left))
            remove(i)
        }
        return true
    }

    /** Scarica [i] in [target] e guarda che sia intero e che di là non sia cambiato intanto. */
    private fun download(i: Item, target: File) {
        var written = 0L
        i.store!!.read(i.entry!!.id).use { input ->
            FileOutputStream(target).use { out ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    progress.step(done, total, i.name)
                    val n = input.read(buffer)
                    if (n < 0) break
                    written += n
                    done += n
                    // più di quello che diceva l'elenco: è cambiato, o non finisce più
                    if (i.size != null && written > i.size) break
                    out.write(buffer, 0, n)
                }
                out.fd.sync()
            }
        }
        if (i.size != null && written != i.size || !i.store.isStill(i.entry)) throw FileProblem(UiText(R.string.files_changed_while_copying))
    }

    // ---------------------------------------------------------------- verso un collegamento

    private fun up(i: Item, to: Arrival.Remote, depth: Int): Boolean {
        var old = names(to)[i.name]
        if (old == null && same(i, to)) try {
            forget(to, to.store.move(i.entry!!, to.folder))
            return true
        } catch (e: RemoteException) {
            if (e.problem != RemoteProblem.EXISTS) throw e
            old = again(to, i.name) ?: throw e
        }
        if (i.folder) return upFolder(i, to, old, depth)
        val source = i.file ?: File(work.also { it.mkdirs() }, UUID.randomUUID().toString()).also { operations.requireSpace(work, i.size ?: 0) }
        try {
            if (i.file == null) {
                download(i, source)
                // i byte passano due volte, ma contano una
                done -= source.length()
            }
            val size = source.length()
            val modified = source.lastModified()
            while (true) {
                var name = i.name
                var replacing: RemoteEntry? = null
                if (old != null) when (if (old.id == i.entry?.id && i.store === to.store) Choice.KEEP_BOTH else decide(conflict(i, old, to))) {
                    Choice.SKIP -> return skipped()
                    Choice.REPLACE -> if (old.folder) throw FileProblem(UiText(R.string.files_folder_with_same_name)) else replacing = old
                    Choice.KEEP_BOTH -> name = free(i, to)
                }
                val before = done
                val new = try {
                    source.inputStream().use { to.store.write(to.folder, name, size, Counted(it, i.name), replacing) }
                } catch (e: RemoteException) {
                    // il nome l'ha preso qualcun altro, o di là «Foto» e «foto» sono lo stesso
                    if (e.problem != RemoteProblem.EXISTS || old != null) throw e
                    done = before
                    old = again(to, name) ?: throw e
                    continue
                }
                forget(to, new)
                if (move) {
                    // si riguarda quello che c'è di là, non quello che la scrittura ha risposto; una misura che non si sa non basta
                    if (to.store.entry(new.id).size != size) return failed(i, UiText(R.string.files_copied_original_left))
                    if (i.file != null && (i.file.length() != size || i.file.lastModified() != modified)) return failed(i, UiText(R.string.files_copied_original_left))
                    remove(i)
                }
                return true
            }
        } finally {
            if (i.file == null) source.delete()
        }
    }

    private fun upFolder(i: Item, to: Arrival.Remote, existing: RemoteEntry?, depth: Int): Boolean {
        var old = existing
        while (true) {
            var name = i.name
            if (old != null) when (if (old.id == i.entry?.id && i.store === to.store) Choice.KEEP_BOTH else decide(conflict(i, old, to))) {
                Choice.SKIP -> return skipped()
                Choice.REPLACE -> if (old.folder) return inside(i, Arrival.Remote(to.store, to.way + old.id, old.name), depth) else throw FileProblem(UiText(R.string.files_folder_with_same_name))
                Choice.KEEP_BOTH -> name = free(i, to)
            }
            val made = try {
                to.store.createFolder(to.folder, name)
            } catch (e: RemoteException) {
                if (e.problem != RemoteProblem.EXISTS || old != null) throw e
                old = again(to, name) ?: throw e
                continue
            }
            forget(to, made)
            known[made.id] = LinkedHashMap()
            return inside(i, Arrival.Remote(to.store, to.way + made.id, made.name), depth)
        }
    }

    private fun conflict(i: Item, old: RemoteEntry, to: Arrival.Remote) = Conflict(i.shown, FileEntry(File(FileNames.clean(old.name)), old.folder, old.size ?: FileEntry.UNKNOWN, old.modified ?: 0), to.name)

    private fun names(to: Arrival.Remote) = known.getOrPut(to.folder) {
        LinkedHashMap<String, RemoteEntry>().also { m -> for (e in to.store.all(to.folder) { progress.step(done, total, to.name) }) m.putIfAbsent(e.name, e) }
    }

    private fun forget(to: Arrival.Remote, new: RemoteEntry) {
        names(to)[new.name] = new
    }

    /** Rilegge la cartella dopo che ha detto che [name] c'è già. */
    private fun again(to: Arrival.Remote, name: String): RemoteEntry? {
        known.remove(to.folder)
        return names(to).let { m -> m[name] ?: m.values.firstOrNull { it.name.equals(name, ignoreCase = true) } }
    }

    private fun free(i: Item, to: Arrival.Remote) = names(to).let { m -> FileNames.free(i.name, i.folder) { n -> m.keys.any { it.equals(n, ignoreCase = true) } } }

    private inner class Counted(input: InputStream, private val name: String) : FilterInputStream(input) {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            progress.step(done, total, name)
            return super.read(b, off, len).also { if (it > 0) done += it }
        }
    }

    // ---------------------------------------------------------------- tutt'e due

    /** Quello che c'è dentro [i], uno per uno, in [to]; spostando, alla fine toglie la cartella rimasta vuota. */
    private fun inside(i: Item, to: Arrival, depth: Int): Boolean {
        val all = children(i)
        var whole = true
        for (c in all) if (!item(c, to, depth + 1)) whole = false
        if (move && whole) {
            // File.delete non cancella una cartella con qualcosa dentro; di là invece va guardato
            if (i.file != null) whole = i.file.delete().also { outcome.changed += i.file }
            else if (i.store!!.all(i.entry!!.id) { }.isEmpty()) i.store.delete(i.entry)
            else whole = false
            if (!whole) return failed(i, UiText(R.string.files_copied_original_left))
        }
        return whole
    }

    /** Toglie l'originale di un file copiato, se è ancora quello. */
    private fun remove(i: Item) {
        if (i.file != null) {
            if (!i.file.delete()) throw FileProblem(UiText(R.string.files_copied_original_left))
            outcome.changed += i.file
            return
        }
        // anche la data: due collegamenti possono portare allo stesso file, che copiato su sé stesso ha la versione di prima
        if (!i.store!!.isStill(i.entry!!, dated = true)) throw FileProblem(UiText(R.string.files_copied_original_left))
        try {
            i.store.delete(i.entry)
        } catch (e: RemoteException) {
            throw FileProblem(UiText(R.string.files_copied_original_left))
        }
    }

    private fun skipped(): Boolean {
        outcome.skipped++
        return false
    }

    private fun decide(c: Conflict): Choice {
        rule?.let { if (it != Choice.REPLACE || c.canReplace) return it }
        val answer = ask(c) ?: throw CancellationException()
        val choice = if (answer.choice == Choice.REPLACE && !c.canReplace) Choice.KEEP_BOTH else answer.choice
        if (answer.forAll) rule = choice
        return choice
    }

    private companion object {
        const val BUFFER = 128 * 1024
        const val MAX_DEPTH = 100

        /** Dopo questi anche gli altri file andrebbero allo stesso modo. */
        val FATAL = setOf(RemoteProblem.AUTH, RemoteProblem.OFFLINE, RemoteProblem.CERTIFICATE, RemoteProblem.FULL)
    }
}

/** Quante voci può avere un elenco letto a pezzi. */
const val MAX_LISTED = 1_000_000

/** Tutta la cartella [folder]; [step] a ogni pezzo d'elenco. */
fun RemoteStore.all(folder: String, most: Int = MAX_LISTED, step: () -> Unit): List<RemoteEntry> {
    val found = ArrayList<RemoteEntry>()
    var next: String? = null
    do {
        step()
        val page = list(folder, next)
        found += page.entries
        if (found.size > most) throw RemoteException(RemoteProblem.BROKEN, "elenco che non finisce")
        // un servizio che ridà lo stesso punto non finirebbe mai
        next = page.next?.takeIf { it != next }
    } while (next != null)
    return found
}

/** Vero se [e] è ancora com'era: la stessa versione o, se il servizio non la dice, le stesse data e misura; con [dated] la data conta sempre. */
fun RemoteStore.isStill(e: RemoteEntry, dated: Boolean = false): Boolean {
    val now = try {
        entry(e.id)
    } catch (x: RemoteException) {
        if (x.problem == RemoteProblem.NOT_FOUND) return false
        throw x
    }
    // in un elenco la data può avere i millesimi che a chiederla da sola mancano
    val sameDate = if (e.modified == null || now.modified == null) e.modified == now.modified else kotlin.math.abs(e.modified - now.modified) < 1000
    val versions = e.version != null && now.version != null
    return e.size == now.size && (!versions || e.version == now.version) && (sameDate || versions && !dated)
}


/**
 * Scrive [bytes] al posto di [opened], solo se di là c'è ancora quello che si era aperto: se no dà null, senza toccare niente. Con [force]
 * si scrive comunque, e se non c'è più lo si rimette in [folder].
 */
fun RemoteStore.replace(folder: String, opened: RemoteEntry, bytes: ByteArray, force: Boolean): RemoteEntry? {
    val now = try {
        entry(opened.id)
    } catch (e: RemoteException) {
        if (e.problem != RemoteProblem.NOT_FOUND) throw e
        null
    }
    if (!force && (now == null || !isStill(opened))) return null
    return try {
        // la versione che si è controllata, non quella dell'elenco: se cambia proprio adesso se ne accorge il servizio
        write(folder, now?.name ?: opened.name, bytes.size.toLong(), bytes.inputStream(), now)
    } catch (e: RemoteException) {
        if (e.problem == RemoteProblem.CONFLICT || e.problem == RemoteProblem.EXISTS) null else throw e
    }
}
