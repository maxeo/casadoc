package net.maxeo.casadoc.library

import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.CasadocWriter
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.StorageException
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.UUID
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr

// Più documenti insieme: metterli in un casadoc o in un archivio, e il giro al contrario. Tutto bloccante; annullando non resta niente.

/** Un file scelto in Documenti: in quello che si crea si chiama [name] e sta in [folder] («Bollette/2026», vuoto in cima). Senza [file] è un casadoc, da scrivere. */
class Picked(val id: String, val folder: String, val name: String, val size: Long, val modified: Long, val file: File?) {
    val path get() = if (folder.isEmpty()) name else "$folder/$name"
}

/** Dei documenti e delle cartelle intere: [folders] sono tutte le cartelle, ognuna dopo quella che la contiene. */
class Selection(val folders: List<String>, val files: List<Picked>) {
    val size get() = files.sumOf { it.size }
}

private val DRIVE = Regex("([A-Za-z]):")

/** Quello che c'è in [documents] e in [folders], coi nomi che avranno fuori; [portable] li fa andare bene anche a Windows. */
fun Library.select(documents: Collection<String>, folders: Collection<String>, portable: Boolean = false): Selection = atomically {
    val tree = folders()
    val all = list().sortedBy { it.title.lowercase() }
    val within = all.groupBy { it.folder }
    val dirs = ArrayList<String>()
    val files = ArrayList<Picked>()
    fun folderName(name: String) = if (portable) Library.realName(name) else name.map { if (it == '\\' || it == '/' || it.isISOControl()) '-' else it }.joinToString("").replace(DRIVE, "$1").trim().let { if (it.all { c -> c == '.' }) "_" else it }

    fun level(path: String, inside: List<LibraryFolder>, own: List<DocumentSummary>) {
        // in un archivio anche una cartella e un file con lo stesso nome si darebbero fastidio
        val taken = HashSet<String>()
        for (f in inside) {
            val name = Library.free(folderName(f.name), isFolder = true, taken)
            val here = if (path.isEmpty()) name else "$path/$name"
            dirs += here
            level(here, tree.inside(f.id), within[f.id].orEmpty())
        }
        for (d in own) {
            if (d.kind.isEmpty()) throw CasadocException(UiText(R.string.library_bundle_damaged))
            val name = d.file?.name ?: Library.realName(d.title + CasadocFormat.EXTENSION)
            files += Picked(d.id, path, Library.free(name, isFolder = false, taken), d.size, d.changed, d.file)
        }
    }
    // chi sta già in una cartella scelta entra con lei
    fun covered(folder: String?) = tree.way(folder).any { it.id in folders }
    level("", tree.all.filter { it.id in folders && !covered(it.parent) }, all.filter { it.id in documents && !covered(it.folder) })
    Selection(dirs, files)
}

/** Conta i byte che passano. */
private class Watched(input: InputStream, private val passed: (Int) -> Unit) : FilterInputStream(input) {
    override fun read(): Int = super.read().also { if (it >= 0) passed(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) passed(it) }
}

internal class Meter(private val total: Long, private val progress: Progress) {
    private var done = 0L

    fun through(input: InputStream, name: String): InputStream = Watched(input) { n ->
        done += n
        // i manifesti dei casadoc non erano nel conto
        progress.step(minOf(done, total), total, name)
    }
}

internal fun Library.requireSpace(size: Long) {
    if (size > free() - CasadocReader.RESERVE) throw StorageException(UiText(R.string.common_no_space_on_phone))
}

// scrive il casadoc di un documento senza segnarlo come uscito: l'originale non cambia
internal fun Library.writeCasadoc(id: String, target: File, meter: Meter?, name: String) = atomically {
    CasadocWriter.write(open(id).folder, target) { meter?.through(it, name) ?: it }
}

