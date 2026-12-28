package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.tools.PageRanges
import net.maxeo.casadoc.pdf.tools.PdfPasswordException
import net.maxeo.casadoc.pdf.tools.PdfSource
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.pdf.tools.ShrinkLevel
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.sizeText
import java.io.File
import java.util.UUID

/** Dove vanno i PDF nuovi: accanto all'originale. */
sealed interface PdfPlace {
    class Folder(val place: NewPlace) : PdfPlace

    /** Fra gli allegati del casadoc [document], nella sua cartella [inside]. */
    class Attachments(val document: String, val inside: String?) : PdfPlace
}

enum class PdfTool { SPLIT, COMPRESS, LOCK, UNLOCK }

enum class SplitMode { CHOSEN, EVERY, SINGLE }

/** Il PDF aperto su cui si usa uno strumento; [addPages] ci aggiunge pagine con lo scanner, dove si può. Le password stanno solo qui, in memoria: se Android chiude l'app si riscrivono. */
class PdfToolUse(val file: File, val place: PdfPlace, name: String, val addPages: (() -> Unit)? = null) {
    /** Il nome che si vede: negli allegati di un casadoc quello di [file] è solo un codice. */
    val name = if (name.endsWith(".pdf", true)) name else "$name.pdf"

    /** Che cosa si è scelto; null finché si guarda l'elenco degli strumenti. */
    var tool by mutableStateOf<PdfTool?>(null)

    /** null finché non si è guardato il file. */
    var locked by mutableStateOf<Boolean?>(null)
    var signed by mutableStateOf(false)
    var password by mutableStateOf("")
    var repeated by mutableStateOf("")
    var problem by mutableStateOf<UiText?>(null)

    /** Si sta provando ad aprirlo. */
    var checking by mutableStateOf(false)

    /** Quante pagine ha, quando lo si è aperto. */
    var count by mutableStateOf<Int?>(null)
    var level by mutableStateOf(ShrinkLevel.MEDIUM)
    var mode by mutableStateOf(SplitMode.CHOSEN)
    var pages by mutableStateOf("")
    var every by mutableStateOf("2")

    /** I gruppi di pagine che ne usciranno, uno per file; null se quello che si è scritto non va. */
    fun groups(): List<List<Int>>? {
        val n = count ?: return null
        return when (mode) {
            SplitMode.CHOSEN -> PageRanges.parse(pages, n)?.takeIf { it.isNotEmpty() }?.let(::listOf)
            SplitMode.EVERY -> every.toIntOrNull()?.takeIf { it in 1..n }?.let { PageRanges.every(it, n) }
            SplitMode.SINGLE -> PageRanges.every(1, n)
        }
    }
}

/** Uno dei PDF da unire; [id] lo distingue anche se è lo stesso file due volte. */
class PdfPiece(val file: File, val id: Int) {
    var count by mutableStateOf<Int?>(null)
    var signed by mutableStateOf(false)
    var problem by mutableStateOf<UiText?>(null)

    /** Aspetta la password (o ne ha avuta una sbagliata, vedi [problem]). */
    var locked by mutableStateOf(false)
    var password by mutableStateOf("")
}

class PdfMerge(files: List<File>, val place: PdfPlace, name: String) {
    val pieces = mutableStateListOf<PdfPiece>().apply { files.forEachIndexed { i, f -> add(PdfPiece(f, i)) } }
    var name by mutableStateOf(name)
    val ready get() = pieces.size > 1 && name.isNotBlank() && pieces.all { it.count != null }

    fun move(piece: PdfPiece, by: Int): Boolean {
        val from = pieces.indexOf(piece)
        val to = from + by
        if (from < 0 || to !in pieces.indices) return false
        pieces.add(to, pieces.removeAt(from))
        return true
    }
}

/** Gli strumenti PDF, uguali per Documenti, «Telefono» e gli allegati: che cosa si sta preparando, e i lavori, che vanno avanti anche a schermo spento. */
class PdfTooling(private val model: AppViewModel, private val scope: CoroutineScope) {
    private val app = model.app

    var use by mutableStateOf<PdfToolUse?>(null)
        private set
    var merge by mutableStateOf<PdfMerge?>(null)
        private set

    /** Il lavoro in corso è di uno strumento PDF, e se ne mostra l'avanzamento sopra a tutto. */
    var watching by mutableStateOf(false)

    // l'apertura in corso: di un PDF grande può durare, e chi intanto chiude non la aspetta
    private var reading: Progress? = null

    fun close() {
        reading?.cancel()
        use = null
        merge = null
    }

