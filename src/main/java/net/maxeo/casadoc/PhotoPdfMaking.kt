package net.maxeo.casadoc

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.ScanTitle
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.pages.Corners
import net.maxeo.casadoc.pages.DraftArrival
import net.maxeo.casadoc.pages.DraftPage
import net.maxeo.casadoc.pages.PageLook
import net.maxeo.casadoc.pages.PageOrder
import net.maxeo.casadoc.pages.SheetFinder
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.pdf.tools.SheetContents
import net.maxeo.casadoc.pdf.tools.SheetKind
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

/** Da dove si comincia a prendere le pagine: lo scanner o la galleria si aprono da sé. */
enum class PagesStart { ANYWHERE, SCANNER, GALLERY }

/**
 * Le pagine che si stanno preparando, foto, scansioni e pagine di altri PDF, nell'ordine in cui andranno. I file si copiano subito fra i file dell'app
 * e l'elenco si scrive a ogni cambiamento: anche se Android chiude l'app si ritrova tutto, finché non si salva o si lascia perdere.
 */
class PhotoPdfMaking(private val app: CasadocApp, private val saved: SavedStateHandle, private val drafts: WindowDrafts, private val scope: CoroutineScope, private val say: (UiText) -> Unit) {
    /** Il nome del documento; null se non se ne sta facendo nessuno. */
    var name by mutableStateOf<String?>(null)
        private set
    val photos = mutableStateListOf<PhotoPage>()

    /** Il nome lo si è dato da sé, con la data: la prima pagina che arriva può cambiarlo. */
    private var automatic = false

    /** Le pagine da scegliere in un altro PDF. */
    val fromPdf = PagesFromPdf(app, this, scope, say)
    lateinit var goal: PagesGoal
        private set

    /** Si stanno copiando delle foto. */
    var adding by mutableStateOf(false)
        private set

    /** Il foglio del PDF, uguale per tutte le pagine; l'ultimo scelto vale anche per il prossimo PDF. */
    var sheet by mutableStateOf(SheetSetup())
        private set

    /** Aspetto, luce e contrasto valgono per tutte le pagine, anche per quelle che arrivano, finché resta acceso. */
    var sameLook by mutableStateOf(false)
        private set

    /** L'aspetto scelto in fotocamera: vale per gli scatti seguenti di questo PDF. */
    private var taking by mutableStateOf(Appearance.ORIGINAL)

    /** Quante pagine sono rimaste da quando l'app si è chiusa: si chiede che farne. */
    var left by mutableIntStateOf(0)
        private set

    private val draft = drafts.saved("pages")
    private val remembered = app.getSharedPreferences("pages_sheet", Context.MODE_PRIVATE)

    // sotto shots/, dove la fotocamera può scrivere e Android non fa pulizia
    private val folder = drafts.file(WindowDrafts.PAGES)

    /** Le immagini ancora da copiare. */
    private val arriving = mutableListOf<DraftArrival>()
    private val copying = Mutex()

    /** Com'è fatta ogni pagina presa da un PDF, per nome di [PhotoPage.idOf]; arrivano una alla volta. */
    private val contents = mutableStateMapOf<String, SheetContents>()
    private val inspecting = Mutex()

    init {
        val kept = keptPhotos()
        val coming = lines(ARRIVING)
        when {
            saved.get<Boolean>(OPEN) == true && draft.contains(NAME) -> resume()
            !drafts.kept -> clear()
            kept.isEmpty() && coming.isEmpty() -> nothingLeft()
            else -> left = kept.size + coming.size
        }
        scope.launch { app.revision.drop(1).conflate().collect { missing() } }
    }

    private fun nothingLeft() {
        val lost = lines(PHOTOS).size
        clear()
        tell(lost)
    }