/** Un casadoc nuovo in [into] con dentro una copia di quello che si è scelto, cartelle comprese; i casadoc entrano come file. Ne dà l'id. */
fun Library.putInCasadoc(documents: Collection<String>, folders: Collection<String>, title: String, into: String?, progress: Progress): String {
    val chosen = select(documents, folders)
    if (chosen.files.isEmpty()) throw CasadocException(UiText(R.string.library_bundle_empty))
    if (chosen.files.any { it.folder.isNotEmpty() && !CasadocFormat.validFolder(it.folder) }) throw CasadocException(UiText(R.string.library_bundle_too_deep))
    requireRoom(title, chosen)
    requireSpace(chosen.size)
    val meter = Meter(chosen.size, progress)
    progress.step(0, chosen.size, "")
    return newDocument(title, into) { content ->
        val piece = File(content.parentFile, "piece")
        JsonArray(chosen.files.map { p ->
            if (p.file == null) writeCasadoc(p.id, piece, meter, p.name)
            else p.file.inputStream().use { receive(meter.through(it, p.name), p.name, piece) }
            placeAttachment(content, piece, p.name, null, p.folder.ifEmpty { null })
        })
    }
}

// il manifesto ha un tetto: meglio dirlo prima di copiare
private fun Library.requireRoom(title: String, chosen: Selection) {
    val entries = chosen.files.map { p ->
        val extension = p.name.substringAfterLast('.', "").takeIf { it.length <= 10 }
        attachmentEntry(p.name, extension, FileTypes.mimeOf(p.name) ?: CasadocFormat.MIME, maxOf(p.size, 1_000_000), p.folder.ifEmpty { null })
    }
    try {
        limited(newManifest(title).with("allegati", JsonArray(entries)))
    } catch (e: CasadocException) {
        throw CasadocException(UiText(R.string.library_bundle_too_many, chosen.files.size))
    }
}

/** Un archivio nuovo in [into] con quello che si è scelto: i file col loro nome, i casadoc come `.casadoc`. Ne dà l'id. */
fun Library.compress(
    documents: Collection<String>, folders: Collection<String>, name: String, into: String?, format: ArchiveFormat, level: CompressionLevel, password: String?, progress: Progress,
): String {
    val chosen = select(documents, folders, portable = true)
    if (chosen.files.isEmpty() && chosen.folders.isEmpty()) throw CasadocException(UiText(R.string.library_nothing_to_compress))
    val work = atomically { temporary().also { it.mkdirs() } }
    try {
        val target = File(work, Library.realName("$name.${format.extension}"))
        Archives.write(chosen.folders.map { Archives.Source(it, null, 0, System.currentTimeMillis()) } + chosen.files.map { p ->
            Archives.Source(p.path, p.file ?: File(work, UUID.randomUUID().toString()), p.size, p.modified, if (p.file != null) null else { f -> writeCasadoc(p.id, f, null, p.name) })
        }, target, format, password, progress, level)
        return createFile(target, target.name, into)
    } finally {
        work.deleteRecursively()
    }
}

/** Un file da portare in Documenti, nella cartella [folder] di quella che nasce; [write] lo mette nel posto che gli si dà. */
private class Arrival(val folder: List<String>, val name: String, val write: (File) -> Unit)

/** Arrivato, ma non ancora al suo posto; senza [name] è un casadoc. */
private class Landed(val id: String, val home: File, val name: String?, val digests: List<String>)

private const val ARRIVED = "arrived"

/** Quanti file e cartelle si portano in Documenti in una volta: l'elenco li rilegge tutti a ogni modifica. */
const val MAX_ARRIVALS = 5_000

private fun Library.land(stage: File, x: Arrival): Landed {
    val id = UUID.randomUUID().toString()
    val home = File(stage, id).also { it.mkdirs() }
    val file = File(home, ARRIVED)
    x.write(file)
    if (!file.inputStream().use { s -> CasadocFormat.isCasadoc(ByteArray(8).also { s.read(it) }) }) return Landed(id, home, x.name, emptyList())
    val content = File(home, Library.CONTENT).also { it.mkdirs() }
    return try {
        val read = file.inputStream().use { CasadocReader(content, ::free).read(it) }
        file.delete()
        Landed(id, home, null, listOf(read.digest))
    } catch (e: CasadocException) {
        // rovinato: resta un file com'era
        content.deleteRecursively()
        Landed(id, home, x.name, emptyList())
    }
}

private fun Library.settleIn(x: Landed, folder: String?, names: Library.TakenNames) {
    if (x.name != null) {
        val file = File(x.home, "${Library.FILE}/${names.take(Library.realName(x.name), folder)}")
        file.parentFile?.mkdirs()
        move(File(x.home, ARRIVED), file)
    }
    writeInfo(x.home, x.digests, folder)
    move(x.home, home(x.id))
}

