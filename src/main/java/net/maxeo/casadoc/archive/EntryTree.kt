package net.maxeo.casadoc.archive

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Una voce dell'archivio: [index] è la sua posizione, [path] il nome diviso in cartelle e già ripulito. */
internal class Item(val index: Int, val path: List<String>, val folder: Boolean, val size: Long, val modified: Long) {
    fun entry() = ArchiveEntry(path.joinToString("/"), folder, size, if (folder) 0 else 1, modified)
}

/** Le voci di un archivio messe a cartelle; di due con lo stesso nome vale l'ultima. */
internal class EntryTree(all: List<Item>) {
    val items: List<Item> = all.associateBy { it.folder to it.path }.values.sortedBy { it.index }
    private val files = items.filter { !it.folder }.associateBy { it.path.joinToString("/") }

    fun list(path: String): List<ArchiveEntry> {
        val parts = split(path)
        return under(parts).filter { it.path.size > parts.size }.groupBy { it.path[parts.size] to (it.folder || it.path.size > parts.size + 1) }.map { (key, inside) ->
            val inner = inside.filter { !it.folder }
            val own = inside.firstOrNull { it.path.size == parts.size + 1 }
            ArchiveEntry((parts + key.first).joinToString("/"), key.second, inner.sumOf { it.size }, inner.size, own?.modified ?: 0)
        }.sortedWith(compareBy<ArchiveEntry> { !it.folder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun files() = files.values.map { it.entry() }

    fun file(e: ArchiveEntry): Item? = files[e.path]

    fun under(parts: List<String>) = if (parts.isEmpty()) items else items.filter { it.path.size >= parts.size && it.path.subList(0, parts.size) == parts }

    /** Le voci di [e], di una cartella tutto il contenuto. */
    fun of(e: ArchiveEntry) = if (e.folder) under(split(e.path)).filter { it.folder || it.path.size > split(e.path).size } else listOfNotNull(file(e))

    fun split(path: String) = if (path.isEmpty()) emptyList() else path.split('/')
}

/** I nomi scritti negli archivi, che possono essere vecchi, strani o fatti apposta per far danni. */
internal object Names {
    private const val MAX_DEPTH = 100
    private val DRIVE = Regex("^[A-Za-z]:")

    /** Le cartelle e il nome di una voce, senza risalite, radici e unità; null per quelle da non mostrare. */
    fun split(name: String): List<String>? {
        val parts = name.replace(DRIVE, "").split('/', '\\').map { p -> p.filterNot { it.isISOControl() } }.filter { it.isNotBlank() && it != "." && it != ".." }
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

    fun isUtf8(b: ByteArray) = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b))
        true
    } catch (e: CharacterCodingException) {
        false
    }

    fun decode(b: ByteArray) = String(b, if (isUtf8(b)) Charsets.UTF_8 else LEGACY)
}