    /** Un file entrato nella Cassaforte si porta via le sue copie: le pagine fatte con quelle si tolgono, e lo si dice. */
    private suspend fun missing() {
        if (name == null) {
            if (left == 0) return
            val now = withContext(Dispatchers.IO) { keptPhotos().size + lines(ARRIVING).size }
            // quante mancano si dice quando si riprendono: adesso lo coprirebbe la domanda
            if (name == null && left > 0) if (now == 0) nothingLeft() else left = now
            return
        }
        // quella che si sta ancora copiando può non esserci
        val files = (photos.map { it.file } + listOfNotNull(fromPdf.choice?.takeIf { !it.busy }?.file)).toSet()
        val gone = withContext(Dispatchers.IO) { files.filterNotTo(HashSet()) { it.isFile } }
        if (gone.isEmpty() || name == null) return
        val lost = photos.count { it.file in gone }
        if (fromPdf.choice?.file in gone) fromPdf.close()
        photos.removeAll { it.file in gone }
        keep()
        tell(maxOf(lost, 1))
    }

    // chi guarda da un browser della Cassaforte non sa niente
    private fun tell(lost: Int) {
        if (lost > 0) say(UiText.plural(if (drafts.kept) R.plurals.pages_vaulted else R.plurals.edit_photos_lost, lost, lost))
    }

    private fun lines(key: String) = draft.getString(key, null).orEmpty().lines().filter { it.isNotEmpty() }

    // fino alla 0.4.11 scansione o foto si diceva una volta per tutte le pagine
    private fun keptPhotos(): List<PhotoPage> {
        val scans = draft.getBoolean(SCAN, false)
        return lines(PHOTOS).mapNotNull(DraftPage::decode).map {
            val file = File(folder, it.name)
            PhotoPage(file, it.turn, it.look, it.index == null && it.scan ?: scans, it.index, it.cut?.let { cut -> File(folder, cut) }?.takeIf(File::isFile), it.id ?: PhotoPage.idOf(file, it.index))
        }.filter { it.file.isFile }
    }

    /** Riprende le pagine rimaste. */
    fun resume() {
        left = 0
        val scans = draft.getBoolean(SCAN, false)
        automatic = draft.getBoolean(AUTOMATIC, scans)
        goal = PagesGoal.decode(draft.getString(GOAL, null)!!)
        photos.clear()
        photos += keptPhotos()
        val lost = lines(PHOTOS).size - photos.size
        sheet = SheetSetup.decode(draft.getString(SHEET, null) ?: remembered.getString(SHEET, null))
        sameLook = draft.getBoolean(SAME, false)
        taking = PageLook.decode(listOfNotNull(draft.getString(TAKING, null))).appearance
        name = draft.getString(NAME, null)
        saved[OPEN] = true
        if (lost > 0) keep(lines(ARRIVING))
        tell(lost)
        inspect()
        arrive(lines(ARRIVING).map(DraftArrival::decode).map { it.copy(scan = it.scan ?: scans) })
    }

    /** Comincia: senza [name] il nome è la data, o il titolo della prima pagina se è una scansione e lo si riconosce. */
    fun start(goal: PagesGoal, from: PagesStart = PagesStart.ANYWHERE, name: String? = null) {
        clear()
        this.goal = goal
        automatic = name == null
        this.name = name ?: dated(when (from) { PagesStart.ANYWHERE -> R.string.pages_name; PagesStart.SCANNER -> R.string.scan_name; PagesStart.GALLERY -> R.string.edit_photo_pdf_name })
        sheet = SheetSetup.decode(remembered.getString(SHEET, null))
        sameLook = false
        saved[OPEN] = true
        saved[START] = from.name
        keep()
    }

    private fun dated(name: Int) = tr(name, longDay(LocalDate.now().toString()))

    /** Che cosa aprire da sé: una volta sola, non quando si ritorna qui. */
    fun opening(): PagesStart = (PagesStart.entries.find { it.name == saved.get<String>(START) } ?: PagesStart.ANYWHERE).also { saved[START] = null }

    fun close() {
        clear()
        name = null
        saved[OPEN] = false
    }

    /** Butta le pagine, anche quelle rimaste da prima. */
    fun clear() {
        fromPdf.close()
        contents.clear()
        val old = folder.listFiles().orEmpty().toList()
        left = 0
        photos.clear()
        arriving.clear()
        taking = Appearance.ORIGINAL
        draft.edit().clear().apply()
        app.scope.launch(Dispatchers.IO) { old.forEach { it.delete() } }
    }

