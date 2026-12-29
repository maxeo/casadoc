package net.maxeo.casadoc.archive

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Una voce come si legge dall'archivio: [index] è la sua posizione, [path] il nome diviso in cartelle e già ripulito. */
internal class Found(val index: Int, val path: List<String>, val folder: Boolean, val size: Long, val modified: Long)

/**
 * Una voce messa al suo posto. Possono essere centinaia di migliaia: di suo ha solo il nome, il resto del percorso è della cartella [parent],
 * che è una sola per tutte.
 */
internal sealed class Item(val parent: Folder?, val name: String) {
    abstract val index: Int
    abstract val size: Long
    abstract val modified: Long

    /** Il percorso «a/b»; vuoto per la radice. */
    val path: String get() = if (parent?.parent == null) name else "${parent.path}/$name"

    /** La riga da mostrare, sapendo già che la cartella è [inside]. */
    fun entry(inside: String = parent?.path.orEmpty()) = ArchiveEntry(if (inside.isEmpty()) name else "$inside/$name", this is Folder, size, if (this is Folder) count else 1, modified)
}

internal class FileItem(parent: Folder, name: String, override val index: Int, override val size: Long, override val modified: Long) : Item(parent, name)

/** Una cartella: scritta nell'archivio, o solo nominata dai file che contiene, e allora [index] è -1. */
internal class Folder(parent: Folder?, name: String) : Item(parent, name) {
    override var index = -1
        private set
    override var modified = 0L
        private set

    /** Di tutto quello che c'è dentro. */
    override var size = 0L
        private set
    var count = 0
        private set
    val depth: Int = if (parent == null) 0 else parent.depth + 1

    /** Quello che contiene, nell'ordine in cui si mostra: c'è dopo [close]. */
    var children: Array<Item> = NONE
        private set

    // servono solo mentre si riempie
    private var folders: HashMap<String, Folder>? = null
    private var files: HashMap<String, FileItem>? = null

    /** Il posto di [e] sotto questa cartella; [made] sa delle cartelle nuove. Un file non si aggiunge alla sua cartella: lo fa [put]. */
    fun place(e: Found, made: (Folder) -> Unit = {}): Item {
        var at = this
        for (i in 0 until if (e.folder) e.path.size else e.path.size - 1) at = at.inner(e.path[i], made)
        if (!e.folder) return FileItem(at, e.path.last(), e.index, e.size, e.modified)
        at.index = e.index
        at.modified = e.modified
        return at
    }

    private fun inner(name: String, made: (Folder) -> Unit): Folder {
        val all = folders ?: HashMap<String, Folder>().also { folders = it }
        return all[name] ?: Folder(this, name).also {
            all[name] = it
            made(it)
        }
    }

    fun put(f: FileItem) {
        (files ?: HashMap<String, FileItem>().also { files = it })[f.name] = f
    }

    /** Finito di riempire: ordina, conta e lascia andare quello che non serve più. Dà la posizione della prima voce che c'è dentro. */
    fun close(): Int {
        // fra nomi uguali a meno delle maiuscole viene prima chi è prima nell'archivio
        val inner = folders.orEmpty().values.map { it to it.close() }.sortedBy { it.second }
        val own = files.orEmpty().values.sortedBy { it.index }
        folders = null
        files = null
        size = inner.sumOf { it.first.size } + own.sumOf { it.size }
        count = inner.sumOf { it.first.count } + own.size
        val byName = compareBy(String.CASE_INSENSITIVE_ORDER, Item::name)
        children = (inner.map { it.first }.sortedWith(byName) + own.sortedWith(byName)).toTypedArray()
        return minOf(if (index < 0) Int.MAX_VALUE else index, inner.firstOrNull()?.second ?: Int.MAX_VALUE, own.firstOrNull()?.index ?: Int.MAX_VALUE)
    }

    private companion object {
        val NONE = emptyArray<Item>()
    }
}

/** Le voci di un archivio messe a cartelle; di due con lo stesso nome vale l'ultima. Prima si riempie con [add], poi [close]. */
internal class EntryTree {
    private val top = Folder(null, "")
    private var folders = 0
    private var letters = 0L
    private var files: List<FileItem> = emptyList()

    /** Vero se di cartelle o di nomi ce n'è più di quanti ne può avere un archivio vero: tenerli riempirebbe la memoria. */
    val full get() = folders >= MAX_FOLDERS || letters >= MAX_LETTERS

    fun add(e: Found) {
        val item = top.place(e) {
            folders++
            letters += it.name.length
        }
        if (item is FileItem) {
            letters += item.name.length
            item.parent!!.put(item)
        }
    }

    fun close() = apply {
        top.close()
        files = under(top).filterIsInstance<FileItem>()
    }