// prepara tutto da parte, e solo alla fine fa comparire la cartella nuova con quello che contiene
private fun Library.arrive(name: String, into: String?, folders: List<List<String>>, files: List<Arrival>): String {
    if (files.size + folders.size > MAX_ARRIVALS) throw CasadocException(UiText(R.string.archive_too_many_for_documents, MAX_ARRIVALS))
    val stage = atomically { temporary().also { it.mkdirs() } }
    try {
        val landed = files.map { it.folder to land(stage, it) }
        return atomically {
            var tree = readFolders()
            fun add(name: String, parent: String?): String {
                val clean = Library.cleanTitle(name.replace('/', '-').ifBlank { tr(R.string.common_folder) })
                return LibraryFolder(UUID.randomUUID().toString(), Library.freeFolder(tree, clean, parent), parent).also { tree = FolderTree(tree.all + it) }.id
            }
            val ids = HashMap<List<String>, String>()
            ids[emptyList()] = add(name, tree[into]?.id)
            fun idOf(path: List<String>): String = ids[path] ?: idOf(path.dropLast(1)).let { add(path.last(), it) }.also { ids[path] = it }
            folders.forEach(::idOf)
            landed.forEach { idOf(it.first) }
            writeFolders(tree.all)
            val names = TakenNames()
            for ((path, x) in landed) settleIn(x, idOf(path), names)
            idOf(emptyList())
        }
    } finally {
        stage.deleteRecursively()
    }
}

/** Gli allegati di un casadoc in una cartella nuova accanto a lui, che prende il suo titolo: i casadoc tornano casadoc. Ne dà l'id. */
fun Library.unpackCasadoc(document: String, progress: Progress): String {
    val d = open(document)
    val all = d.manifest.attachments
    if (all.isEmpty()) throw CasadocException(UiText(R.string.library_no_attachments))
    val size = all.sumOf { d.file(it.file).length() }
    requireSpace(size)
    val meter = Meter(size, progress)
    return arrive(d.manifest.title, folderOf(document), emptyList(), all.map { a ->
        Arrival(a.folder?.split('/').orEmpty(), Library.nameOf(a)) { target ->
            d.file(a.file).inputStream().use { receive(meter.through(it, a.title), a.title, target) }
        }
    })
}

/** Porta in Documenti quello che c'è in [folder], una cartella di lavoro dell'app: i file si spostano. Dà l'id della cartella nuova [name], in [into]. */
fun Library.adopt(folder: File, name: String, into: String?): String {
    val all = folder.walkTopDown().drop(1).toList()
    fun path(f: File) = f.relativeTo(folder).invariantSeparatorsPath.split('/')
    return arrive(name, into, all.filter { it.isDirectory }.map(::path), all.filter { it.isFile }.map { f -> Arrival(path(f).dropLast(1), f.name) { move(f, it) } })
}

/** Una copia di un allegato, nella cartella del suo casadoc: un documento a sé. Ne dà l'id. */
fun Library.copyOut(document: String, item: String, progress: Progress): String {
    val d = open(document)
    val a = d.manifest.attachments.firstOrNull { it.id == item } ?: throw CasadocException(UiText(R.string.library_attachment_gone))
    val size = d.file(a.file).length()
    requireSpace(size)
    val meter = Meter(size, progress)
    val stage = atomically { temporary().also { it.mkdirs() } }
    try {
        val x = land(stage, Arrival(emptyList(), Library.nameOf(a)) { target -> d.file(a.file).inputStream().use { receive(meter.through(it, a.title), a.title, target) } })
        atomically { settleIn(x, folderOf(document), TakenNames()) }
        return x.id
    } finally {
        stage.deleteRecursively()
    }
}

/** Copia fra gli allegati di [document] i file [ids] di Documenti: loro restano dove sono. */
fun Library.attachFrom(document: String, ids: List<String>, progress: Progress) {
    val files = ids.map { file(it) ?: throw CasadocException(UiText(R.string.common_file_gone)) }
    val size = files.sumOf { it.length() }
    requireSpace(size)
    val meter = Meter(size, progress)
    for (f in files) f.inputStream().use { addAttachment(document, meter.through(it, f.name), f.name, null) }
}