    private fun keep(coming: List<String> = arriving.map { it.encoded() }) = draft.edit().putString(NAME, name).putString(GOAL, goal.encoded()).putBoolean(AUTOMATIC, automatic).putString(SHEET, sheet.encoded()).putBoolean(SAME, sameLook)
        .putString(TAKING, PageLook(appearance = taking).encoded())
        .putString(PHOTOS, photos.joinToString("\n") { DraftPage(it.turn, it.file.name, it.look, it.scan.takeIf { _ -> it.picture }, it.index, it.cut?.name, it.id.takeIf { id -> id != PhotoPage.idOf(it.file, it.index) }).encoded() })
        .putString(ARRIVING, coming.joinToString("\n")).apply()

    /** Un file nuovo fra quelli della bozza, che viene da [origin] ([WindowDrafts.origin]). */
    internal fun fresh(extension: String, origin: String?) = File(folder.also { it.mkdirs() }, WindowDrafts.copyName(origin, extension))

    /** Copia le immagini di [uris] e le mette in fondo; [scan] se vengono dallo scanner. */
    fun add(uris: List<Uri>, scan: Boolean = false) = arrive(uris.map { DraftArrival("$it", scan) })

    private fun arrive(coming: List<DraftArrival>) {
        if (coming.isEmpty() || name == null) return
        arriving += coming
        adding = true
        keep()
        scope.launch {
            // un gruppo per volta: le pagine restano nell'ordine in cui sono arrivate
            copying.withLock {
                var lost = 0
                for (next in coming) {
                    if (next !in arriving) break
                    val uri = Uri.parse(next.uri)
                    val copy = withContext(Dispatchers.IO) { copy(uri) }
                    // intanto si è lasciato perdere
                    if (!arriving.remove(next)) {
                        copy?.delete()
                        break
                    }
                    if (copy == null) lost++ else put(listOf(arrived(copy, next.scan == true)))
                    keep()
                    // la copia dello scanner non serve più a nessuno
                    if (copy != null && next.scan == true && uri.scheme == "file") withContext(Dispatchers.IO) { File(uri.path!!).takeIf { it.startsWith(app.cacheDir) }?.delete() }
                }
                adding = arriving.isNotEmpty()
                if (lost > 0) say(UiText.plural(R.plurals.edit_photos_lost, lost, lost))
            }
        }
    }

    /** Le pagine [pages], da 0, di un PDF che è già fra i file della bozza. */
    internal fun addPdf(file: File, pages: List<Int>) {
        if (name == null) return
        put(pages.map { PhotoPage(file, index = it) })
        keep()
        inspect()
    }

    /** Che cosa c'è sulla pagina di un PDF; null finché non lo si è guardato. */
    fun kind(page: PhotoPage): SheetKind? = page.index?.let { contents[PhotoPage.idOf(page.file, it)]?.kind }

