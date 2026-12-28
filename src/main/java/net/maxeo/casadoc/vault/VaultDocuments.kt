package net.maxeo.casadoc.vault

import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.TextFiles
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.Manifest
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.format.Visit
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.library.VisitText
import net.maxeo.casadoc.view.text.TextFile

/** Una riga dell'elenco della cassaforte. */
class VaultSummary(
    val id: String, val title: String, val kind: String, val date: String?, val changed: Long, val size: Long, val preview: String, val canRename: Boolean,
    /** La cartella in cui sta, null in cima o se non c'è più. */
    val folder: String?,
    /** Il percorso del file, per una voce che non è un casadoc. */
    val path: String?,
    /** Quando è finita nel cestino. */
    val trashed: Long?,
    /** Aperto, negli screenshot si vede nero: qui se ne dice solo il nome (vedi [VaultCover]). */
    val covered: Boolean = false,
)

/** Un testo rimasto da scrivere quando la cassaforte [vault] si è chiusa: [bytes] prende il posto di quello con l'impronta [before], e di nessun altro. */
class UnsavedText(val vault: String, val item: String, val before: String?, val bytes: ByteArray)

/**
 * I documenti di una cassaforte aperta come li conosce la libreria: titoli, cartelle, ricerca, cestino, scrittura. Quello che sta sul disco
 * lo sa [SealedStore]; qui non si scrive nessun file. Tutto bloccante.
 */
class VaultDocuments(val store: SealedStore, private val library: Library, private val now: () -> Long = System::currentTimeMillis) {
    private fun bytes(id: String, path: String, max: Long = CasadocFormat.MAX_STORED_BYTES.toLong()): ByteArray? {
        val e = store.item(id)[path] ?: return null
        if (e.size > max) throw IOException("troppo grande")
        return store.stream(id, path).use { it.readBytes() }
    }

    private fun info(x: SealedItem): JsonObject = runCatching { Json.parse(String(bytes(x.id, Library.INFO)!!)) as JsonObject }.getOrDefault(JsonObject())
    private fun plain(x: SealedItem): SealedEntry? = x.entries.firstOrNull { !it.derived && it.path.startsWith("${Library.FILE}/") }
    private fun isCasadoc(x: SealedItem) = x[MANIFEST] != null

    fun manifest(id: String): Manifest = Manifest.parse(bytes(id, MANIFEST) ?: throw VaultException(VaultProblem.GONE))

    // ---------------------------------------------------------------- elenco

    /** Tutto, dal cambiato più di recente; anche il cestino, che si riconosce da [VaultSummary.trashed]. */
    fun list(): List<VaultSummary> {
        val tree = store.folders()
        return store.items().map { summary(it, tree) }.sortedByDescending { it.changed }
    }

    private fun summary(x: SealedItem, tree: FolderTree): VaultSummary {
        val info = info(x)
        val folder = tree[info["folder"].text]?.id
        val changed = (info["changed"] as? JsonNumber)?.raw?.toLongOrNull() ?: 0
        if (!isCasadoc(x)) {
            val file = plain(x)
            return VaultSummary(x.id, file?.path?.substringAfterLast('/') ?: tr(R.string.library_file_unreadable), if (file == null) "" else "file", null, changed, file?.size ?: 0, "", file != null, folder, file?.path, x.trashed, VaultCover.of(x))
        }
        return try {
            val m = manifest(x.id)
            val text = if (VaultCover.of(x) || m.kind == CasadocFormat.KIND_VIDEO || x[TEXT] == null) "" else store.stream(x.id, TEXT).use { s -> String(ByteArray(8 * 1024).let { b -> b.copyOf(maxOf(0, s.readFully(b))) }) }
            VaultSummary(x.id, m.title, m.kind, m.date, changed, x.size, Markdown.preview(text.replace("\uFFFD", ""), 160), Document.canRename(m), folder, null, x.trashed, VaultCover.of(x))
        } catch (e: VaultException) {
            if (e.problem == VaultProblem.CLOSED) throw e
            unreadable(x, changed, folder)
        } catch (e: Exception) {
            unreadable(x, changed, folder)
        }
    }

    // si vede comunque, così si può portare fuori o eliminare
    private fun unreadable(x: SealedItem, changed: Long, folder: String?) = VaultSummary(x.id, tr(R.string.library_document_unreadable), "", null, changed, x.size, "", false, folder, null, x.trashed, VaultCover.of(x))

