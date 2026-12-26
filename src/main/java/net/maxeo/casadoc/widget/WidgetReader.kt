package net.maxeo.casadoc.widget

import androidx.annotation.DrawableRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.TextFiles
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Markdown
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.lock.covers
import net.maxeo.casadoc.ui.sizeText
import net.maxeo.casadoc.ui.typeName
import net.maxeo.casadoc.view.text.TextFile
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Quello che si è scelto di vedere in un widget. */
sealed interface WidgetChoice {
    data class One(val document: String) : WidgetChoice

    /** Una cartella di Documenti; null è la cima, che per «Documenti recenti» vuol dire tutti. */
    data class Documents(val folder: String?) : WidgetChoice
    data class Phone(val folder: File) : WidgetChoice

    fun encoded(): String = when (this) {
        is One -> "one:$document"
        is Documents -> "documents:${folder.orEmpty()}"
        is Phone -> "phone:${folder.path}"
    }

    companion object {
        fun decode(text: String?): WidgetChoice? {
            val rest = text?.substringAfter(':') ?: return null
            return when (text.substringBefore(':')) {
                "one" -> One(rest)
                "documents" -> Documents(rest.ifEmpty { null })
                "phone" -> Phone(File(rest))
                else -> null
            }
        }
    }
}

/** Una cosa da aprire, scritta in un testo: un documento, una cartella di Documenti (vuota è la cima), un file o una cartella del telefono. */
sealed interface WidgetTarget {
    data class OfLibrary(val document: String) : WidgetTarget
    data class LibraryPlace(val folder: String?) : WidgetTarget
    data class OnPhone(val file: File) : WidgetTarget

    val key: String get() = when (this) {
        is OfLibrary -> "d:$document"
        is LibraryPlace -> "l:${folder.orEmpty()}"
        is OnPhone -> "p:${file.path}"
    }

    companion object {
        fun of(key: String?): WidgetTarget? {
            val rest = key?.drop(2) ?: return null
            return when (key.take(2)) {
                "d:" -> OfLibrary(rest)
                "l:" -> LibraryPlace(rest.ifEmpty { null })
                "p:" -> OnPhone(File(rest))
                else -> null
            }
        }
    }
}

/** Una riga di un elenco; [key] torna indietro toccandola. [done] c'è solo per le cose da fare, [block] per il testo di una nota. */
data class WidgetRow(val key: String, val text: String, val detail: String? = null, @DrawableRes val icon: Int = 0, val done: Boolean? = null, val block: Markdown.Block? = null)

/** Perché un widget non ha niente da mostrare. */
enum class WidgetProblem { CHOOSE, GONE_DOCUMENT, GONE_FOLDER, ACCESS, LOCKED, PROTECTED }

sealed interface WidgetContent {
    class Problem(val why: WidgetProblem) : WidgetContent

    /** [empty] si dice se non ci sono righe; [more] che nell'app ce ne sono altre; [ticks] che le righe si spuntano. */
    class Rows(val title: String, val rows: List<WidgetRow>, val empty: Int, val open: WidgetTarget, val count: String? = null, val more: Boolean = false, val ticks: Boolean = false) : WidgetContent
}

/** Che cosa protegge il blocco dell'app. */
class WidgetLock(val scope: LockScope = LockScope.OFF, val folders: Set<String> = emptySet())

/**
 * Legge dai documenti e dalle cartelle quello che i widget mostrano. Tutto bloccante, e senza Android: si prova sul PC. Quello che è
 * protetto da [lock] non lo dà mai, nemmeno ad app sbloccata: la schermata iniziale la vede chiunque.
 */
class WidgetReader(private val library: Library, private val granted: () -> Boolean, private val lock: () -> WidgetLock = { WidgetLock() }) {
    /** Se la cartella [folder] di Documenti, o quello che c'è dentro, è protetto. */
    fun protects(tree: FolderTree, folder: String?): Boolean = lock().let { covers(it.scope, it.folders, if (folder != null && tree[folder] == null) null else tree.way(folder).map { f -> f.id }) }