    /** Apre l'elenco degli strumenti per [file], che chi guarda conosce come [name]. */
    fun start(file: File, place: PdfPlace, name: String, initial: PdfTool? = null, addPages: (() -> Unit)? = null) {
        val u = PdfToolUse(file, place, name, addPages)
        u.tool = initial
        use = u
        scope.launch {
            val traits = withContext(Dispatchers.IO) { runCatching { PdfTools.traits(file) }.getOrNull() }
            u.signed = traits?.signed == true
            u.locked = traits?.locked == true
            if (initial == PdfTool.LOCK && u.locked == true) u.tool = PdfTool.UNLOCK
            if (use === u) u.tool?.let { choose(u, it) }
        }
    }

    /** Sceglie uno strumento: per dividere bisogna sapere quante pagine ci sono, e un PDF protetto può aprirsi anche senza password. */
    fun choose(u: PdfToolUse, tool: PdfTool) {
        u.tool = tool
        if (tool != PdfTool.LOCK && (u.locked == true || u.locked == false && tool == PdfTool.SPLIT)) open(u)
    }

    /** Prova ad aprire il PDF con la password scritta. */
    fun open(u: PdfToolUse) {
        if (u.checking) return
        u.checking = true
        u.problem = null
        scope.launch {
            try {
                u.count = count(u.file, u.password, u.locked == true)
            } catch (e: PdfPasswordException) {
                u.locked = true
                u.problem = e.text.takeIf { e.owner || e.wrong }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // non c'è niente da dividere o da comprimere
                if (use === u) close()
                app.files.say(FileJobs.explain(e))
            } finally {
                u.checking = false
            }
        }
    }

    private suspend fun count(file: File, password: String, locked: Boolean): Int {
        val progress = Progress().also { reading = it }
        return withContext(Dispatchers.IO) {
            // Android lo sa subito, senza leggere tutto; quelli che non apre lui si provano con pdfbox, che dice anche perché non vanno
            val quick = if (locked) null else runCatching { PdfPages(file).use { it.count } }.getOrNull()
            quick ?: working { PdfTools.pages(PdfSource(file, password), it, progress) }
        }
    }

    fun startMerge(files: List<File>, place: PdfPlace) {
        val m = PdfMerge(files, place, name(files.first().name, R.string.pdftools_suffix_merged).removeSuffix(".pdf"))
        merge = m
        scope.launch {
            // uno alla volta: aprirli insieme, se sono grandi, finirebbe la memoria
            for (p in m.pieces.toList()) if (merge === m) read(p)
        }
    }

    fun unlock(p: PdfPiece, password: String) {
        p.password = password
        p.problem = null
        p.locked = false
        scope.launch { read(p) }
    }

    private suspend fun read(p: PdfPiece) {
        try {
            val traits = withContext(Dispatchers.IO) { PdfTools.traits(p.file) }
            p.signed = traits.signed
            p.count = count(p.file, p.password, traits.locked)
        } catch (e: PdfPasswordException) {
            p.locked = true
            p.problem = e.text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            p.problem = FileJobs.explain(e)
        }
    }

    // ---------------------------------------------------------------- lavori

    fun runMerge() {
        val m = merge?.takeIf { it.ready } ?: return
        val sources = m.pieces.map { PdfSource(it.file, it.password) }
        val name = named(m.name.trim().removeSuffix(".pdf"), "")
        run(UiText(R.string.pdftools_merging), m.place, sources.sumOf { it.file.length() }) { work, progress ->
            val made = File(work, name)
            PdfTools.merge(sources, made, work, progress)
            created(keep(made, name, m.place), m.place)
        }
    }

    fun run(u: PdfToolUse) {
        val source = PdfSource(u.file, if (u.locked == true) u.password else "", u.name)
        val size = u.file.length()
        val short = u.name.take(40)
        when (u.tool) {
            PdfTool.SPLIT -> {
                val groups = u.groups() ?: return
                run(UiText(R.string.pdftools_splitting, short), u.place, size) { work, progress ->
                    val parts = PdfTools.split(source, groups, work, work, progress)
                    val kept = parts.mapIndexed { i, part -> keep(part, named(base(u.name), PageRanges.format(groups[i]).let { if (it.length > 40) it.take(39) + "…" else it }), u.place) }
                    if (kept.size == 1) created(kept[0], u.place) else Notice(UiText.plural(R.plurals.pdftools_created, kept.size, kept.size), kept[0].takeIf { it.isAbsolute })
                }
            }
            PdfTool.COMPRESS -> run(UiText(R.string.pdftools_compressing, short), u.place, size) { work, progress ->
                val made = File(work, "small.pdf")
                if (!PdfTools.compress(source, made, u.level, work, progress)) Notice(UiText(R.string.pdftools_not_smaller)) else {
                    val now = made.length()
                    val kept = keep(made, name(u.name, R.string.pdftools_suffix_compressed), u.place)
                    // «1 MB, da 1 MB, il 0% in meno» non direbbe niente: almeno 1
                    val less = (100 - now * 100 / size).toInt().coerceIn(1, 99)
                    Notice(UiText(R.string.pdftools_compressed, kept.name.take(50), sizeText(size), sizeText(now), less), kept.takeIf { it.isAbsolute })
                }
            }
            PdfTool.LOCK -> {
                val password = u.password
                if (password.isEmpty() || password != u.repeated) return
                run(UiText(R.string.pdftools_locking, short), u.place, size) { work, progress ->
                    val made = File(work, "locked.pdf")
                    PdfTools.lock(PdfSource(u.file, name = u.name), made, password, work, progress)
                    created(keep(made, name(u.name, R.string.pdftools_suffix_locked), u.place), u.place)
                }
            }
            PdfTool.UNLOCK -> run(UiText(R.string.pdftools_unlocking, short), u.place, size) { work, progress ->
                val made = File(work, "free.pdf")
                PdfTools.unlock(source, made, work, progress)
                created(keep(made, name(u.name, R.string.pdftools_suffix_unlocked), u.place), u.place)
            }
            null -> {}
        }
    }