    private fun java.io.InputStream.readFully(b: ByteArray): Int {
        var n = 0
        while (n < b.size) n += read(b, n, b.size - n).also { if (it < 0) return n }
        return n
    }

    /** Vero se dentro [id] c'è [query]: si decifra adesso e non resta nessun indice. Le stesse cose in cui cerca la libreria. */
    fun matches(id: String, query: String): Boolean = Search.matches(words(store.item(id)), query)

    private fun words(x: SealedItem): String {
        if (!isCasadoc(x)) {
            val e = plain(x) ?: return ""
            val name = e.path.substringAfterLast('/')
            val head = store.stream(x.id, e.path).use { s -> ByteArray(minOf(e.size, MAX_SEARCHED).toInt()).let { b -> b.copyOf(s.readFully(b)) } }
            return if (!TextFiles.canEdit(name, "", FileTypes.kindOf(head.copyOf(minOf(head.size, FileTypes.HEAD)), name, ""))) name else "$name\n${String(head, TextFile(head).charset)}"
        }
        val m = manifest(x.id)
        if (m.kind == CasadocFormat.KIND_VISIT) bytes(x.id, "${Library.CONTENT}/${CasadocFormat.VISIT}")?.let { Visit.parse(it, m) }?.let { v ->
            return (listOf(m.title, v.meetingType, v.summary) + v.notes + v.todos.map { it.text } + v.sections.flatMap { it.words() } + v.people.map { it.name } +
                v.turns.flatMap { listOf(it.clean, it.verbatim) }).filterNotNull().joinToString("\n")
        }
        return m.title + "\n" + (bytes(x.id, TEXT)?.let(::String).orEmpty())
    }

    // ---------------------------------------------------------------- scrittura

    /** Cambia [id] in un colpo solo: [put] sono i suoi file nuovi. [touched]: è una modifica del documento, non solo della sua cartella. */
    private fun change(id: String, put: Map<String, ByteArray> = emptyMap(), manifest: JsonObject? = null, folder: String? = KEEP, touched: Boolean = true, remove: Set<String> = emptySet(), more: List<SealedSource> = emptyList()): SealedItem = store.folder.working {
        val x = store.item(id)
        val time = now()
        var info = info(x)
        if (touched) info = info.with("changed", JsonNumber(time)).with("edited", JsonBool(true)).with("touched", JsonBool(true))
        if (folder !== KEEP) info = if (folder == null) info.without("folder") else info.with("folder", JsonText(folder))
        val all = put.map { (path, b) -> SealedSource(path, b, time) } + more + listOfNotNull(
            SealedSource(Library.INFO, whole(info, time).let(Json::write).toByteArray(), time, near = true), manifest?.let { SealedSource(MANIFEST, library.checked(it), time, near = true) })
        store.edit(id, x.revision, all, remove)
    }

    // la libreria rifiuta un info.json a cui manca qualcosa, e fuori di qui deve tornare buono
    private fun whole(o: JsonObject, time: Long): JsonObject = listOf("changed" to JsonNumber(time), "digests" to JsonArray(emptyList()), "edited" to JsonBool(true), "touched" to JsonBool(true))
        .fold(o) { a, (name, value) -> if (a[name] == null) a.with(name, value) else a }

    private fun freshInfo(folder: String?): SealedSource = now().let { t ->
        SealedSource(Library.INFO, Json.write(whole(JsonObject("created" to JsonNumber(t), "folder" to folder?.let(::JsonText)), t)).toByteArray(), t, near = true)
    }

    /** Un appunto nuovo, vuoto. */
    fun createNote(title: String, folder: String?): String = store.add(listOf(
        SealedSource(MANIFEST, Manifest.of(library.newManifest(title)).bytes(), now(), near = true), SealedSource(TEXT, ByteArray(0), now()), freshInfo(folder))).id

    /** Un file, vuoto o arrivato da fuori; il nome si numera se in [folder] c'è già. */
    fun createFile(name: String, folder: String?, source: (path: String) -> SealedSource = { SealedSource(it, ByteArray(0), now()) }, progress: net.maxeo.casadoc.files.Progress = net.maxeo.casadoc.files.Progress()): String =
        store.add(listOf(source("${Library.FILE}/${freeName(Library.realName(name), folder, null)}"), freshInfo(folder)), progress = progress).id