    private fun inspect() = scope.launch {
        inspecting.withLock {
            for ((file, pages) in photos.filter { !it.picture && kind(it) == null }.groupBy({ it.file }, { it.index!! })) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly().setTempDir(WorkFiles.folder("pdf").also { it.mkdirs() })).use { pdf ->
                            for (i in pages.distinct()) {
                                val found = SheetContents.of(pdf.getPage(i))
                                // intanto si è chiuso
                                if (!withContext(Dispatchers.Main) { photos.any { it.file == file }.also { if (it) contents[PhotoPage.idOf(file, i)] = found } }) break
                            }
                        }
                    }
                }
            }
        }
    }

    /** Dà alla pagina [id] di un PDF la sua immagine, per poterla regolare; falso se non si riesce. La pagina del PDF resta, finché non si cambia qualcosa. */
    suspend fun flatten(id: String): Boolean {
        val page = photos.firstOrNull { it.id == id } ?: return false
        if (page.picture || page.cut != null) return true
        val file = withContext(Dispatchers.IO) { picture(page) } ?: return false
        val at = photos.indexOfFirst { it.id == id }
        if (at < 0) return false
        photos[at] = photos[at].copy(cut = file)
        keep()
        return true
    }

    // di una pagina fatta solo di foto si prende la foto, senza i margini, alla sua misura; delle altre la pagina intera. Il giro resta a parte
    private fun picture(page: PhotoPage): File? {
        val index = page.index ?: return null
        val c = contents[PhotoPage.idOf(page.file, index)]
        val photo = c?.kind == SheetKind.PHOTO
        val drawn = runCatching {
            PdfPages(page.file).use { if (photo) it.cut(index, c!!.left, c.top, c.right, c.bottom, c.side.coerceIn(PhotoPdf.SCAN_SIDE, 4000)) else it.render(index, 3508) }
        }.getOrNull() ?: return null
        val file = fresh("jpg", WindowDrafts.originOf(page.file))
        return try {
            file.outputStream().use { drawn.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            file
        } catch (e: IOException) {
            file.delete()
            null
        } finally {
            drawn.recycle()
        }
    }

    // in fondo; la prima di tutte dà il nome, se non l'ha scelto nessuno
    private fun put(pages: List<PhotoPage>) {
        val first = photos.isEmpty()
        photos += pages
        if (!first || !automatic || goal is PagesGoal.Append) return
        val page = pages.firstOrNull() ?: return
        name = dated(if (!page.picture) R.string.pages_name else if (page.scan) R.string.scan_name else R.string.edit_photo_pdf_name)
        if (page.scan) propose(page)
    }

    private fun copy(uri: Uri): File? {
        val type = app.contentResolver.getType(uri)
        // di un file del telefono il tipo lo dice il nome
        val file = fresh(if (type == null && uri.scheme == "file") FileTypes.extensionOf(uri.path!!).ifEmpty { "jpg" } else FileTypes.all.firstOrNull { type in it.mimes }?.extension ?: "jpg", WindowDrafts.origin(app, uri))
        return runCatching { app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } } }.map { file.takeIf(File::isFile) }.getOrElse {
            file.delete()
            null
        }
    }

    // il titolo in cima alla prima pagina, se si legge bene
    private fun propose(page: PhotoPage) = scope.launch {
        val before = name
        val title = withContext(Dispatchers.IO) {
            runCatching {
                var found: String? = null
                OcrEngine(app).use { ocr -> PhotoPdf.jpeg(page, PhotoPdf.SCAN_SIDE) { found = ScanTitle.of(ocr.lines(it), it.height) } }
                found?.let(Library::cleanTitle)
            }.getOrNull()
        }
        if (title == null || name != before || photos.none { it.id == page.id }) return@launch
        name = title
        keep()
    }

    fun rename(next: String) {
        if (name == null || next.isBlank()) return
        name = Library.cleanTitle(next)
        automatic = false
        keep()
    }

    /** Il file in cui la fotocamera scrive il prossimo scatto. */
    fun shot(): File = fresh("jpg", WindowDrafts.OUT).also { saved[SHOT] = it.path }

    internal fun addShot(file: File, taken: Boolean) {
        if (saved.get<String>(SHOT) == file.path) saved[SHOT] = null
        if (photos.any { it.file == file }) return
        if (taken && name != null && file.length() > 0) {
            val look = shotLook
            put(listOf(arrived(file, false).let { it.copy(look = it.look.copy(appearance = look)) }))
            keep()
        } else file.delete()
    }

    // una pagina nuova prende l'aspetto comune, se vale per tutte; il ritaglio mai da solo
    private fun arrived(file: File, scan: Boolean) = PhotoPage(file, scan = scan).let { p -> if (sameLook) photos.firstOrNull { it.picture }?.let { p.copy(look = p.look.styledAs(it.look)) } ?: p else p }

    /** L'aspetto del prossimo scatto: con «vale per tutte» è quello che hanno già le pagine. */
    val shotLook: Appearance get() = photos.firstOrNull { sameLook && it.picture }?.look?.appearance ?: taking

    /** Sceglie l'aspetto degli scatti seguenti; con «vale per tutte» passa anche alle pagine che ci sono. */
    fun chooseShotLook(next: Appearance) {
        taking = next
        val first = photos.firstOrNull { sameLook && it.picture }
        if (first == null) keep() else adjust(first, first.look.copy(appearance = next))
    }

    private fun arrange(next: List<PhotoPage>) {
        photos.clear()
        photos += next
        keep()
    }

    /** Sposta la pagina [id] di [by] posti. */
    fun move(id: String, by: Int) {
        val from = photos.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in photos.indices) return
        photos.add(to, photos.removeAt(from))
        keep()
    }

    // ognuna di queste dà come tornare indietro; i file tolti restano finché non si chiude

    /** Gira le pagine [ids] di [by] gradi. */
    fun turn(ids: Set<String>, by: Int = 90): () -> Unit {
        for (i in photos.indices) photos[i].let { if (it.id in ids) photos[i] = it.copy(turn = (it.turn + by) % 360) }
        keep()
        return { turn(ids, 360 - by) }
    }

    fun remove(ids: Set<String>) = change { all -> all.filter { it.id !in ids } }

    /** Le pagine [ids] insieme, davanti a quella che ora è al posto [before]. */
    fun gather(ids: Set<String>, before: Int) = change { PageOrder.gather(it, before) { p -> p.id in ids } }

    /** Le pagine [ids] lasciate su [target] trascinando [held]. */
    fun drop(ids: Set<String>, held: String, target: String): () -> Unit = change { all ->
        PageOrder.drop(all, all.indexOfFirst { it.id == held }, all.indexOfFirst { it.id == target }) { it.id in ids }
    }

    /** Le copie delle pagine [ids] dopo l'ultima di loro; dà anche quali sono. */
    fun duplicate(ids: Set<String>): Pair<Set<String>, () -> Unit> {
        val made = LinkedHashSet<String>()
        val undo = change(made) { all -> PageOrder.duplicate(all, { it.id in ids }) { p -> p.copy(id = "${UUID.randomUUID()}").also { made += it.id } } }
        return made to undo
    }

    private fun change(made: Set<String> = emptySet(), next: (List<PhotoPage>) -> List<PhotoPage>): () -> Unit {
        val before = photos.toList()
        arrange(next(before))
        return { if (name != null) arrange(PageOrder.back(before.filter { it.file.isFile }, photos.toList(), made) { it.id }) }
    }

    private val PhotoPage.adjustable get() = picture || cut != null

    /** Le regolazioni nuove di [photo]; se l'aspetto vale per tutte, aspetto, luce e contrasto passano anche alle altre. */
    fun adjust(photo: PhotoPage, look: PageLook) {
        val at = photos.indexOfFirst { it.id == photo.id }
        if (at < 0) return
        val style = sameLook && !look.sameStyle(photos[at].look)
        photos[at] = photos[at].copy(look = look)
        if (style) for (i in photos.indices) if (i != at && photos[i].adjustable) photos[i] = photos[i].copy(look = photos[i].look.styledAs(look))
        keep()
        if (style) spread(photo.id)
    }

    private var spreading: Job? = null

    /** L'aspetto di [from] passa anche alle foto dei PDF che non hanno ancora la loro immagine, una alla volta, finché resta acceso «vale per tutte». */
    private fun spread(from: String) {
        spreading?.cancel()
        spreading = scope.launch {
            while (sameLook) {
                val next = photos.firstOrNull { it.cut == null && kind(it) == SheetKind.PHOTO } ?: break
                if (!flatten(next.id)) break
                val look = photos.firstOrNull { it.id == from }?.look ?: break
                val at = photos.indexOfFirst { it.id == next.id }
                if (sameLook && at >= 0) photos[at] = photos[at].copy(look = photos[at].look.styledAs(look))
                keep()
            }
        }
    }

    /** Accende o spegne «vale per tutte»: acceso, l'aspetto di [from] passa subito a tutte le pagine. */
    fun shareLook(on: Boolean, from: PhotoPage?) {
        sameLook = on
        val look = from?.let { f -> photos.firstOrNull { it.id == f.id } }?.look
        if (on && look != null) for (i in photos.indices) if (photos[i].adjustable) photos[i] = photos[i].copy(look = photos[i].look.styledAs(look))
        keep()
        if (on && from != null) spread(from.id)
    }

    fun chooseSheet(next: SheetSetup) {
        sheet = next
        remembered.edit().putString(SHEET, next.encoded()).apply()
        keep()
    }

    /** Rimette le regolazioni di prima, per esempio dopo «Trova i fogli». */
    fun putBack(before: List<PhotoPage>) {
        val looks = before.associate { it.id to it.look }
        for (i in photos.indices) looks[photos[i].id]?.let { photos[i] = photos[i].copy(look = it) }
        keep()
    }

    /** Cerca il foglio in una foto; null se non è sicuro. Bloccante. */
    fun findSheet(page: PhotoPage): Corners? = runCatching { SheetFinder.find(PhotoPdf.source(page.file, SheetFinder.SIDE)) }.getOrNull()

    /** Le pagine in cui può esserci un foglio da trovare: le foto, anche quelle di un PDF. Una scansione è già ritagliata. */
    val searchable get() = photos.filter { if (it.picture) !it.scan else kind(it) == SheetKind.PHOTO }

    /** Cerca il foglio in tutte le foto e ritaglia dove lo trova; dà le pagine com'erano prima e quante ha ritagliato. */
    suspend fun findSheets(): Pair<List<PhotoPage>, Int> {
        val before = searchable
        var count = 0
        for (page in before) {
            val (cut, corners) = withContext<Pair<File?, Corners?>>(Dispatchers.Default) {
                val cut = if (page.picture) null else page.cut ?: picture(page) ?: return@withContext null to null
                cut to findSheet(page.copy(cut = cut).flat)
            }
            val at = photos.indexOfFirst { it.id == page.id }
            if (corners == null || at < 0) {
                if (page.cut == null) withContext(Dispatchers.IO) { cut?.delete() }
                continue
            }
            photos[at] = photos[at].copy(cut = cut, look = photos[at].look.copy(corners = corners))
            count++
        }
        keep()
        return before to count
    }

    // ---------------------------------------------------------------- scrittura

    private fun <T> working(block: (File) -> T): T {
        val here = WorkFiles.fresh("photo-pdf")
        try {
            return block(here)
        } finally {
            here.deleteRecursively()
        }
    }

    /** Fa il PDF, in fondo a [base] se c'è, e lo dà a [keep], che lo mette al suo posto. Bloccante. */
    fun <T> make(photos: List<PhotoPage>, progress: Progress, base: File? = null, password: String = "", keep: (File) -> T): T = working { work ->
        val pdf = File(work, "pages.pdf")
        val sheet = sheet
        var ocr: OcrEngine? = null
        try {
            PhotoPdf.write(photos.map { it.result }, pdf, work, { page ->
                var lines = emptyList<OcrLine>()
                // il testo si cerca sulla pagina già regolata: cade nel punto giusto
                val jpeg = PhotoPdf.jpeg(page, sheet.side(page.scan), sheet.jpeg(page.scan)) { if (page.scan) lines = OcrLayout.ordered((ocr ?: OcrEngine(app).also { e -> ocr = e }).lines(it)) }
                PhotoPdf.Sheet(jpeg, lines, sheet.place(page.scan, jpeg.width, jpeg.height))
            }, base = base, password = password) { i -> progress.step(i.toLong(), photos.size.toLong(), "") }
        } finally {
            ocr?.close()
        }
        keep(pdf)
    }

    /** Le foto e le scansioni come JPEG, che [keep] mette al loro posto: quelle non girate restano com'erano. Bloccante. */
    fun <T> images(photos: List<PhotoPage>, progress: Progress, keep: (List<File>) -> T): T = working { work ->
        val pictures = photos.map { it.result }.filter { it.picture }
        keep(pictures.mapIndexed { i, page ->
            progress.step(i.toLong(), pictures.size.toLong(), "")
            File(work, "$i.jpg").also { if (page.turn == 0 && page.look.plain && page.file.extension == "jpg") page.file.copyTo(it) else it.writeBytes(PhotoPdf.jpeg(page, 4096, 90).bytes) }
        })
    }

    /** Quanto pesa davvero una foto o una scansione, fatta col foglio di adesso: per stimare il peso del PDF. Bloccante. */
    fun sample(page: PhotoPage, sheet: SheetSetup): Long = PhotoPdf.jpeg(page, sheet.side(page.scan), sheet.jpeg(page.scan)).bytes.size.toLong()

    private companion object {
        const val OPEN = "photoPdfOpen"
        const val SHOT = "photoPdfShot"
        const val NAME = "name"
        const val GOAL = "goal"
        const val START = "photoPdfStart"
        const val AUTOMATIC = "automatic"

        /** Solo nelle bozze fino alla 0.4.11. */
        const val SCAN = "scan"
        const val PHOTOS = "photos"
        const val ARRIVING = "arriving"
        const val SHEET = "sheet"
        const val SAME = "same"
        const val TAKING = "taking"
    }
}