    private fun run(label: UiText, place: PdfPlace, size: Long, block: (File, Progress) -> Notice) {
        // si resta dov'è, con quello che si è preparato
        if (app.files.state.value != null) return app.files.say(UiText(R.string.files_busy))
        close()
        watching = true
        app.files.start(label) { progress ->
            // i pezzi d'appoggio di pdfbox, e il risultato prima di andare al suo posto
            if (app.cacheDir.roomLeft() < size * 3 + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
            ((place as? PdfPlace.Folder)?.place as? NewPlace.Phone)?.let { FileOperations({ _ -> it.volume }).requireSpace(it.folder, size) }
            working { block(it, progress) }.also { app.changed() }
        }
    }

    private fun <T> working(block: (File) -> T): T {
        PDFBoxResourceLoader.init(app)
        val work = File(folder(app), UUID.randomUUID().toString()).also { it.mkdirs() }
        try {
            return block(work)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Mette [made] al suo posto col nome [name], o uno libero; il percorso è intero se lo si può andare a vedere: non per un allegato. */
    private fun keep(made: File, name: String, place: PdfPlace): File = when (place) {
        is PdfPlace.Attachments -> {
            val taken = app.library.open(place.document).manifest.attachments.filter { it.folder == place.inside }.mapTo(HashSet()) { "${it.title}.pdf".lowercase() }
            val free = Library.free(name, false, taken)
            made.inputStream().use { app.library.addAttachment(place.document, it, free, "application/pdf", place.inside) }
            File(free)
        }
        is PdfPlace.Folder -> when (val p = place.place) {
            is NewPlace.Documents -> app.library.file(app.library.createFile(made, name, p.folder)) ?: File(name)
            is NewPlace.Phone -> p.create(name, made.length()) { made.copyTo(it) }.also(model.editing::changed)
        }
    }.also { made.delete() }

    private fun created(kept: File, place: PdfPlace): Notice {
        // da un archivio o da un'altra app: accanto non c'è posto
        val elsewhere = place is PdfPlace.Folder && place.place == NewPlace.Documents(null)
        return Notice(UiText(if (elsewhere) R.string.pdftools_created_in_documents else R.string.files_created, kept.name.take(60)), kept.takeIf { it.isAbsolute })
    }

    private fun base(file: String) = FileNames.split(file, false).first

    // «Contratto protetto», e tolta la password «Contratto senza password»
    private fun name(file: String, suffix: Int): String {
        val word = tr(suffix)
        val ends = listOf(R.string.pdftools_suffix_locked, R.string.pdftools_suffix_unlocked, R.string.pdftools_suffix_compressed, R.string.pdftools_suffix_merged).map { " " + tr(it) }
        val opposite = if (suffix == R.string.pdftools_suffix_locked || suffix == R.string.pdftools_suffix_unlocked) ends.take(2) else ends.filter { it == " $word" }
        return named(opposite.fold(base(file)) { b, e -> b.removeSuffix(e) }, word)
    }

    // se è lungo si accorcia il nome, non quello che lo distingue
    private fun named(base: String, word: String): String {
        val end = if (word.isEmpty()) "" else " $word"
        var start = base
        while ((start + end).toByteArray().size > MAX_NAME && start.isNotEmpty()) start = start.dropLast(if (start.last().isLowSurrogate()) 2 else 1)
        return Library.realName("$start$end.pdf")
    }

    companion object {
        private const val MAX_NAME = 180

        /** Gli appoggi dei lavori: quello che resta di uno interrotto si butta all'avvio. */
        fun folder(app: CasadocApp) = File(app.cacheDir, "pdf-tools")
    }
}
