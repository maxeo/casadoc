package net.maxeo.casadoc.library

import android.system.ErrnoException
import android.system.OsConstants
import net.maxeo.casadoc.developer.requireDisk
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.TextFiles
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.CasadocContent
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.CasadocWriter
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.Manifest
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.format.Visit
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.VideoDocument
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.view.text.TextFile

/** Una riga dell'elenco. */
data class DocumentSummary(
    val id: String,
    val title: String,
    val kind: String,
    val date: String?,
    /** Ultima modifica qui sul telefono (o importazione), in millisecondi. */
    val changed: Long,
    /** False se è come quando è arrivato: [changed] allora è quando è arrivato. */
    val touched: Boolean,
    val audioSeconds: Double,
    val audioCount: Int,
    val attachmentCount: Int,
    /** Quanto occupano testo, immagini, registrazioni e allegati, in byte. */
    val size: Long,
    val preview: String,
    val canRename: Boolean,
    /** La cartella in cui sta, null se è in cima. */
    val folder: String?,
    /** Il file, per una voce che non è un casadoc: il titolo allora è il suo nome. */
    val file: File? = null,
    /** Quando è nato nella libreria, in millisecondi; null se non si sa. */
    val created: Long? = null,
    /** È un video montato che si legge, con almeno un pezzo. */
    val montage: Boolean = false,
    /** L'immagine di un Video CasaDoc, se c'è. */
    val cover: File? = null,
)

/** Un documento o una cartella nel cestino; [from] è la cartella da cui viene, [deleted] in millisecondi, [documents] quanti ne ha una cartella e null per un documento. */
class TrashedEntry(
    val id: String, val title: String, val size: Long, val deleted: Long, val from: String, val documents: Int? = null,
    /** Vero se non è un casadoc: il titolo allora è il nome del file. */
    val file: Boolean = false,
    /** Il titolo del casadoc da cui viene, per una registrazione o un allegato: sta anche in fondo a [from]. */
    val document: String? = null,
)

/** Un documento aperto: il manifesto, il testo e i dati della visita; i file stanno in [folder]. */
class Document(
    val id: String,
    val folder: File,
    val manifest: Manifest,
    val text: String?,
    val visit: Visit?,
    val images: Set<String>,
    /** Il montaggio di un Video CasaDoc; null anche se non si legge, e allora restano le riprese fra gli allegati. */
    val video: VideoProject? = null,
) {
    val canEdit: Boolean get() = manifest.kind == CasadocFormat.KIND_NOTES && manifest.unknownFeatures.isEmpty()
    val canRename: Boolean get() = canRename(manifest)

    fun file(path: String) = File(folder, path)

    companion object {
        fun canRename(m: Manifest) = m.unknownFeatures.isEmpty() &&
            (m.kind == CasadocFormat.KIND_NOTES || m.kind == CasadocFormat.KIND_VISIT || m.kind == CasadocFormat.KIND_VIDEO)
    }
}

sealed interface ImportResult {
    class Added(val id: String) : ImportResult

    /** Lo stesso contenuto c'è già (magari poi modificato qui): si apre quello. */
    class Existing(val id: String, val edited: Boolean) : ImportResult

    /** C'è lo stesso documento con un contenuto diverso: decide chi usa l'app. */
    class Conflict(val pending: PendingImport) : ImportResult
}

/** Un file già controllato ed estratto che aspetta una scelta; [folder] è un temporaneo. */
class PendingImport internal constructor(
    internal val folder: File,
    val title: String,
    val existing: DocumentSummary,
    /** Il documento che c'è già ha modifiche mai uscite da qui. */
    val existingEdited: Boolean,
)

/**
 * La libreria: ogni documento è una cartella `documents/<id>/` con `info.json` (cose dell'app: quando è cambiato, in che cartella
 * sta, le impronte dei file da cui viene o che ne sono usciti) e poi `content/` se è un casadoc (l'archivio estratto, la fonte vera),
 * o `file/` se è un file qualsiasi, che ci sta da solo, com'è e col suo nome vero;
 * le cartelle sono in `folders.json`, i documenti eliminati in `trash/<id>/`. Una cartella eliminata è una voce sola del
 * cestino: `trash/<id nuovo>/` con `folder.json` (lei e le sue sottocartelle) e i suoi documenti in `documents/<id>/`. Una registrazione o un
 * allegato eliminati da un casadoc ci stanno come un file qualsiasi, e `info.json` dice da dove vengono (ItemTrash.kt). Si scrive sempre
 * in un temporaneo dello stesso disco e poi si rinomina: se l'app muore resta la versione di prima o quella nuova, mai una a
 * metà. Un ripristino da una copia (Restored.kt) aspetta intero in `restored/`: se c'è, si finisce di metterlo a posto. Tutto bloccante: si chiama fuori dal thread dell'interfaccia. Senza dipendenze da Android, per i test.
 */
