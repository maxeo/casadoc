package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.entries
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.library.FolderTree
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

/** Che cosa non torna, aprendo: di niente di tutto questo si cancella qualcosa. */
class StoreReport(
    /** Schede che non si leggono. */
    val damaged: Set<String>,
    /** Documenti più vecchi di come li ricorda il catalogo: qualcuno li ha riportati indietro. */
    val older: Set<String>,
    /** Documenti che il catalogo ricorda e non ci sono più. */
    val missing: Set<String>,
    /** Il catalogo non si legge: i documenti ci sono, ma tutti in cima. */
    val foldersLost: Boolean,
)

/**
 * Documenti cifrati, ognuno una cartella `items/<id>/` coi suoi file e una scheda che dice che cosa sono. Non sa che cosa sia una
 * cassaforte: potrà servire anche alla libreria intera. Si scrive sempre accanto e poi si rinomina: se l'app muore resta il documento di
 * prima o quello nuovo. Tutto bloccante. Chiudendolo le chiavi si azzerano e chi sta leggendo riceve un errore.
 */
class SealedStore internal constructor(internal val folder: VaultFolder, internal val id: String, private val key: ByteArray, private var previous: ByteArray?) : AutoCloseable {
    private val disk get() = folder.disk
    private val lock = Any()
    private var closed = false
    private val known = LinkedHashMap<String, SealedItem>()
    // le revisioni che il catalogo ricorda: di un documento riportato indietro resta la più alta, se no l'avviso sparirebbe da solo
    private val revisions = HashMap<String, Long>()
    private var tree = FolderTree()
    private var catalogRevision = 0L
    private var extra = JsonObject()
    private val channels = HashSet<SeekableByteChannel>()

    var report = StoreReport(emptySet(), emptySet(), emptySet(), false)
        private set

    private inline fun <T> open(block: () -> T): T = synchronized(lock) {
        if (closed) throw VaultException(VaultProblem.CLOSED)
        block()
    }

    val isOpen get() = synchronized(lock) { !closed }

    private fun home(item: String) = File(folder.items, item)

    // ---------------------------------------------------------------- lettura

    fun items(): List<SealedItem> = open { known.values.toList() }
    fun item(item: String): SealedItem = open { known[item] ?: throw VaultException(VaultProblem.GONE) }
    fun folders(): FolderTree = open { tree }

    /** Le cose di tutta la cassaforte che sono di chi usa l'archivio, come [SealedItem.extra] per un documento. */
    fun extra(): JsonObject = open { extra }

    fun channel(item: String, path: String): SeekableByteChannel = item(item).let { channel(home(it.id), it[path] ?: throw VaultException(VaultProblem.GONE)) }

    fun stream(item: String, path: String): InputStream = ChannelInput(channel(item, path))

    private fun channel(home: File, e: SealedEntry): SeekableByteChannel = open {
        val base = if (e.data != null) MemoryChannel(e.data.copyOf()) else SealedFile.open(File(home, e.place!!), e.key!!, e.bound.toByteArray(), e.size)
        Watched(base).also { channels += it }
    }

    /** Un file solo, da leggere anche dopo che questa si è chiusa: con sé ha la chiave di quello, e nessun'altra. */
    internal fun lend(item: String, path: String, name: String): LentContent = open {
        val x = item(item)
        val e = x[path] ?: throw VaultException(VaultProblem.GONE)
        LentContent(name, e.size, e.place?.let { File(home(x.id), it) }, e.bound.toByteArray(), (e.key ?: e.data!!).copyOf())
    }

    private inner class Watched(private val base: SeekableByteChannel) : SeekableByteChannel by base {
        override fun close() {
            synchronized(lock) { channels -= this }
            base.close()
        }
    }

    // ---------------------------------------------------------------- apertura e chiusura

    private fun openCard(bytes: ByteArray, what: String): ByteArray? {
        if (bytes.isEmpty() || bytes[0] != VERSION) return null
        val sealed = bytes.copyOfRange(1, bytes.size)
        val about = Seals.about(id, what)
        return Seals.open(key, about, sealed) ?: previous?.let { Seals.open(it, about, sealed) }
    }