    /** Se il documento [id] è protetto; nel dubbio sì, se il blocco c'è. */
    fun protects(id: String): Boolean = lock().let { l -> covers(l.scope, l.folders, if (l.scope != LockScope.FOLDERS) null else runCatching { library.placeOf(id) }.getOrNull()) }

    /** I documenti che si possono mostrare. */
    fun visible(tree: FolderTree = library.folders()): List<DocumentSummary> = library.list().filterNot { protects(tree, it.folder) }

    private fun problemOf(id: String) = when {
        lock().scope != LockScope.FOLDERS && protects(id) -> WidgetProblem.PROTECTED
        !library.has(id) -> WidgetProblem.GONE_DOCUMENT
        protects(id) -> WidgetProblem.PROTECTED
        else -> null
    }?.let(WidgetContent::Problem)

    fun recent(choice: WidgetChoice?): WidgetContent {
        val at = choice as? WidgetChoice.Documents ?: return WidgetContent.Problem(WidgetProblem.CHOOSE)
        val tree = library.folders()
        val folder = tree[at.folder]
        if (at.folder != null && folder == null) return WidgetContent.Problem(WidgetProblem.GONE_FOLDER)
        if (protects(tree, folder?.id)) return WidgetContent.Problem(WidgetProblem.PROTECTED)
        val all = visible(tree).filter { inside(tree, it, at.folder) }
        return WidgetContent.Rows(folder?.name ?: tr(R.string.widget_recent), all.take(MAX).map(::row), R.string.widget_empty_recent, WidgetTarget.LibraryPlace(folder?.id), more = all.size > MAX)
    }

    fun folder(choice: WidgetChoice?): WidgetContent = when (choice) {
        is WidgetChoice.Phone -> phone(choice.folder)
        is WidgetChoice.Documents -> {
            val tree = library.folders()
            val folder = tree[choice.folder]
            if (choice.folder != null && folder == null) WidgetContent.Problem(WidgetProblem.GONE_FOLDER)
            else if (protects(tree, folder?.id)) WidgetContent.Problem(WidgetProblem.PROTECTED)
            else {
                val all = tree.inside(folder?.id).filterNot { protects(tree, it.id) }.map { WidgetRow(WidgetTarget.LibraryPlace(it.id).key, it.name, icon = R.drawable.ic_widget_folder) } + visible(tree).filter { it.folder == folder?.id }.map(::row)
                WidgetContent.Rows(folder?.name ?: "CasaDoc", all.take(MAX), R.string.widget_empty_folder, WidgetTarget.LibraryPlace(folder?.id), more = all.size > MAX)
            }
        }
        else -> WidgetContent.Problem(WidgetProblem.CHOOSE)
    }

    private fun phone(folder: File): WidgetContent {
        // i file del telefono li nasconde solo il blocco di tutta l'app
        if (lock().scope == LockScope.APP) return WidgetContent.Problem(WidgetProblem.PROTECTED)
        if (!granted()) return WidgetContent.Problem(WidgetProblem.ACCESS)
        if (!folder.isDirectory) return WidgetContent.Problem(WidgetProblem.GONE_FOLDER)
        // le ultime cose arrivate per prime: di solito è una cartella in cui ne arrivano
        val all = FileList.list(folder, SortOrder(SortBy.DATE, descending = true), hidden = false) ?: return WidgetContent.Problem(WidgetProblem.ACCESS)
        return WidgetContent.Rows(folder.name, all.take(MAX).map {
            WidgetRow(WidgetTarget.OnPhone(it.file).key, it.name, if (it.folder) null else "${sizeText(it.size)} · ${day(it.modified)}", if (it.folder) R.drawable.ic_widget_folder else iconOf(it.name))
        }, R.string.widget_empty_folder, WidgetTarget.OnPhone(folder), more = all.size > MAX)
    }