    private fun freeName(name: String, folder: String?, self: String?): String {
        val tree = store.folders()
        val taken = store.items().filter { it.id != self && it.trashed == null && !isCasadoc(it) && tree[info(it)["folder"].text]?.id == folder }.mapNotNullTo(HashSet()) { plain(it)?.path?.substringAfterLast('/')?.lowercase() }
        return Library.free(name, isFolder = false, taken)
    }

    /** Il testo che si modifica: quello di un appunto, o il file. */
    fun textPath(id: String): String = store.item(id).let { x -> if (isCasadoc(x)) TEXT else plain(x)?.path ?: throw VaultException(VaultProblem.GONE) }

    fun canEdit(id: String): Boolean = store.item(id).let { x ->
        if (isCasadoc(x)) manifest(id).let { it.kind == CasadocFormat.KIND_NOTES && it.unknownFeatures.isEmpty() }
        else plain(x)?.let { e -> TextFiles.canEdit(e.path.substringAfterLast('/'), "", kind(id, e.path)) } == true
    }

    fun kind(id: String, path: String, type: String = ""): FileKind = store.stream(id, path).use { s -> FileTypes.kindOf(ByteArray(FileTypes.HEAD).let { b -> b.copyOf(s.readFully(b)) }, path.substringAfterLast('/'), type) }

    fun read(id: String, path: String, max: Long): ByteArray = bytes(id, path, max) ?: ByteArray(0)

    /** Riscrive il testo di [id]; se è uguale non cambia niente. */
    fun saveText(id: String, data: ByteArray) {
        val x = store.item(id)
        val path = textPath(id)
        if (x[path]?.size == data.size.toLong() && bytes(id, path, Long.MAX_VALUE).contentEquals(data)) return
        change(id, mapOf(path to data), if (isCasadoc(x)) manifest(id).raw else null)
    }

    /** Scrive [x] se il suo documento è ancora quello di allora; falso se intanto è cambiato, e allora non tocca niente. */
    fun save(x: UnsavedText): Boolean = store.folder.working {
        val now = store.item(x.item)[textPath(x.item)]?.sha256
        val same = x.vault == store.id && (now == x.before || now == MessageDigest.getInstance("SHA-256").digest(x.bytes).hex())
        if (same) saveText(x.item, x.bytes)
        same
    }

    fun rename(id: String, title: String) {
        val x = store.item(id)
        if (!isCasadoc(x)) {
            val e = plain(x) ?: throw VaultException(VaultProblem.GONE)
            val old = e.path.substringAfterLast('/')
            val name = freeName(Library.renamed(old, title), store.folders()[info(x)["folder"].text]?.id, id)
            if (name == old) return
            // il nome è legato al file cifrato: si riscrive passando dalla memoria a pezzi, mai dal disco
            change(id, touched = false, remove = setOf(e.path), more = listOf(SealedSource("${Library.FILE}/$name", e.size, e.modified) { store.stream(id, e.path) }))
            return
        }
        val m = manifest(id)
        if (!Document.canRename(m)) throw CasadocException(UiText(R.string.library_read_only))
        val name = Library.cleanTitle(title)
        if (name == m.title) return
        // il testo di una visita o di un video comincia col titolo: si tiene uguale
        val head = "# ${VisitText.inline(m.title)}\n"
        val text = if (m.kind == CasadocFormat.KIND_NOTES) null else bytes(id, TEXT)?.let(::String)?.takeIf { it.startsWith(head) }
        change(id, text?.let { mapOf(TEXT to ("# ${VisitText.inline(name)}\n" + it.removePrefix(head)).toByteArray()) }.orEmpty(), m.raw.with("titolo", JsonText(name)))
    }

    /** Se aperto si vede nero negli screenshot; non è una modifica del documento. */
    fun cover(id: String, on: Boolean) = VaultCover.set(store, id, on)

    // ---------------------------------------------------------------- miniature

    /** La miniatura messa da parte per [id], che portandolo fuori non esce. */
    fun picture(id: String): ByteArray? = bytes(id, PICTURE)