    private fun card(item: String): SealedItem? {
        val own = try {
            read(item, CARD)
        } catch (e: IOException) {
            // adesso non si lascia leggere: metterle sopra l'altra scheda cancellerebbe quella buona
            return null
        }
        // arrivato da un'altra cassaforte, e interrotto prima dell'ultimo passo: la scheda di qui è ancora accanto a quella di là
        return own ?: runCatching { read(item, NEXT) }.getOrNull()?.also { runCatching { disk.move(File(home(item), NEXT), File(home(item), CARD)) } }
    }

    /** Null se non c'è, o se non è una scheda di qui; lancia se il disco non la dà. */
    private fun read(item: String, name: String): SealedItem? {
        val file = File(home(item), name)
        if (Files.notExists(file.toPath())) return null
        val bytes = file.readBytes()
        return runCatching { SealedItem.parse(item, openCard(bytes, "item/$item")!!) }.getOrNull()
    }

    private fun sealCard(what: String, plain: ByteArray): ByteArray = open { byteArrayOf(VERSION) + Seals.seal(key, Seals.about(id, what), plain) }

    /** Legge tutto; [tidy] toglie anche i file che nessuna scheda cita, rimasti da una modifica interrotta. */
    internal fun load(tidy: Boolean) = open {
        val names = folder.items.list()?.filter(VaultKeys::validId) ?: throw IOException("documenti non letti")
        val bytes = folder.catalog.takeIf { it.exists() }?.readBytes()
        val text = bytes?.let { openCard(it, CATALOG) }?.let(::String)
        known.clear()
        revisions.clear()
        tree = FolderTree()
        extra = JsonObject()
        val lost = text == null && (bytes != null || names.isNotEmpty())
        if (text != null) {
            val o = Json.parse(text) as JsonObject
            catalogRevision = o.number("revision")
            tree = FolderTree.parse(text)
            extra = o["extra"] as? JsonObject ?: JsonObject()
            for ((item, r) in (o["items"] as JsonObject).fields) revisions[item] = (r as JsonNumber).raw.toLong()
        }
        for (gone in folder.moves.all().filter { it.kind == Move.Kind.GONE }) if (gone.item !in names) revisions -= gone.item
        val damaged = HashSet<String>()
        val older = HashSet<String>()
        for (name in names) {
            val card = card(name)
            if (card == null) {
                damaged += name
                continue
            }
            known[name] = card
            if (card.revision < (revisions[name] ?: 0)) older += name
            else {
                revisions[name] = card.revision
                if (tidy && !lost) runCatching { sweep(card) }
            }
        }
        report = StoreReport(damaged, older, revisions.keys - names.toSet(), lost)
    }

    private fun sweep(card: SealedItem) {
        val wanted = card.entries.mapNotNullTo(hashSetOf(CARD)) { it.place }
        val files = home(card.id).entries()
        // ancora sotto l'altro nome: finché non è al suo posto, e si rilegge, è l'unica scheda che c'è
        if (files.any { it.name == NEXT } && read(card.id, CARD)?.revision != card.revision) return
        for (f in files) if (f.name !in wanted) disk.delete(f)
    }

    /** Si può chiamare da ogni thread: un'operazione lunga che scrive si ferma da sola al primo passo che vuole la chiave. */
    override fun close() {
        val open = synchronized(lock) {
            if (closed) return
            closed = true
            key.fill(0)
            previous?.fill(0)
            known.values.forEach { it.entries.forEach(SealedEntry::forget) }
            known.clear()
            channels.toList().also { channels.clear() }
        }
        open.forEach { runCatching { it.close() } }
    }

    // ---------------------------------------------------------------- scrittura

    /** Un documento già cifrato, riletto e al sicuro in `incoming/`, ma che non c'è ancora. */
    internal class Staged(val home: File, val item: SealedItem)