class Library(
    private val root: File,
    private val now: () -> OffsetDateTime = { OffsetDateTime.now() },
    private val freeSpace: () -> Long = { root.usableSpace },
    /** Butta via per sempre un file o una cartella già tolti dalla libreria; può farlo con calma, e se non finisce si riprova al prossimo avvio. */
    private val dispose: (File) -> Unit = { it.deleteRecursively() },
    /** Le cassaforti: una copia prende anche loro, e un ripristino le rimette insieme ai documenti. */
    internal val vaults: VaultPlace? = null,
    /** I progetti dell'editor video: anche loro vanno e tornano con una copia. */
    internal val projects: ProjectPlace? = null,
    /** Un file ha cambiato nome, o è passato da un casadoc al cestino e ritorno: com'era e com'è adesso. Si chiama con la libreria ferma. */
    private val moved: (File, File) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private var ready = false

    internal val documents get() = File(root, "documents")
    private val temporaries get() = File(root, ".temp")

    /** Alla prima operazione: via gli avanzi di un'esecuzione di prima e a posto una sostituzione rimasta a metà. */
    private fun prepare() {
        if (ready) return
        documents.mkdirs()
        temporaries.mkdirs()
        for (old in documents.listFiles().orEmpty().filter { it.name.endsWith(REPLACED) }) {
            val place = File(documents, old.name.removeSuffix(REPLACED))
            if (place.exists() || !old.renameTo(place)) remove(old)
        }
        temporaries.listFiles().orEmpty().forEach(dispose)
        ready = true
        for (home in trash.listFiles().orEmpty()) runCatching { finishItem(home) }
        // se non si riesce la libreria si apre lo stesso, e si riprova la prossima volta
        runCatching { finishRestore() }
    }

    private inline fun <T> locked(block: () -> T): T = synchronized(lock) {
        prepare()
        block()
    }

    /** Per le operazioni di Bundles.kt. */
    internal fun <T> atomically(block: () -> T): T = locked(block)

    internal fun free(): Long = freeSpace()

    internal fun home(id: String) = File(documents, id)
    internal fun content(id: String) = File(home(id), CONTENT)
    internal fun temporary() = File(temporaries, UUID.randomUUID().toString())

    // un casadoc o un file: anche rovinato si deve vedere, per poterlo eliminare
    internal fun present(id: String) = content(id).isDirectory || File(home(id), FILE).isDirectory
    internal fun plain(home: File): File? = File(home, FILE).listFiles()?.firstOrNull { it.isFile }

    /** Toglie [gone] dal suo posto in un colpo solo, e poi lo butta. */
    internal fun remove(gone: File) {
        val temp = temporary()
        dispose(if (gone.renameTo(temp)) temp else gone)
    }

    /** Come [remove], ma o va via intero in un colpo solo o resta com'è, e lancia. [sure] mette sul disco che non c'è più, prima di buttarlo. */
    internal fun withdraw(gone: File, sure: (File) -> Unit) {
        val temp = temporary()
        Files.move(gone.toPath(), temp.toPath(), StandardCopyOption.ATOMIC_MOVE)
        sure(gone.parentFile!!)
        dispose(temp)
    }

    // ---------------------------------------------------------------- elenco e apertura

    /** Tutti i documenti, dal cambiato più di recente. */
    fun list(): List<DocumentSummary> = locked {
        val tree = readFolders()
        documents.listFiles().orEmpty().filter { present(it.name) }
            .map { summary(it.name, tree) }.sortedByDescending { it.changed }
    }

    /** La riga di un documento solo, senza leggere tutti gli altri; null se non c'è. */
    fun summaryOf(id: String): DocumentSummary? = locked { if (present(id)) summary(id) else null }

    private fun summary(id: String, tree: FolderTree = readFolders()): DocumentSummary {
        val info = info(id)
        val folder = tree[info.folder]?.id
        val changed = info.changed
        val touched = info.touched
        if (!content(id).isDirectory) {
            val file = plain(home(id))
            return DocumentSummary(id, file?.name ?: tr(R.string.library_file_unreadable), if (file == null) "" else "file", null, changed, touched, 0.0, 0, 0, file?.length() ?: 0, "", file != null, folder, file, born(info, null))
        }
        return try {
            val m = manifest(id)
            val text = File(content(id), CasadocFormat.TEXT).takeIf { it.isFile }
                ?.let { f -> f.inputStream().use { String(readUpTo(it, 8 * 1024)) } }.orEmpty()
            DocumentSummary(id, m.title, m.kind, m.date, changed, touched, m.audio.sumOf { it.duration }, m.audio.size, m.attachments.size,
                (m.audio.map { it.file } + m.attachments.map { it.file } + CasadocFormat.TEXT).sumOf { File(content(id), it).length() } +
                    File(content(id), "images").listFiles().orEmpty().sumOf { it.length() },
                // il testo di un video è uguale per tutti: dice solo che cos'è
                if (m.kind == CasadocFormat.KIND_VIDEO) "" else Markdown.preview(text.replace("\uFFFD", ""), 160), Document.canRename(m), folder, created = born(info, m),
                cover = if (m.kind == CasadocFormat.KIND_VIDEO) File(content(id), VideoDocument.COVER).takeIf { it.isFile } else null,
                montage = videoOf(id, m)?.clips?.isNotEmpty() == true)
        } catch (e: Exception) {
            // non dovrebbe succedere: si vede comunque nell'elenco, così si può eliminare
            DocumentSummary(id, tr(R.string.library_document_unreadable), "", null, changed, touched, 0.0, 0, 0, 0, "", false, folder, created = born(info, null))
        }
    }

    /**
     * Quando è nato nella libreria. Dalla 0.4.9 è scritto; per quelli di prima vale solo un dato vero che c'è già: l'arrivo se da allora
     * non è cambiato, se no la creazione scritta nel casadoc. Senza, null: non si inventa.
     */
    private fun born(info: Info, m: Manifest?): Long? = info.created ?: info.changed.takeIf { !info.touched } ?: m?.created?.let(::instantOf)

    // «creato» nel casadoc: con il fuso, come lo scrive l'app; senza, in quello del telefono
    private fun instantOf(text: String): Long? = runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.recoverCatching {
        java.time.LocalDateTime.parse(text).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()

    private fun readUpTo(input: InputStream, max: Int): ByteArray {
        val b = ByteArray(max)
        var at = 0
        while (at < max) {
            val n = input.read(b, at, max - at)
            if (n < 0) break
            at += n
        }
        return b.copyOf(at)
    }

    /** Se [id] è un casadoc che c'è. */
    fun exists(id: String): Boolean = locked { content(id).isDirectory }

    /** Se [id] è una voce che c'è, casadoc o file. */
    fun has(id: String): Boolean = locked { present(id) }

    fun open(id: String): Document = locked {
        val folder = content(id)
        if (!folder.isDirectory) throw CasadocException(UiText(R.string.library_document_gone))
        val m = manifest(id)
        val text = File(folder, CasadocFormat.TEXT).takeIf { it.isFile }?.let { CasadocFormat.utf8(it.readBytes(), CasadocFormat.TEXT) }
        val visit = if (m.kind == CasadocFormat.KIND_VISIT) Visit.parse(File(folder, CasadocFormat.VISIT).readBytes(), m) else null
        Document(id, folder, m, text, visit, File(folder, "images").list().orEmpty().toSet(), videoOf(id, m))
    }

    /** Il file di una voce che non è un casadoc, o null. */
    fun file(id: String): File? = locked { if (content(id).isDirectory) null else plain(home(id)) }

    /** Di quale voce è [file], se è uno di quelli della libreria che non stanno in un casadoc. */
    fun idOf(file: File): String? = file.parentFile?.takeIf { it.name == FILE }?.parentFile?.takeIf { it.parentFile == documents }?.name

    /** Di quale voce fa parte [file], anche se è un allegato o una registrazione di un casadoc. */
    fun ownerOf(file: File): String? = generateSequence(file) { it.parentFile }.firstOrNull { it.parentFile == documents }?.name

    /** Il file [path] dentro un casadoc, com'è scritto nel suo manifesto. */
    fun fileIn(id: String, path: String) = File(content(id), path)

    /** Il testo in cui cercare: titolo e testo.md; di una visita i suoi dati, che sono la fonte vera; di un file il nome e, se è un testo, l'inizio. */
    fun searchable(id: String): String = locked {
        val folder = content(id)
        if (!folder.isDirectory) return@locked plain(home(id))?.let(::words).orEmpty()
        val m = manifest(id)
        if (m.kind == CasadocFormat.KIND_VISIT) {
            val v = Visit.parse(File(folder, CasadocFormat.VISIT).readBytes(), m)
            return@locked (listOf(m.title, v.meetingType, v.summary) + v.notes + v.todos.map { it.text } +
                v.sections.flatMap { it.words() } + v.people.map { it.name } +
                v.turns.flatMap { listOf(it.clean, it.verbatim) }).filterNotNull().joinToString("\n")
        }
        if (m.kind == CasadocFormat.KIND_VIDEO) return@locked (listOf(m.title) + videoOf(id, m)?.titles.orEmpty().map { it.text }).joinToString("\n")
        val text = File(folder, CasadocFormat.TEXT)
        if (text.isFile) "${m.title}\n${text.readText()}" else m.title
    }

    private fun words(file: File): String {
        if (!TextFiles.canEdit(file.name, "", kindOf(file, ""))) return file.name
        val bytes = file.inputStream().use { readUpTo(it, minOf(file.length(), MAX_SEARCHED).toInt()) }
        return "${file.name}\n${String(bytes, TextFile(bytes).charset)}"
    }

    // ---------------------------------------------------------------- cartelle

    fun folders(): FolderTree = locked { readFolders() }

    internal fun readFolders(): FolderTree {
        val file = File(root, FOLDERS)
        // se l'indice si rovina i documenti ci sono ancora tutti, in cima
        return if (file.isFile) runCatching { FolderTree.parse(file.readText()) }.getOrDefault(FolderTree()) else FolderTree()
    }

    internal fun writeFolders(all: List<LibraryFolder>) = write(File(root, FOLDERS), FolderTree(all).bytes())

    /** Se il nome è già preso si ferma; con [numbered] ne prende uno libero, come «Foto (2)». */
    fun createFolder(name: String, parent: String?, numbered: Boolean = false): String = locked {
        val tree = readFolders()
        val near = tree.inside(tree[parent]?.id)
        val wanted = if (!numbered) name else FileNames.free(cleanTitle(name.replace('/', '-')), true) { n -> near.any { it.name.equals(n, ignoreCase = true) } }
        val folder = LibraryFolder(UUID.randomUUID().toString(), freeName(tree, wanted, parent, null), tree[parent]?.id)
        writeFolders(tree.all + folder)
        folder.id
    }

    fun renameFolder(id: String, name: String) = locked {
        val tree = readFolders()
        val folder = tree[id] ?: return@locked
        val clean = freeName(tree, name, folder.parent, id)
        writeFolders(tree.all.map { if (it.id == id) it.copy(name = clean) else it })
    }

    /** Manda nel cestino una cartella intera, con le sottocartelle e i documenti, come una voce sola. */
    fun deleteFolder(id: String) = locked {
        val tree = readFolders()
        val folder = tree[id] ?: return@locked
        val gone = tree.under(id)
        val ids = gone.map { it.id }.toSet()
        // prima la voce del cestino, già intera, poi i documenti, per ultimo l'indice: fermandosi in mezzo quelli già spostati si ripristinano, gli altri sono ancora al loro posto
        val temp = temporary()
        File(temp, DOCUMENTS).mkdirs()
        val about = Json.parse(String(FolderTree(gone).bytes())) as JsonObject
        write(File(temp, FOLDER), Json.write(folder.parent?.let { about.with("parent", JsonText(it)) } ?: about).toByteArray())
        write(File(temp, DELETED), now().toInstant().toEpochMilli().toString().toByteArray())
        trash.mkdirs()
        val home = File(trash, UUID.randomUUID().toString())
        move(temp, home)
        for (d in documents.list().orEmpty()) if (present(d) && info(d).folder in ids) move(home(d), File(home, "$DOCUMENTS/$d"))
        writeFolders(tree.all.filter { it.id !in ids })
    }

    /** Mette dei documenti e delle cartelle in [target], o in cima se è null. */
    fun moveTo(target: String?, documents: List<String>, folders: List<String> = emptyList()) = locked {
        val tree = readFolders()
        if (target != null && tree[target] == null) throw CasadocException(UiText(R.string.library_folder_gone))
        for (f in folders) {
            if (!tree.canMove(f, target)) throw CasadocException(UiText(R.string.library_folder_inside_itself))
            tree[f]?.let { freeName(tree, it.name, target, f) }
        }
        if (folders.isNotEmpty()) writeFolders(tree.all.map { if (it.id in folders) it.copy(parent = target) else it })
        for (d in documents) if (present(d)) put(d, target)
        settle(documents)
    }

    /** La cartella in cui sta un documento, null in cima. */
    fun folderOf(id: String): String? = locked { readFolders()[info(id).folder]?.id }

    /**
     * Le cartelle in cui sta un documento o una voce del cestino, dalla cima, comprese quelle che un'eliminazione ha portato via con lei; vuoto
     * se è in cima, null se non si può dire: chi protegge le cartelle allora deve pensare al peggio.
     */
    fun placeOf(id: String): List<String>? = locked {
        val tree = readFolders()
        fun above(folder: String?) = if (folder == null) emptyList() else tree.way(folder).map { it.id }.ifEmpty { null }
        val home = if (present(id)) home(id) else File(trash, id)
        if (!home.isDirectory) return@locked null
        if (isFolder(home)) {
            val (gone, parent) = trashedFolders(home)
            return@locked if (gone.all.isEmpty()) null else above(parent)?.plus(gone.all.map { it.id })
        }
        val info = readInfo(File(home, INFO)) ?: return@locked null
        // quello che viene da un casadoc è protetto quanto lui, anche se intanto ha cambiato cartella
        val from = info.item?.let(ItemOrigin::of)?.document
        val document = from?.let { if (present(it)) home(it) else File(trash, it) }
        above((document?.let { readInfo(File(it, INFO)) } ?: info).folder)
    }

    /** I nomi dei file già presi in ogni cartella, senza contare quelli di [except]: due file uguali di nome nella stessa non ci stanno. */
    internal inner class TakenNames(except: kotlin.collections.Collection<String> = emptyList()) {
        private val all = HashMap<String?, HashSet<String>>()

        init {
            val tree = readFolders()
            for (id in documents.list().orEmpty()) if (id !in except) plain(home(id))?.let { all.getOrPut(tree[info(id).folder]?.id) { HashSet() } += it.name.lowercase() }
        }

        /** [name], o con « (2)», « (3)»… se in [folder] c'è già; da qui in poi è preso. */
        fun take(name: String, folder: String?): String = free(name, isFolder = false, all.getOrPut(folder) { HashSet() })
    }

    // dei file appena arrivati in una cartella: chi trova il suo nome preso ne prende uno libero
    private fun settle(ids: kotlin.collections.Collection<String>) {
        if (ids.none { plain(home(it)) != null }) return
        val tree = readFolders()
        val names = TakenNames(ids)
        for (id in ids) plain(home(id))?.let { called(it, names.take(it.name, tree[info(id).folder]?.id)) }
    }

    internal fun called(file: File, name: String) {
        if (file.name != name) relocate(file, File(file.parentFile, name))
    }

    /** Come [move], ma lo dice a chi del file ricorda qualcosa. */
    internal fun relocate(from: File, to: File) {
        move(from, to)
        moved(from, to)
    }

    // cambiare cartella non è una modifica del documento: resta la sua data
    private fun put(document: String, folder: String?) = write(File(home(document), INFO), info(document).copy(folder = folder).bytes())

    private fun freeName(tree: FolderTree, name: String, parent: String?, self: String?): String {
        // la barra separa le cartelle nel percorso
        val clean = cleanTitle(name.replace('/', '-'))
        if (tree.inside(tree[parent]?.id).any { it.id != self && it.name.equals(clean, ignoreCase = true) }) throw CasadocException(UiText(R.string.library_folder_exists, clean.take(40)))
        return clean
    }

    // ---------------------------------------------------------------- importazione

    /** Legge, controlla ed estrae un casadoc; [progress] riceve i byte estratti e può fermare tutto. */
    fun import(input: InputStream, progress: (Long) -> Boolean = { true }): ImportResult {
        val folder = locked { temporary().also { File(it, CONTENT).mkdirs() } }
        var keep = false
        try {
            val read = CasadocReader(File(folder, CONTENT), freeSpace, progress).read(input)
            return locked {
                val known = documents.list().orEmpty().filter { content(it).isDirectory }
                val same = known.firstOrNull { read.digest in info(it).digests }
                if (same != null) return@locked ImportResult.Existing(same, info(same).edited)
                val born = now().toInstant().toEpochMilli()
                write(File(folder, INFO), Info(born, listOf(read.digest), edited = false, touched = false, created = born).bytes())
                val twin = known.firstOrNull { id -> runCatching { sameDocument(manifest(id), read.manifest) }.getOrDefault(false) }
                if (twin != null) {
                    keep = true
                    return@locked ImportResult.Conflict(PendingImport(folder, read.manifest.title, summary(twin), info(twin).edited))
                }
                val id = UUID.randomUUID().toString()
                move(folder, home(id))
                ImportResult.Added(id)
            }
        } finally {
            if (!keep) folder.deleteRecursively()
        }
    }

    // il formato non ha un'identità del documento: stessa creazione, o stesso titolo e stesso giorno
    private fun sameDocument(a: Manifest, b: Manifest): Boolean {
        if (a.kind != b.kind) return false
        if (a.created != null && b.created != null) return a.created == b.created
        return a.title.equals(b.title, ignoreCase = true) && a.date == b.date
    }

    /** Tiene anche il file nuovo, come documento a sé. */
    fun keepBoth(p: PendingImport): String = locked {
        val id = UUID.randomUUID().toString()
        move(p.folder, home(id))
        id
    }

    /** Il file nuovo prende il posto del documento che c'è. */
    fun replace(p: PendingImport): String = locked {
        val place = home(p.existing.id)
        val old = File(documents, p.existing.id + REPLACED)
        // resta nella cartella dov'era
        readInfo(File(p.folder, INFO))?.let { write(File(p.folder, INFO), it.copy(folder = info(p.existing.id).folder, created = p.existing.created ?: it.created).bytes()) }
        if (place.exists()) move(place, old)
        move(p.folder, place)
        remove(old)
        p.existing.id
    }

    fun discard(p: PendingImport) {
        p.folder.deleteRecursively()
    }

    // ---------------------------------------------------------------- documenti

    fun create(title: String, folder: String? = null): String = newDocument(title, folder)

    /** Un casadoc di appunti senza testo; [attachments] riempie i suoi allegati e ne dà le voci. */
    internal fun newDocument(title: String, folder: String?, attachments: ((File) -> JsonArray)? = null): String {
        val temp = locked { temporary() }
        try {
            val content = File(temp, CONTENT).also { it.mkdirs() }
            val list = attachments?.invoke(content)
            val m = newManifest(title).let { if (list == null) it else it.with("allegati", list) }
            write(File(content, CasadocFormat.MANIFEST), limited(Manifest.of(m).raw))
            write(File(content, CasadocFormat.TEXT), ByteArray(0))
            writeInfo(temp, emptyList(), folder)
            return locked { UUID.randomUUID().toString().also { move(temp, home(it)) } }
        } finally {
            temp.deleteRecursively()
        }
    }

    internal fun newManifest(title: String): JsonObject {
        val time = stamp()
        return JsonObject("formato" to JsonText("casadoc"), "versione" to JsonNumber(CasadocFormat.VERSION.toLong()),
            "tipologia" to JsonText(CasadocFormat.KIND_NOTES), "titolo" to JsonText(cleanTitle(title)), "data" to JsonText(time.take(10)),
            "lingua" to JsonText(tr(R.string.language_tag)), "creato" to JsonText(time), "modificato" to JsonText(time))
    }

    /** Per sempre, senza passare dal cestino. */
    fun delete(id: String) {
        // prima sparisce dall'elenco in un colpo solo, poi si cancella con calma
        val gone = locked { temporary().also { if (home(id).exists()) move(home(id), it) } }
        dispose(gone)
    }

    /** Elimina la nota [id] se è rimasta com'è nata, col titolo [title] e nient'altro; vero se lo ha fatto. */
    fun deleteIfBlank(id: String, title: String): Boolean {
        locked {
            if (!content(id).isDirectory) return false
            val d = open(id)
            val m = d.manifest
            if (!d.canEdit || m.title != cleanTitle(title) || !d.text.isNullOrBlank() || m.audio.isNotEmpty() || m.attachments.isNotEmpty() || d.images.isNotEmpty()) return false
        }
        delete(id)
        return true
    }

    // ---------------------------------------------------------------- cestino

    internal val trash get() = File(root, "trash")
    internal val restored get() = File(root, "restored")

    /**
     * Toglie il documento dalla libreria senza buttarlo: resta com'è, con la cartella in cui stava, finché non lo si ripristina o elimina. Con
     * [copyOf] è la versione di prima di quel documento, e se ne va con lui quando entra in cassaforte.
     */
    fun trash(id: String, copyOf: String? = null) = locked {
        if (!present(id)) return@locked
        trash.mkdirs()
        if (copyOf != null) write(File(home(id), INFO), info(id).copy(copyOf = copyOf).bytes())
        // prima la data, poi lo spostamento: fermandosi in mezzo il documento è ancora nella libreria
        write(File(home(id), DELETED), now().toInstant().toEpochMilli().toString().toByteArray())
        move(home(id), File(trash, id))
    }

    /** Le voci del cestino che sono versioni di prima di [id]. */
    internal fun copiesOf(id: String): List<File> = locked { trash.listFiles().orEmpty().filter { readInfo(File(it, INFO))?.copyOf == id } }

    /** I documenti e le cartelle nel cestino, dall'ultimo eliminato. */
    fun trashed(): List<TrashedEntry> = locked {
        val tree = readFolders()
        trash.listFiles().orEmpty().map { home ->
            if (isFolder(home)) {
                val (inside, parent) = trashedFolders(home)
                val all = File(home, DOCUMENTS).listFiles().orEmpty()
                return@map TrashedEntry(home.name, inside.inside(null).firstOrNull()?.name ?: tr(R.string.library_folder_unreadable),
                    all.sumOf(::weight), deleted(home), tree.path(tree[parent]?.id), all.size)
            }
            val info = readInfo(File(home, INFO))
            info?.item?.let(ItemOrigin::of)?.let { return@map trashedItem(home, it, info.folder, tree) }
            val file = File(home, FILE).isDirectory
            val title = if (file) plain(home)?.name ?: tr(R.string.library_file_unreadable)
            else runCatching { Manifest.parse(File(home, "$CONTENT/${CasadocFormat.MANIFEST}").readBytes()).title }.getOrDefault(tr(R.string.library_document_unreadable))
            TrashedEntry(home.name, title, weight(home), deleted(home), tree.path(tree[info?.folder]?.id), file = file)
        }.sortedByDescending { it.deleted }
    }

    // senza le cose dell'app
    internal fun weight(home: File) = listOf(CONTENT, FILE).sumOf { x -> File(home, x).walkTopDown().filter { it.isFile }.sumOf { it.length() } }

    internal fun deleted(home: File) = runCatching { File(home, DELETED).readText().toLong() }.getOrDefault(home.lastModified())

    internal fun isFolder(home: File) = File(home, DOCUMENTS).isDirectory

    /** Le cartelle di una voce del cestino, con in cima quella eliminata, e la cartella in cui stava; se non si leggono restano i documenti. */
    internal fun trashedFolders(home: File): Pair<FolderTree, String?> = runCatching {
        val text = File(home, FOLDER).readText()
        FolderTree.parse(text) to (Json.parse(text) as JsonObject)["parent"].text
    }.getOrDefault(FolderTree() to null)

    /**
     * Rimette il documento, o la cartella con tutto quello che ha, nella cartella in cui stava, o in cima se intanto non c'è più. Una
     * registrazione o un allegato tornano nel loro casadoc, e se ne dà il titolo; se non c'è più diventano un file come gli altri.
     */
    fun restore(id: String, step: () -> Unit = {}): String? = locked {
        val home = File(trash, id)
        if (!home.isDirectory) throw CasadocException(UiText(R.string.library_not_in_trash))
        if (isFolder(home)) {
            restoreFolder(home)
            return@locked null
        }
        restoreItem(home, step)?.let { return@locked it }
        step()
        move(home, home(id))
        File(home(id), DELETED).delete()
        // chi la rimette fra i documenti la vuole tenere: da qui è un documento come gli altri
        info(id).let { if (it.copyOf != null) write(File(home(id), INFO), it.copy(copyOf = null).bytes()) }
        settle(listOf(id))
        null
    }

    private fun restoreFolder(home: File) {
        val (gone, parent) = trashedFolders(home)
        var tree = readFolders()
        fun add(f: LibraryFolder, parent: String?) {
            // c'è ancora se l'eliminazione, o un altro ripristino, si è fermata a metà
            if (tree[f.id] == null) {
                tree = FolderTree(tree.all + LibraryFolder(f.id, freeFolder(tree, f.name, parent), parent))
            }
            gone.inside(f.id).forEach { add(it, f.id) }
        }
        gone.inside(null).forEach { add(it, tree[parent]?.id) }
        // prima le cartelle, poi i documenti: fermandosi in mezzo la voce resta nel cestino con quelli che mancano
        writeFolders(tree.all)
        val back = File(home, DOCUMENTS).listFiles().orEmpty()
        for (d in back) move(d, home(d.name))
        settle(back.map { it.name })
        remove(home)
    }

    fun deleteTrashed(id: String) = locked { File(trash, id).let { if (it.exists()) remove(it) } }

    /** Via quello che sta nel cestino da più di [days] giorni. */
    fun tidyTrash(days: Int) = locked {
        val limit = now().minusDays(days.toLong()).toInstant().toEpochMilli()
        for (home in trash.listFiles().orEmpty()) if (deleted(home) < limit) remove(home)
    }

    /** Un titolo nuovo; di un file cambia il nome, che se è preso ne prende uno libero. */
    fun rename(id: String, title: String) = locked {
        if (!content(id).isDirectory) {
            val file = plain(home(id)) ?: throw CasadocException(GONE)
            return@locked called(file, TakenNames(listOf(id)).take(renamed(file.name, title), folderOf(id)))
        }
        val m = manifest(id)
        if (!Document.canRename(m)) throw CasadocException(READ_ONLY)
        val name = cleanTitle(title)
        if (name == m.title) return@locked
        save(id, titled(content(id), m, name))
    }

    /** Il manifesto [m] col titolo [name]; lo cambia anche nel testo che sta in [folder], se lì c'è. */
    internal fun titled(folder: File, m: Manifest, name: String): JsonObject {
        val file = File(folder, CasadocFormat.TEXT)
        if ((m.kind == CasadocFormat.KIND_VISIT || m.kind == CasadocFormat.KIND_VIDEO) && file.isFile) {
            // testo.md di una visita o di un video comincia col titolo: si tiene uguale, se è quello del manifesto
            val text = file.readText()
            val old = "# ${VisitText.inline(m.title)}\n"
            if (text.startsWith(old)) write(file, ("# ${VisitText.inline(name)}\n" + text.removePrefix(old)).toByteArray())
        }
        return m.raw.with("titolo", JsonText(name))
    }

    /** Scrive il .casadoc in [target] (rimpiazzato solo a cose fatte) e lo ricontrolla con le regole dell'apertura. */
    fun export(id: String, target: File) {
        val temp = locked { temporary() }
        try {
            locked {
                if (content(id).walkTopDown().sumOf { it.length() } > freeSpace() - CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
                val digest = CasadocWriter.write(content(id), temp)
                val i = info(id)
                // il file che esce si riconosce se torna indietro
                write(File(home(id), INFO), i.copy(digests = (i.digests - digest + digest).takeLast(MAX_DIGESTS), edited = false).bytes())
            }
            temp.inputStream().buffered().use { CasadocReader().read(it) }
            target.parentFile?.mkdirs()
            move(temp, target)
        } finally {
            temp.delete()
        }
    }

    // ---------------------------------------------------------------- modifiche

    /** Il testo intero degli appunti; se è uguale non cambia niente. */
    fun saveText(id: String, text: String) = locked {
        editable(id)
        val data = text.toByteArray()
        if (data.size > CasadocFormat.MAX_TEXT_BYTES) throw CasadocException(UiText(R.string.library_text_over_limit))
        val file = File(content(id), CasadocFormat.TEXT)
        if (file.isFile && file.readBytes().contentEquals(data)) return@locked
        write(file, data)
        touch(id)
    }

    /** Imposta una casella; false se il testo intanto è cambiato e la voce non è più quella. */
    fun setCheckbox(id: String, index: Int, expected: String, done: Boolean): Boolean = locked {
        editable(id)
        val file = File(content(id), CasadocFormat.TEXT)
        val text = Markdown.setCheckbox(file.readText(), index, expected, done) ?: return@locked false
        write(file, text.toByteArray())
        touch(id)
        true
    }

    /** Spunta una cosa da fare di una visita (l'unica parte che si può cambiare). */
    fun setTodo(id: String, todo: String, done: Boolean) = locked {
        val m = manifest(id)
        val file = File(content(id), CasadocFormat.VISIT)
        val json = Visit.json(file.readBytes())
        val visit = Visit.of(json, m)
        val item = visit.todos.firstOrNull { it.id == todo } ?: return@locked
        if (item.done == done) return@locked
        val todos = (json["todos"] as JsonArray).items.map { x ->
            if (x is JsonObject && x["id"].text == todo) x.with("done", JsonBool(done)) else x
        }
        write(file, jsonBytes(json.with("todos", JsonArray(todos))))
        // la stessa casella in testo.md, se c'è: la fonte vera resta visit.json
        val textFile = File(content(id), CasadocFormat.TEXT)
        if (textFile.isFile) {
            val text = textFile.readText()
            val start = VisitText.inline(item.text)
            val box = Markdown.parse(text).filterIsInstance<Markdown.Block.Checkbox>().firstOrNull { it.done == item.done && it.text.startsWith(start) }
            val changed = box?.let { Markdown.setCheckbox(text, it.index, it.text, done) }
            if (changed != null) write(textFile, changed.toByteArray())
        }
        touch(id)
    }

    /** Aggiunge una registrazione spostando [source] (sullo stesso disco) dentro il documento. */
    fun addAudio(id: String, source: File, item: String, title: String, start: String, seconds: Double) = locked {
        val m = editable(id)
        if (m.audio.any { it.id == item }) {
            source.delete()   // già aggiunta prima di un'interruzione
            return@locked
        }
        val head = source.inputStream().use { readUpTo(it, 16) }
        val type = CasadocFormat.sniffAudio(head) ?: throw CasadocException(UiText(R.string.library_recording_not_audio))
        val name = "audio/$item.$type"
        val target = File(content(id), name)
        target.parentFile?.mkdirs()
        move(source, target)
        val entry = JsonObject("id" to JsonText(item), "file" to JsonText(name), "titolo" to JsonText(cleanTitle(title)),
            "inizio" to JsonText(start), "durata_s" to JsonNumber(Math.round(seconds * 10) / 10.0))
        save(id, m.raw.with("audio", JsonArray(items(m.raw, "audio") + entry)))
    }

    /** Aggiunge un allegato copiandolo a pezzi e ne dà l'id; [name] è il nome vero del file, [type] quello dichiarato, [inside] la sua cartella nel casadoc. */
    fun addAttachment(id: String, input: InputStream, name: String, type: String?, inside: String? = null): String {
        val temp = locked { temporary() }
        try {
            receive(input, name, temp)
            return locked {
                val m = editable(id)
                val entry = placeAttachment(content(id), temp, name, type, inside)
                save(id, m.raw.with("allegati", JsonArray(items(m.raw, "allegati") + entry)))
                entry["id"].text!!
            }
        } finally {
            temp.delete()
        }
    }

    /** Un file arrivato da fuori, che resta com'è; lo stesso file riapre quello che c'è (anche se è nel casadoc in cui una volta lo si metteva). */
    fun importFile(input: InputStream, name: String, type: String?, folder: String? = null): ImportResult {
        val temp = locked { temporary() }
        try {
            val digest = FILE_DIGEST + receive(input, name, temp)
            return locked {
                val same = documents.list().orEmpty().firstOrNull { present(it) && digest in info(it).digests }
                if (same != null) ImportResult.Existing(same, info(same).edited) else ImportResult.Added(place(temp, extended(name, temp, type), folder, listOf(digest)))
            }
        } finally {
            temp.delete()
        }
    }

    // a un nome senza estensione si aggiunge quella che dicono i primi byte o il tipo: senza non si saprebbe come mostrarlo
    private fun extended(name: String, file: File, type: String?): String {
        if (FileNames.split(name, false).second.isNotEmpty()) return name
        val head = file.inputStream().use { readUpTo(it, 16) }
        val extension = CasadocFormat.sniffImage(head) ?: "pdf".takeIf { CasadocFormat.isPdf(head) }
            ?: type?.takeIf { it != "text/plain" && it != "application/octet-stream" }?.let { t -> FileTypes.all.firstOrNull { t in it.mimes }?.extension }
        return if (extension == null) name else "$name.$extension"
    }

    /** Un file nuovo in [folder], e ne dà l'id. A differenza di uno importato non se ne cerca uno uguale: due file nuovi sono vuoti tutti e due. [sure] può ancora fermare tutto: poi nasce, e in mezzo la libreria non cambia. */
    fun createFile(input: InputStream, name: String, folder: String?, sure: () -> Unit = {}): String {
        val temp = locked { temporary() }
        try {
            receive(input, name, temp)
            return locked {
                sure()
                place(temp, name, folder, emptyList())
            }
        } finally {
            temp.delete()
        }
    }

    /** Come l'altra, ma [source] si sposta: un video grande non occupa il doppio dello spazio. Con lo stesso [id] si può riprovare senza farne due. */
    fun createFile(source: File, name: String, folder: String?, id: String = UUID.randomUUID().toString()): String = locked {
        if (plain(home(id)) != null || File(trash, id).exists()) source.delete() else place(source, name, folder, emptyList(), id)
        id
    }

    // [file] si sposta per ultimo: se ci si ferma prima è ancora dov'era
    private fun place(file: File, name: String, folder: String?, digests: List<String>, id: String = UUID.randomUUID().toString()): String {
        val home = home(id)
        val at = readFolders()[folder]?.id
        home.mkdirs()
        try {
            writeInfo(home, digests, at)
            val target = File(home, "$FILE/${TakenNames(listOf(id)).take(realName(name), at)}")
            target.parentFile?.mkdirs()
            move(file, target)
        } catch (e: Exception) {
            remove(home)
            throw e
        }
        return id
    }

    /** Cambia il contenuto di un file, se quello che c'è va ancora bene a [expected]; altrimenti dà falso. */
    fun replaceFile(id: String, data: ByteArray, expected: (File) -> Boolean): Boolean = replaceFile(id, data.size.toLong(), expected) { write(it, data) }

    /** Come l'altra, ma [source] si sposta al suo posto: un file grande non passa dalla memoria. */
    fun replaceFile(id: String, source: File, expected: (File) -> Boolean): Boolean = replaceFile(id, 0, expected) { move(source, it) }

    private fun replaceFile(id: String, size: Long, expected: (File) -> Boolean, put: (File) -> Unit): Boolean = locked {
        val file = plain(home(id)) ?: throw CasadocException(GONE)
        if (!expected(file)) return@locked false
        if (freeSpace() < size + CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
        put(file)
        write(File(home(id), INFO), info(id).copy(changed = now().toInstant().toEpochMilli(), edited = true, touched = true).bytes())
        true
    }

    /** Un documento nuovo in [folder], copia di un casadoc usato come modello: ha un'identità sua, e non se ne cerca uno uguale. */
    fun createFrom(input: InputStream, title: String, folder: String?, sure: () -> Unit = {}): String = renewed(input, title) { temp ->
        sure()
        val born = now().toInstant().toEpochMilli()
        write(File(temp, INFO), Info(born, emptyList(), edited = true, touched = true, readFolders()[folder]?.id, born).bytes())
        UUID.randomUUID().toString().also { move(temp, home(it)) }
    }

    /** La stessa copia, ma in un file fuori dalla libreria. */
    fun writeFrom(input: InputStream, title: String, target: File) {
        renewed(input, title) { CasadocWriter.write(File(it, CONTENT), target) }
    }

    // estrae [input] e lo fa nascere adesso: è la data di creazione che distingue due documenti (vedi sameDocument)
    private fun <T> renewed(input: InputStream, title: String, block: (File) -> T): T {
        val temp = locked { temporary().also { File(it, CONTENT).mkdirs() } }
        try {
            val files = File(temp, CONTENT)
            val m = CasadocReader(files, freeSpace).read(input).manifest
            return locked {
                val time = stamp()
                var raw = if (Document.canRename(m)) titled(files, m, cleanTitle(title)) else m.raw
                if (m.kind == CasadocFormat.KIND_NOTES) raw = raw.with("data", JsonText(time.take(10)))
                write(File(files, CasadocFormat.MANIFEST), jsonBytes(Manifest.of(raw.with("creato", JsonText(time)).with("modificato", JsonText(time))).raw))
                block(temp)
            }
        } finally {
            temp.deleteRecursively()
        }
    }

    /** Il file di un allegato, o null se non c'è più. */
    fun attachment(id: String, item: String): File? = locked {
        if (!content(id).isDirectory) null else manifest(id).attachments.firstOrNull { it.id == item }?.let { File(content(id), it.file) }?.takeIf { it.isFile }
    }

    /** Cambia il contenuto di un allegato, se quello che c'è va ancora bene a [expected]; altrimenti dà falso. */
    fun replaceAttachment(id: String, item: String, data: ByteArray, expected: (File) -> Boolean): Boolean = replaceAttachment(id, item, data.size.toLong(), 0, expected) { write(it, data) }

    /** Come l'altra, ma [source] si sposta al suo posto. */
    fun replaceAttachment(id: String, item: String, source: File, expected: (File) -> Boolean): Boolean = replaceAttachment(id, item, source.length(), source.length(), expected) { move(source, it.also { x -> x.parentFile?.mkdirs() }) }

    private fun replaceAttachment(id: String, item: String, size: Long, ready: Long, expected: (File) -> Boolean, put: (File) -> Unit): Boolean = locked {
        val m = editable(id)
        val old = m.attachments.firstOrNull { it.id == item } ?: throw CasadocException(UiText(R.string.library_attachment_gone))
        if (!expected(File(content(id), old.file))) return@locked false
        if (freeSpace() + ready < size + CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
        // un file nuovo accanto al vecchio: finché il manifesto non lo dice, il documento è ancora quello di prima
        val extension = old.file.substringAfter('/').substringAfterLast('.', "")
        val path = "attachments/${UUID.randomUUID()}${if (extension.isEmpty()) "" else ".$extension"}"
        put(File(content(id), path))
        save(id, m.raw.with("allegati", JsonArray(items(m.raw, "allegati").map { x ->
            if (x is JsonObject && x["id"].text == item) x.with("file", JsonText(path)).with("dimensione", JsonNumber(size)) else x
        })))
        remove(File(content(id), old.file))
        true
    }

    /** Il primo allegato che l'app sa mostrare. */
    fun firstShown(id: String): String? = locked {
        manifest(id).attachments.firstOrNull { a -> kindOf(File(content(id), a.file), a.type) != FileKind.OTHER }?.id
    }

    fun kindOf(file: File, type: String): FileKind =
        FileTypes.kindOf(file.inputStream().use { readUpTo(it, FileTypes.HEAD) }, file.name, type)

    // copia in [temp] a pezzi, guardando lo spazio ogni 4 MB; dà l'impronta SHA-256
    internal fun receive(input: InputStream, name: String, temp: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        try {
            FileOutputStream(temp).use { out ->
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (size ushr 22 != (size + n) ushr 22 && freeSpace() < CasadocReader.RESERVE) throw StorageException(UiText(CasadocReader.NO_SPACE))
                    out.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    size += n
                }
                out.fd.sync()
            }
        } catch (e: StorageException) {
            throw e
        } catch (e: IOException) {
            throw if (freeSpace() < CasadocReader.RESERVE) StorageException(UiText(CasadocReader.NO_SPACE))
            else CasadocException(UiText(R.string.library_named_unreadable, name.take(60)))
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    /** Sposta [temp] fra gli allegati del casadoc estratto in [folder], e dà la sua voce del manifesto. */
    internal fun placeAttachment(folder: File, temp: File, name: String, type: String?, inside: String?): JsonObject {
        val head = temp.inputStream().use { readUpTo(it, 16) }
        val sniffed = CasadocFormat.sniffImage(head)
        // di un nome che è tutto un'estensione («.gitignore») resta il nome
        val extension = name.substringAfterLast('.', "").takeIf { x -> x.length in 1..10 && x.length < name.length - 1 && x.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
            ?: sniffed ?: "pdf".takeIf { CasadocFormat.isPdf(head) }
        val known = when {
            sniffed == "jpg" -> "image/jpeg"
            sniffed != null -> "image/$sniffed"
            CasadocFormat.isPdf(head) -> "application/pdf"
            CasadocFormat.isCasadoc(head) -> CasadocFormat.MIME
            else -> FileTypes.mimeOf(name) ?: type?.takeIf(CasadocFormat::validMime) ?: "application/octet-stream"
        }
        val title = if (extension != null && name.endsWith(".$extension")) name.dropLast(extension.length + 1) else name
        val entry = attachmentEntry(title, extension, known, temp.length(), inside)
        val target = File(folder, entry["file"].text!!)
        target.parentFile?.mkdirs()
        move(temp, target)
        return entry
    }

    internal fun attachmentEntry(title: String, extension: String?, type: String, size: Long, inside: String?): JsonObject {
        val item = UUID.randomUUID().toString()
        return JsonObject("id" to JsonText(item), "file" to JsonText("attachments/$item${if (extension == null) "" else ".$extension"}"),
            "titolo" to JsonText(cleanTitle(title.ifBlank { tr(R.string.common_attachment) })), "tipo" to JsonText(type), "dimensione" to JsonNumber(size),
            "aggiunto" to JsonText(stamp()), "folder" to inside?.let(::JsonText))
    }

    enum class Collection(val field: String) { AUDIO("audio"), ATTACHMENTS("allegati") }

    fun renameItem(id: String, list: Collection, item: String, title: String) = locked {
        val m = editable(id)
        val name = cleanTitle(title)
        save(id, m.raw.with(list.field, JsonArray(items(m.raw, list.field).map { x ->
            if (x is JsonObject && x["id"].text == item) x.with("titolo", JsonText(name)) else x
        })))
    }

    /** Per sempre, senza passare dal cestino: vedi [trashItem]. */
    fun deleteItem(id: String, list: Collection, item: String) = locked {
        val m = editable(id)
        val gone: ManifestItem = (if (list == Collection.AUDIO) m.audio else m.attachments).firstOrNull { it.id == item } ?: return@locked
        val left = items(m.raw, list.field).filterNot { it is JsonObject && it["id"].text == item }
        // prima l'elenco, poi il file: se ci si ferma in mezzo resta solo un file che nessuno cita
        save(id, if (left.isEmpty()) m.raw.without(list.field) else m.raw.with(list.field, JsonArray(left)))
        remove(File(content(id), gone.file))
    }

    // ---------------------------------------------------------------- aiuti

    internal fun items(m: JsonObject, field: String): List<JsonValue> = (m[field] as? JsonArray)?.items.orEmpty()

    internal fun manifest(id: String) = Manifest.parse(stored(File(content(id), CasadocFormat.MANIFEST)))

    // un file enorme finirebbe la memoria a ogni avvio: così è solo un documento che non si legge
    private fun stored(file: File): ByteArray =
        if (file.length() > CasadocFormat.MAX_STORED_BYTES) throw IOException("troppo grande") else file.readBytes()

    internal fun editable(id: String): Manifest {
        if (!content(id).isDirectory) throw CasadocException(UiText(R.string.library_document_gone))
        val m = manifest(id)
        if (m.kind != CasadocFormat.KIND_NOTES || m.unknownFeatures.isNotEmpty()) throw CasadocException(READ_ONLY)
        return m
    }

    private fun stamp(): String = now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun touch(id: String) = save(id, manifest(id).raw)

    /** Scrive il manifesto con «modificato» di adesso e segna il documento come cambiato. */
    internal fun save(id: String, m: JsonObject) {
        write(File(content(id), CasadocFormat.MANIFEST), checked(m))
        write(File(home(id), INFO), info(id).copy(changed = now().toInstant().toEpochMilli(), edited = true, touched = true).bytes())
    }

    /** Il manifesto [m] come si scrive, modificato adesso; lancia se non va bene. */
    internal fun checked(m: JsonObject): ByteArray = limited(Manifest.of(m.with("modificato", JsonText(stamp()))).raw)

    internal fun limited(m: JsonObject): ByteArray = jsonBytes(m).also { if (it.size > CasadocFormat.MAX_JSON_BYTES) throw CasadocException(UiText(R.string.library_too_many_entries)) }

    // leggibile, o compatto se con gli spazi supererebbe il tetto del formato
    private fun jsonBytes(v: JsonObject): ByteArray {
        val data = Json.write(v).toByteArray()
        return if (data.size <= CasadocFormat.MAX_JSON_BYTES) data else Json.compact(v).toByteArray()
    }

    internal fun write(target: File, data: ByteArray) {
        val temp = temporary()
        try {
            requireDisk()
            FileOutputStream(temp).use {
                it.write(data)
                it.fd.sync()
            }
            move(temp, target)
        } catch (e: IOException) {
            temp.delete()
            val full = freeSpace() < CasadocReader.RESERVE || generateSequence<Throwable>(e) { it.cause }.take(8).any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
            throw StorageException(UiText(if (full) CasadocReader.NO_SPACE else R.string.library_changes_not_saved))
        }
    }

    internal fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Le cose dell'app per un documento appena arrivato, da mettere nella sua cartella [home]. */
    internal fun writeInfo(home: File, digests: List<String>, folder: String?) = now().toInstant().toEpochMilli().let { born ->
        write(File(home, INFO), Info(born, digests, edited = digests.isEmpty(), touched = digests.isEmpty(), folder, born).bytes())
    }

    // edited: diverso dall'ultima copia importata o esportata; touched: diverso da come è arrivato; created: quando è nato qui, dalla 0.4.9;
    // copyOf: solo nel cestino, di quale documento è la versione di prima; item: solo nel cestino, da quale casadoc viene (ItemTrash.kt). Sta qui e non in un file suo: chi non lo conosce, come una versione di prima, vede un file normale
    internal data class Info(val changed: Long, val digests: List<String>, val edited: Boolean, val touched: Boolean, val folder: String? = null, val created: Long? = null, val item: JsonObject? = null, val copyOf: String? = null) {
        fun bytes() = Json.write(JsonObject("changed" to JsonNumber(changed), "digests" to JsonArray(digests.map(::JsonText)),
            "edited" to JsonBool(edited), "touched" to JsonBool(touched), "folder" to folder?.let(::JsonText), "created" to created?.let { JsonNumber(it) }, "item" to item, "copy_of" to copyOf?.let(::JsonText))).toByteArray()
    }

    /** La cartella scritta in `info.json` di [home], anche se non c'è più; null se è in cima, o se il file non si legge e allora [broken]. */
    internal fun folderIn(home: File, broken: String? = null): String? = readInfo(File(home, INFO)).let { if (it == null) broken else it.folder }

    /** Cambia la cartella scritta in [home], un documento che non è ancora al suo posto; se `info.json` non si legge si rifà. */
    internal fun refile(home: File, folder: String?) = write(File(home, INFO),
        (readInfo(File(home, INFO)) ?: Info(now().toInstant().toEpochMilli(), emptyList(), edited = true, touched = true)).let { it.copy(folder = folder, digests = it.digests.filter { d -> d.length <= 100 }.takeLast(MAX_DIGESTS)) }.bytes())

    internal fun moment() = now().toInstant().toEpochMilli().toString().toByteArray()

    private fun info(id: String): Info = readInfo(File(home(id), INFO)) ?: Info(home(id).lastModified(), emptyList(), edited = true, touched = true)

    internal fun readInfo(file: File): Info? = try {
        val o = Json.parse(String(stored(file))) as JsonObject
        Info((o["changed"] as JsonNumber).raw.toLong(), (o["digests"] as JsonArray).items.mapNotNull { it.text }, (o["edited"] as JsonBool).value, (o["touched"] as JsonBool).value, o["folder"].text,
            (o["created"] as? JsonNumber)?.raw?.toLongOrNull(), o["item"] as? JsonObject, o["copy_of"].text)
    } catch (e: Exception) {
        null
    }

    companion object {
        internal const val CONTENT = "content"
        internal const val FILE = "file"
        internal const val INFO = "info.json"
        internal const val DELETED = "deleted"
        internal const val FOLDER = "folder.json"
        internal const val DOCUMENTS = "documents"
        private const val FOLDERS = "folders.json"

        // anche dentro una cartella del cestino
        private val HOME = Regex("/library/(?:trash/[^/]+/documents|documents|trash)/([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})/")

        /**
         * Di chi è il file [path] per chi ne ricorda qualcosa: il suo documento se è della libreria, se no il percorso stesso. Il documento resta
         * lo stesso quando il file cambia nome o passa dal cestino, e si sa anche quando il file non c'è più.
         */
        fun ownerIn(path: String): String = HOME.find(path.replace(File.separatorChar, '/'))?.groupValues?.get(1) ?: path

        /** Se [path] è di uno dei documenti, o dei file, di [paths]. */
        fun sameOwner(path: String?, paths: Set<String>) = path != null && ownerIn(path).let { o -> paths.any { ownerIn(it) == o } }
        private const val REPLACED = ".replaced"
        private const val MAX_DIGESTS = 50
        // «pdf:» anche per gli altri tipi: così i documenti nati prima da un PDF si riconoscono ancora
        private const val FILE_DIGEST = "pdf:"
        internal val GONE = UiText(R.string.common_file_gone)
        private const val MAX_SEARCHED = 1024L * 1024
        // il disco ne accetta 255: resta posto per un « (2)» e per il «(firmato)» di una copia
        private const val MAX_NAME = 200
        private val READ_ONLY = UiText(R.string.library_read_only)

        /** Un titolo su una riga, da 1 a 200 caratteri. */
        fun cleanTitle(title: String): String {
            val t = title.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(CasadocFormat.MAX_TITLE).trim()
            if (t.isEmpty()) throw CasadocException(UiText(R.string.library_title_empty))
            return if (t.last().isHighSurrogate()) t.dropLast(1) else t
        }

        /** [name], o con un numero in fondo se fra i nomi [taken] (in minuscolo) c'è già; poi c'è anche lui. */
        internal fun free(name: String, isFolder: Boolean, taken: MutableSet<String>): String {
            val (base, extension) = FileNames.split(name, isFolder)
            return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$base ($it)$extension" }.first { taken.add(it.lowercase()) }
        }

        internal fun freeFolder(tree: FolderTree, name: String, parent: String?) = free(name, isFolder = true, tree.inside(parent).mapTo(HashSet()) { it.name.lowercase() })

        /** Il nome vero di un file, senza i caratteri che i dischi non vogliono; se è troppo lungo si accorcia, ma l'estensione resta. */
        fun realName(name: String): String {
            val safe = name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '-' else it }.joinToString("").trim().trimEnd('.', ' ').ifEmpty { tr(R.string.common_file) }
            var (base, extension) = FileNames.split(safe, false)
            if (extension.length > 20) {
                base = safe
                extension = ""
            }
            while ((base + extension).toByteArray().size > MAX_NAME) base = base.dropLast(if (base.last().isLowSurrogate()) 2 else 1)
            return base + extension
        }

        /** Il nome nuovo di un file: l'estensione resta quella di [old], a meno che in [typed] non ce ne sia davvero un'altra («versione 2.1» non l'ha). */
        fun renamed(old: String, typed: String): String {
            val name = realName(typed.ifBlank { throw CasadocException(UiText(R.string.library_name_empty)) })
            val (_, extension) = FileNames.split(old, false)
            val written = FileTypes.extensionOf(FileNames.split(name, false).second)
            val other = written.isNotEmpty() && (FileTypes.of("a.$written") != null || written.length <= 5 && written.any { it in 'a'..'z' } && name.endsWith(".$written"))
            return if (extension.isEmpty() || other || name.endsWith(extension, ignoreCase = true)) name else realName(name + extension)
        }

        /** Il nome con cui un allegato esce dal suo casadoc. */
        fun nameOf(attachment: ManifestItem): String {
            val extension = attachment.file.substringAfter('/').substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            return realName(if (attachment.title.endsWith(extension, ignoreCase = true)) attachment.title else attachment.title + extension)
        }

        /** Il nome del file per un titolo, senza i caratteri che i dischi non vogliono. */
        fun fileName(title: String, extension: String): String {
            val safe = title.map { if (it in "\\/:*?\"<>|" || it < ' ') '-' else it }.joinToString("").trim().trimEnd('.').take(120)
            return safe.ifEmpty { tr(R.string.library_default_file_name) } + extension
        }
    }
}