    // le righe si fanno quando si guardano: tutte insieme peserebbero più dell'elenco
    fun list(path: String): List<ArchiveEntry> = folder(path)?.children.orEmpty().let { all -> Rows(all.size) { all[it].entry(path) } }

    fun files(): List<ArchiveEntry> = files.let { all -> Rows(all.size) { all[it].entry() } }

    fun file(path: String): FileItem? {
        val name = path.substringAfterLast('/')
        return folder(path.substringBeforeLast('/', ""))?.children?.firstOrNull { it is FileItem && it.name == name } as FileItem?
    }

    private fun folder(path: String): Folder? {
        var at: Folder = top
        if (path.isNotEmpty()) for (name in path.split('/')) at = at.children.firstOrNull { it is Folder && it.name == name } as Folder? ?: return null
        return at
    }

    /** Le voci sotto [path], nell'ordine dell'archivio. */
    fun under(path: String): List<Item> = if (path.isEmpty()) under(top) else (folder(path)?.let(::under).orEmpty() + listOfNotNull(file(path))).sortedBy { it.index }

    private fun under(f: Folder): List<Item> = ArrayList<Item>().also { collect(f, it) }.apply { sortBy { it.index } }

    /** Le voci di [entries], delle cartelle tutto il contenuto, nell'ordine dell'archivio. */
    fun of(entries: List<ArchiveEntry>): List<Item> {
        val out = ArrayList<Item>()
        for ((parent, wanted) in entries.groupBy { it.path.substringBeforeLast('/', "") }) {
            val (folders, files) = wanted.partition { it.folder }.let { (a, b) -> a.mapTo(HashSet()) { it.name } to b.mapTo(HashSet()) { it.name } }
            for (x in folder(parent)?.children.orEmpty()) if (x is Folder && x.name in folders) collect(x, out) else if (x is FileItem && x.name in files) out += x
        }
        return out.apply { sortBy { it.index } }
    }

    // le cartelle solo nominate non sono voci
    private fun collect(f: Folder, into: MutableList<Item>) {
        if (f.index >= 0) into += f
        for (x in f.children) if (x is Folder) collect(x, into) else into += x
    }

    private class Rows(override val size: Int, private val make: (Int) -> ArchiveEntry) : AbstractList<ArchiveEntry>(), RandomAccess {
        override fun get(index: Int) = if (index in 0 until size) make(index) else throw IndexOutOfBoundsException()
    }

    private companion object {
        const val MAX_FOLDERS = 300_000
        const val MAX_LETTERS = 32L shl 20
    }
}

/** I nomi scritti negli archivi, che possono essere vecchi, strani o fatti apposta per far danni. */
internal object Names {
    private const val MAX_DEPTH = 100
    private val DRIVE = Regex("^[A-Za-z]:")

    /** Le cartelle e il nome di una voce, senza risalite, radici e unità; null per quelle da non mostrare. */
    fun split(name: String): List<String>? {
        // i nomi sono centinaia di migliaia: il lavoro lento si fa solo su quelli che ne hanno bisogno
        val local = if (name.getOrNull(1) == ':') name.replace(DRIVE, "") else name
        val parts = local.split('/', '\\').map { p -> if (p.any { it.isISOControl() }) p.filterNot { it.isISOControl() } else p }.filter { it.isNotBlank() && it != "." && it != ".." }
        return parts.takeIf { it.isNotEmpty() && it.size <= MAX_DEPTH && it[0] != "__MACOSX" && it.last() != ".DS_Store" }
    }

    /** Un nome che si può dare a un file anche sulla memoria condivisa, che non accetta quello che non accetta Windows. */
    fun forDisk(part: String): String {
        var name = part.map { if (it in "<>:\"|?*/\\" || it.isISOControl()) '_' else it }.joinToString("")
        if (name.isBlank() || name == "." || name == "..") name = "_"
        val extension = name.substringAfterLast('.', "").takeIf { it.length in 1..10 && it.length < name.length - 1 }?.let { ".$it" }.orEmpty()
        // al più 255 byte, tenendo posto per un « (12)»
        var base = name.removeSuffix(extension)
        while ((base + extension).toByteArray().size > 240) base = base.dropLast(if (base.length > 1 && base[base.length - 2].isHighSurrogate()) 2 else 1)
        return base + extension
    }

    // i DOS e i Windows italiani scrivevano gli accenti così; Android potrebbe non averla
    val LEGACY: Charset = runCatching { Charset.forName("IBM850") }.getOrDefault(Charsets.ISO_8859_1)

    fun isUtf8(b: ByteArray) = b.all { it >= 0 } || try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b))
        true
    } catch (e: CharacterCodingException) {
        false
    }

    fun decode(b: ByteArray) = String(b, if (isUtf8(b)) Charsets.UTF_8 else LEGACY)
}