    private fun seal(item: String, home: File, from: SealedSource, meter: (Int) -> Unit): SealedEntry {
        val hash = MessageDigest.getInstance("SHA-256")
        if (from.near || from.size <= SMALL) {
            val data = from.open().use { it.readUpTo(MAX_NEAR + 1) }
            if (data.size <= MAX_NEAR) {
                meter(data.size * 2)
                return SealedEntry(from.path, data.size.toLong(), from.modified, hash.digest(data).hex(), from.derived, null, null, data, "")
            }
        }
        val place = UUID.randomUUID().toString()
        val key = Seals.random()
        val bound = String(Seals.about(id, "file", item, place))
        val file = File(home, place)
        var size = 0L
        disk.create(file) { out ->
            DigestOutputStream(SealedFile.writer(out, key, bound.toByteArray()), hash).use { sealed ->
                from.open().use { input -> size = input.pour(sealed, meter) }
            }
        }
        val e = SealedEntry(from.path, size, from.modified, hash.digest().hex(), from.derived, place, key, null, bound)
        // quello che conta è che si riapra: si rilegge e si confronta prima di toccare l'originale
        val again = MessageDigest.getInstance("SHA-256")
        val read = ChannelInput(SealedFile.open(file, key, bound.toByteArray(), size)).use { it.pour(DigestOutputStream(Nowhere, again), meter) }
        if (read != size || again.digest().hex() != e.sha256) throw VaultException(VaultProblem.DAMAGED)
        return e
    }

    private fun writeCard(target: File, card: SealedItem) {
        val plain = card.bytes()
        disk.write(target, folder.temp(), sealCard("item/${card.id}", plain))
        // non basta che ci sia: si deve riaprire, prima di toccare quello di cui è la copia
        val read = target.readBytes()
        if (open { openCard(read, "item/${card.id}") }?.contentEquals(plain) != true) throw IOException("scheda non riletta")
    }

    /** Lo spazio che serve per [sources]. */
    internal fun room(sources: List<SealedSource>) = sources.sumOf { SealedFile.sizeOf(it.size) + 1024 } + 64 * 1024

    internal fun stage(sources: List<SealedSource>, extra: JsonObject = JsonObject(), progress: Progress = Progress()): Staged {
        require(sources.isNotEmpty() && sources.all { SealedEntry.validPath(it.path) } && sources.distinctBy { it.path }.size == sources.size)
        disk.requireSpace(room(sources))
        val item = UUID.randomUUID().toString()
        val home = File(folder.incoming, item)
        try {
            disk.folder(home)
            val card = SealedItem(item, 1, sources.map { s -> seal(item, home, s, meter(sources, progress, s.path)) }, null, extra)
            writeCard(File(home, CARD), card)
            disk.sync(home)
            return Staged(home, card)
        } catch (e: Exception) {
            home.deleteRecursively()
            throw e
        }
    }

    // ogni byte passa due volte: cifrandolo e rileggendolo
    private var passed = 0L
    private fun meter(sources: List<SealedSource>, progress: Progress, path: String): (Int) -> Unit {
        val total = sources.sumOf { it.size } * 2
        if (path == sources.first().path) passed = 0
        return { n ->
            passed += n
            progress.step(minOf(passed, total), total, path.substringAfterLast('/'))
        }
    }

    internal fun discard(x: Staged) {
        runCatching { disk.delete(x.home) }
    }

    /** Un documento che è già in `items/`: da ora c'è anche per chi guarda. Senza catalogo il documento si vede lo stesso, quindi non è un errore. */
    internal fun adopt(card: SealedItem) {
        open {
            known[card.id] = card
            revisions[card.id] = maxOf(card.revision, revisions[card.id] ?: 0)
        }
        runCatching { saveCatalog() }
    }

    /** Un documento già tolto da `items/`. */
    internal fun drop(item: String) {
        open {
            known.remove(item)?.entries?.forEach(SealedEntry::forget)
            revisions -= item
        }
        saveCatalog()
    }

    // ---------------------------------------------------------------- unione (VaultUnion.kt)

    /** Se [item] può essere l'id di un documento che arriva: non di uno che c'è, nemmeno rovinato, né di uno che si sta finendo di togliere. */
    internal fun free(item: String) = !home(item).exists() && folder.moves.all().none { it.item == item }

    internal fun revision(item: String): Long = open { revisions[item] ?: 0 }

    /** Prende da un'altra cassaforte il documento che sta in [from], e di qui è [card]. Il catalogo lo scrive chi chiama, una volta per tutti. */
    internal fun take(from: File, card: SealedItem) {
        writeCard(File(from, NEXT), card)
        disk.move(from, home(card.id))
        // è già di qui: se questo non riesce si rifà aprendo
        runCatching { disk.move(File(home(card.id), NEXT), File(home(card.id), CARD)) }
        open {
            known[card.id] = card
            revisions[card.id] = card.revision
        }
    }