    fun note(choice: WidgetChoice?): WidgetContent {
        val id = (choice as? WidgetChoice.One)?.document ?: return WidgetContent.Problem(WidgetProblem.CHOOSE)
        problemOf(id)?.let { return it }
        val target = WidgetTarget.OfLibrary(id)
        fun rows(title: String, blocks: List<Markdown.Block>) = blocks.filter { it is Markdown.Block.Rule || Markdown.textOf(it).isNotBlank() }.let { all ->
            WidgetContent.Rows(title, all.take(MAX).map { WidgetRow(target.key, Markdown.textOf(it).take(MAX_TEXT), block = it) }, R.string.widget_empty_note, target, more = all.size > MAX)
        }
        library.file(id)?.let { file ->
            val bytes = file.inputStream().use { it.readNBytesUpTo(MAX_READ) }
            val text = String(bytes, TextFile(bytes).charset)
            return rows(file.nameWithoutExtension, if (TextFiles.isMarkdown(file.name)) Markdown.parse(text) else text.lines().filter { it.isNotBlank() }.map { Markdown.Block.Paragraph(it, 0) }.let { b -> b.map { it.copy(text = plain(it.text)) } })
        }
        val d = document(id) ?: return WidgetContent.Problem(WidgetProblem.GONE_DOCUMENT)
        val text = d.text ?: d.visit?.let { v -> (listOfNotNull(v.summary) + v.notes).joinToString("\n\n") }.orEmpty()
        return rows(d.manifest.title, Markdown.parse(text.take(MAX_READ)).let { b ->
            // il titolo è già in cima al widget
            if ((b.firstOrNull() as? Markdown.Block.Heading)?.let { it.level == 1 && inline(it.text) == d.manifest.title } == true) b.drop(1) else b
        })
    }

    fun todo(choice: WidgetChoice?): WidgetContent {
        val id = (choice as? WidgetChoice.One)?.document ?: return WidgetContent.Problem(WidgetProblem.CHOOSE)
        problemOf(id)?.let { return it }
        val d = document(id) ?: return WidgetContent.Problem(WidgetProblem.GONE_DOCUMENT)
        val all = tasks(d)
        val left = all.count { it.done == false }
        return WidgetContent.Rows(d.manifest.title, all.take(MAX), R.string.widget_empty_todo, WidgetTarget.OfLibrary(id),
            if (all.isEmpty()) null else if (left == 0) tr(R.string.widget_todo_none_left) else trCount(R.plurals.widget_todo_left, left, left), all.size > MAX, ticks = d.canEdit || d.visit != null)
    }

    /** Le caselle di un documento, nell'ordine in cui ci sono; la chiave dice quale, e com'era scritta. */
    private fun tasks(d: Document): List<WidgetRow> =
        d.visit?.todos?.map { WidgetRow("v${it.id}", it.text, done = it.done) }
            ?: Markdown.parse(d.text.orEmpty()).filterIsInstance<Markdown.Block.Checkbox>().map { WidgetRow("c${it.index}:${it.text}", inline(it.text).take(MAX_TEXT), done = it.done) }

    /** Quante caselle ha un casadoc, e quante da fare; null se non si legge o non si può spuntare. */
    fun tasksOf(id: String): Pair<Int, Int>? = document(id)?.takeIf { it.canEdit || it.visit != null }?.let(::tasks)?.let { all -> all.size to all.count { it.done == false } }

    /** Spunta la casella [key]; falso se il documento è cambiato e lì non c'è più quella voce. Gli errori sono quelli della libreria. */
    fun tick(document: String, key: String, done: Boolean): Boolean {
        if (key.startsWith('v')) {
            val before = document(document)?.visit?.todos?.any { it.id == key.drop(1) } == true
            if (before) library.setTodo(document, key.drop(1), done)
            return before
        }
        val index = key.drop(1).substringBefore(':').toIntOrNull() ?: return false
        return library.setCheckbox(document, index, key.substringAfter(':'), done)
    }