    /** [allowed] si guarda col turno in mano: se intanto si è passati a Massima, le miniature sono già state tolte e non devono tornare. */
    fun savePicture(id: String, image: ByteArray, allowed: () -> Boolean = { true }) = store.folder.working { if (allowed()) store.edit(id, store.item(id).revision, listOf(SealedSource(PICTURE, image, now(), derived = true))) }

    /** In Massima non ne resta nessuna. */
    fun dropPictures() = store.items().filter { it[PICTURE] != null }.forEach { x -> store.folder.working { store.edit(x.id, store.item(x.id).revision, remove = setOf(PICTURE)) } }

    // ---------------------------------------------------------------- cartelle

    private fun freeFolder(tree: FolderTree, name: String, parent: String?, self: String?): String {
        val clean = Library.cleanTitle(name.replace('/', '-'))
        if (tree.inside(parent).any { it.id != self && it.name.equals(clean, ignoreCase = true) }) throw CasadocException(UiText(R.string.library_folder_exists, clean.take(40)))
        return clean
    }

    fun createFolder(name: String, parent: String?): String {
        val tree = store.folders()
        val f = LibraryFolder(UUID.randomUUID().toString(), freeFolder(tree, name, tree[parent]?.id, null), tree[parent]?.id)
        store.writeFolders(FolderTree(tree.all + f))
        return f.id
    }

    fun renameFolder(id: String, name: String) {
        val tree = store.folders()
        val f = tree[id] ?: return
        val clean = freeFolder(tree, name, f.parent, id)
        store.writeFolders(FolderTree(tree.all.map { if (it.id == id) it.copy(name = clean) else it }))
    }

    fun move(target: String?, documents: List<String>, folders: List<String> = emptyList()) {
        val tree = store.folders()
        if (target != null && tree[target] == null) throw CasadocException(UiText(R.string.library_folder_gone))
        for (f in folders) {
            if (!tree.canMove(f, target)) throw CasadocException(UiText(R.string.library_folder_inside_itself))
            tree[f]?.let { freeFolder(tree, it.name, target, f) }
        }
        if (folders.isNotEmpty()) store.writeFolders(FolderTree(tree.all.map { if (it.id in folders) it.copy(parent = target) else it }))
        for (d in documents) {
            val x = store.item(d)
            val e = plain(x).takeIf { !isCasadoc(x) }
            val old = e?.path?.substringAfterLast('/')
            val name = old?.let { freeName(it, target, d) }
            if (name == old) change(d, folder = target, touched = false)
            else change(d, folder = target, touched = false, remove = setOf(e!!.path), more = listOf(SealedSource("${Library.FILE}/$name", e.size, e.modified) { store.stream(d, e.path) }))
        }
    }

    /** Quelli che stanno in [folder] o sotto, non nel cestino. */
    fun under(folder: String): List<String> {
        val tree = store.folders()
        val ids = tree.under(folder).map { it.id }
        return store.items().filter { it.trashed == null && tree[info(it)["folder"].text]?.id in ids }.map { it.id }
    }

    /** I documenti vanno nel cestino, le cartelle no: ripristinandoli tornano in cima. */
    fun deleteFolder(id: String) {
        under(id).forEach(::trash)
        val gone = store.folders().under(id).map { it.id }.toSet()
        store.writeFolders(FolderTree(store.folders().all.filter { it.id !in gone }))
    }

    // ---------------------------------------------------------------- cestino

    fun trash(id: String) = store.trash(id, now())

    fun restore(id: String) {
        val x = store.item(id)
        store.restore(id)
        // intanto può essere arrivato un file con lo stesso nome
        if (!isCasadoc(x)) move(store.folders()[info(x)["folder"].text]?.id, listOf(id))
    }

    fun delete(id: String) = store.delete(id)

    /** Le date sono cifrate: i giorni si contano aprendo. */
    fun tidyTrash() = now().let { store.tidyTrash(it - KEEP_DAYS * 24L * 60 * 60 * 1000, it) }

    companion object {
        const val KEEP_DAYS = 30
        internal const val MANIFEST = "${Library.CONTENT}/${CasadocFormat.MANIFEST}"
        internal const val TEXT = "${Library.CONTENT}/${CasadocFormat.TEXT}"
        private const val PICTURE = "derived/picture"
        private const val MAX_SEARCHED = 1024L * 1024
        // un oggetto suo, riconosciuto per identità: «nessuna cartella» è null
        private val KEEP = String(charArrayOf('='))
    }
}