    /** Un documento passato di là. */
    internal fun left(item: String) = open {
        known.remove(item)?.entries?.forEach(SealedEntry::forget)
        Unit
    }

    /** Un documento nuovo, creato qui dentro o arrivato da fuori. */
    fun add(sources: List<SealedSource>, extra: JsonObject = JsonObject(), progress: Progress = Progress()): SealedItem = folder.working {
        val x = stage(sources, extra, progress)
        try {
            open { disk.move(x.home, home(x.item.id)) }
        } catch (e: Exception) {
            discard(x)
            // spostato, ma non si sa se resterà: chi chiama lo rifà, e qui non deve restarne un altro
            runCatching { folder.remove(x.item.id) }
            throw e
        }
        adopt(x.item)
        x.item
    }

    /**
     * Cambia [item], se è ancora alla [revision] da cui si è partiti: i file di [put] entrano, o prendono il posto di quelli con lo stesso
     * percorso, e quelli di [remove] se ne vanno. I file nuovi hanno chiavi nuove.
     */
    fun edit(item: String, revision: Long, put: List<SealedSource> = emptyList(), remove: Set<String> = emptySet(), extra: JsonObject? = null, progress: Progress = Progress()): SealedItem = folder.working {
        val old = item(item)
        if (old.revision != revision) throw VaultException(VaultProblem.CHANGING)
        require(put.all { SealedEntry.validPath(it.path) } && put.distinctBy { it.path }.size == put.size)
        disk.requireSpace(room(put))
        val fresh = ArrayList<SealedEntry>()
        val next: SealedItem
        try {
            for (s in put) fresh += seal(item, home(item), s, meter(put, progress, s.path))
            val gone = remove + put.map { it.path }
            next = old.with(nextRevision(old), old.entries.filter { it.path !in gone } + fresh, extra = extra ?: old.extra)
            disk.sync(home(item))
            rewrite(next)
        } catch (e: Exception) {
            // la scheda dice ancora i file di prima: quelli nuovi non li cita nessuno
            if (card(item)?.revision == old.revision) for (e2 in fresh) e2.place?.let { File(home(item), it).delete() }
            throw e
        }
        for (e in old.entries) if (next[e.path] !== e) {
            e.place?.let { p -> runCatching { disk.delete(File(home(item), p)) } }
            e.forget()
        }
        next
    }

    private fun nextRevision(old: SealedItem) = open { maxOf(old.revision, revisions[old.id] ?: 0) + 1 }

    private fun rewrite(card: SealedItem) {
        writeCard(File(home(card.id), CARD), card)
        adopt(card)
    }

    fun trash(item: String, now: Long) = folder.working { item(item).let { rewrite(it.with(nextRevision(it), trashed = now)) } }

    fun restore(item: String) = folder.working { item(item).let { rewrite(it.with(nextRevision(it), trashed = null)) } }

    /** Per sempre. */
    fun delete(item: String) = folder.working {
        item(item)
        folder.moves.change(add = Move(Move.Kind.GONE, item))
        try {
            folder.remove(item)
        } catch (e: IOException) {
            if (home(item).exists()) throw e
            // andato, ma dopo uno spegnimento potrebbe tornare: la riga resta, e lo toglie la prossima volta
            left(item)
            return@working
        }
        // i file non ci sono più: se il catalogo non si scrive, la riga basta a farlo la prossima volta
        runCatching {
            drop(item)
            folder.moves.change(remove = Move(Move.Kind.GONE, item))
        }
        Unit
    }

    /**
     * Via per sempre quello che era nel cestino prima di [limit]. In una tornata da una copia i giorni ripartono da [now], come in Documenti:
     * coi giorni di prima se ne andrebbe tutto la prima volta che la si apre.
     */
    fun tidyTrash(limit: Long, now: Long = System.currentTimeMillis()) = if (folder.returned.exists()) folder.working {
        for (x in items()) if (x.trashed != null) rewrite(x.with(nextRevision(x), trashed = now))
        disk.delete(folder.returned)
    } else items().filter { (it.trashed ?: Long.MAX_VALUE) < limit }.forEach { delete(it.id) }

    /** Le cartelle, tutte insieme. */
    fun writeFolders(all: FolderTree) = folder.working {
        val before = open { tree.also { tree = all } }
        try {
            saveCatalog()
        } catch (e: Exception) {
            synchronized(lock) { tree = before }
            throw e
        }
    }