    /** Se [key] è di quelle che un widget con questa scelta può aprire: la chiave passa dalla schermata iniziale, che è un'altra app. */
    fun allows(choice: WidgetChoice?, key: String?): Boolean {
        val target = WidgetTarget.of(key) ?: return false
        return when (choice) {
            is WidgetChoice.One -> target == WidgetTarget.OfLibrary(choice.document)
            is WidgetChoice.Documents -> library.folders().let { tree ->
                when (target) {
                    is WidgetTarget.OfLibrary -> library.has(target.document) && within(tree, library.folderOf(target.document), choice.folder)
                    is WidgetTarget.LibraryPlace -> within(tree, target.folder, choice.folder)
                    is WidgetTarget.OnPhone -> false
                }
            }
            is WidgetChoice.Phone -> target is WidgetTarget.OnPhone && (target.file == choice.folder || target.file.parentFile == choice.folder && target.file.name != "..")
            null -> false
        }
    }

    /** I documenti di cui si può mostrare il testo. */
    fun hasText(d: DocumentSummary) = if (d.file == null) d.kind.isNotEmpty() else !TextFiles.isTable(d.file.name) && !TextFiles.isCode(d.file.name) && TextFiles.isTextExtension(d.file.extension.lowercase())

    private fun inside(tree: FolderTree, d: DocumentSummary, folder: String?) = within(tree, d.folder, folder)
    private fun within(tree: FolderTree, at: String?, folder: String?) = folder == null || tree.way(at).any { it.id == folder }

    // rovinato o sparito: per chi guarda il widget non c'è più
    private fun document(id: String): Document? = try {
        library.open(id)
    } catch (e: Exception) {
        null
    }

    private fun row(d: DocumentSummary) = WidgetRow(WidgetTarget.OfLibrary(d.id).key, d.title, "${typeName(d)} · ${day(d.changed)}",
        d.file?.let { iconOf(it.name) } ?: when (d.kind) {
            CasadocFormat.KIND_VISIT -> R.drawable.ic_widget_visit
            CasadocFormat.KIND_VIDEO -> R.drawable.ic_widget_film
            else -> R.drawable.ic_widget_document
        })

    companion object {
        /** Le righe di un elenco: oltre, in un widget non si scorre, e tutte insieme devono passare alla schermata iniziale. */
        const val MAX = 40
        private const val MAX_TEXT = 400
        private const val MAX_READ = 48 * 1024
        private const val PLAIN = "\\`*_[]()#!>+.-"

        /** Un testo di Markdown senza i segni. */
        fun inline(text: String) = Markdown.inline(text).filterIsInstance<Markdown.Inline.Text>().joinToString("") { it.text }

        // una riga di un file di testo, da mostrare com'è
        private fun plain(text: String) = text.map { if (it in PLAIN) "\\$it" else "$it" }.joinToString("")

        // il giorno e non «ieri» o l'ora: il widget resta com'è anche domani
        internal fun day(millis: Long, today: LocalDate = LocalDate.now()): String =
            Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().let { if (it.year == today.year) Formats.dayAndMonth(it) else Formats.shortDate(it) }

        @DrawableRes private fun iconOf(name: String) = when (Category.of(name)) {
            Category.PHOTOS -> R.drawable.ic_widget_gallery
            Category.VIDEOS -> R.drawable.ic_widget_film
            Category.AUDIO -> R.drawable.ic_widget_music
            Category.DOCUMENTS -> R.drawable.ic_widget_document
            Category.ARCHIVES -> R.drawable.ic_widget_archive
            Category.APPS -> R.drawable.ic_widget_app
            null -> R.drawable.ic_widget_file
        }
    }
}

private fun java.io.InputStream.readNBytesUpTo(max: Int): ByteArray {
    val b = ByteArray(max)
    var at = 0
    while (at < max) {
        val n = read(b, at, max - at)
        if (n < 0) break
        at += n
    }
    return b.copyOf(at)
}