    fun writeExtra(next: JsonObject) = folder.working {
        val before = open { extra.also { extra = next } }
        try {
            saveCatalog()
        } catch (e: Exception) {
            synchronized(lock) { extra = before }
            throw e
        }
    }

    internal fun saveCatalog() {
        val bytes = open {
            catalogRevision++
            val o = Json.parse(String(tree.bytes())) as JsonObject
            val all = o.with("revision", JsonNumber(catalogRevision)).with("items", JsonObject(revisions.toSortedMap().mapValues { JsonNumber(it.value) }))
            Json.compact(if (extra.fields.isEmpty()) all else all.with("extra", extra)).toByteArray()
        }
        // uno che non si legge si tiene da parte: era l'unico a sapere le cartelle
        if (report.foldersLost && folder.catalog.exists() && openCard(folder.catalog.readBytes(), CATALOG) == null) disk.move(folder.catalog, File(folder.root, "catalog.damaged"))
        disk.write(folder.catalog, folder.temp(), sealCard(CATALOG, bytes))
    }

    // ---------------------------------------------------------------- cambio di chiave

    internal fun <T> withKey(block: (ByteArray) -> T): T = open { block(key) }

    /** Da qui in poi si scrive con [next]; quello di prima si legge ancora finché [finishRotation] non lo ha riscritto. */
    internal fun rotate(next: ByteArray) = open {
        check(previous == null)
        previous = key.copyOf()
        next.copyInto(key)
    }

    internal val rotating get() = open { previous != null }

    /** Riscrive con la chiave nuova quello che è ancora con la vecchia. Una scheda rovinata resta com'è: la vecchia non la aprirebbe comunque. */
    internal fun finishRotation() {
        val old = open { previous } ?: return
        fun renew(file: File, what: String) {
            if (!file.exists()) return
            val bytes = file.readBytes()
            val fresh = open { bytes.isNotEmpty() && Seals.open(key, Seals.about(id, what), bytes.copyOfRange(1, bytes.size)) != null }
            if (!fresh) open { openCard(bytes, what) }?.let { disk.write(file, folder.temp(), sealCard(what, it)) }
        }
        for (name in folder.items.list() ?: throw IOException("documenti non letti")) if (VaultKeys.validId(name)) for (c in CARDS) renew(File(home(name), c), "item/$name")
        renew(folder.catalog, CATALOG)
        open {
            old.fill(0)
            previous = null
        }
    }

    private companion object {
        const val VERSION: Byte = 1
        val CARD = CARDS[0]
        val NEXT = CARDS[1]
        const val CATALOG = "catalog"
        const val SMALL = 4096L
        const val MAX_NEAR = 1024 * 1024
    }
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Per calcolare un'impronta senza scrivere niente. */
internal object Nowhere : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

internal fun InputStream.pour(to: OutputStream, meter: (Int) -> Unit): Long {
    val buffer = ByteArray(SealedFile.SEGMENT)
    var size = 0L
    while (true) {
        val n = read(buffer)
        if (n < 0) return size
        to.write(buffer, 0, n)
        size += n
        meter(n)
    }
}

private fun InputStream.readUpTo(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (out.size() < max) {
        val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** Un file piccolo, già in memoria. */
internal class MemoryChannel(private val data: ByteArray) : SeekableByteChannel {
    private var at = 0L
    private var closed = false

    private fun check() {
        if (closed) throw java.nio.channels.ClosedChannelException()
    }

    @Synchronized override fun read(dst: java.nio.ByteBuffer): Int {
        check()
        if (!dst.hasRemaining()) return 0
        if (at >= data.size) return -1
        val n = minOf(dst.remaining(), data.size - at.toInt())
        dst.put(data, at.toInt(), n)
        at += n
        return n
    }

    @Synchronized override fun position(): Long = at.also { check() }

    @Synchronized override fun position(newPosition: Long): SeekableByteChannel {
        check()
        require(newPosition >= 0)
        at = newPosition
        return this
    }

    override fun size(): Long = data.size.toLong().also { check() }
    override fun write(src: java.nio.ByteBuffer): Int = throw java.nio.channels.NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw java.nio.channels.NonWritableChannelException()
    override fun isOpen() = !closed

    @Synchronized override fun close() {
        closed = true
        data.fill(0)
    }
}
