package net.maxeo.casadoc

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.ScanTitle
import net.maxeo.casadoc.pages.Corners
import net.maxeo.casadoc.pages.DraftPage
import net.maxeo.casadoc.pages.PageLook
import net.maxeo.casadoc.pages.SheetFinder
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * Le pagine che si stanno preparando, da foto o dallo scanner, nell'ordine in cui andranno. Le immagini si copiano subito fra i file dell'app
 * e l'elenco si scrive a ogni cambiamento: anche se Android chiude l'app si ritrova tutto, finché non si salva o si lascia perdere.
 */
class PhotoPdfMaking(private val app: CasadocApp, private val saved: SavedStateHandle, private val scope: CoroutineScope, private val say: (UiText) -> Unit) {
    /** Il nome del documento; null se non se ne sta facendo nessuno. */
    var name by mutableStateOf<String?>(null)
        private set
    val photos = mutableStateListOf<PhotoPage>()

    /** Viene dallo scanner: col testo riconosciuto, e il nome si sceglie alla fine. */
    var scan = false
        private set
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

    /** Quante pagine sono rimaste da quando l'app si è chiusa: si chiede che farne. */
    var left by mutableIntStateOf(0)
        private set

    private val draft = app.getSharedPreferences("pages", Context.MODE_PRIVATE)
    private val remembered = app.getSharedPreferences("pages_sheet", Context.MODE_PRIVATE)

    // sotto shots/, dove la fotocamera può scrivere e Android non fa pulizia
    private val folder = File(app.filesDir, "shots/pages")

    /** Le immagini ancora da copiare. */
    private val arriving = mutableListOf<Uri>()
    private val copying = Mutex()

    init {
        app.scope.launch(Dispatchers.IO) { work.listFiles()?.forEach { it.deleteRecursively() } }
        val kept = keptPhotos()
        val coming = lines(ARRIVING)
        when {
            saved.get<Boolean>(OPEN) == true && draft.contains(NAME) -> resume()
            kept.isEmpty() && coming.isEmpty() -> clear()
            else -> left = kept.size + coming.size
        }
    }

    private fun lines(key: String) = draft.getString(key, null).orEmpty().lines().filter { it.isNotEmpty() }

    private fun keptPhotos() = lines(PHOTOS).mapNotNull(DraftPage::decode).map { PhotoPage(File(folder, it.name), it.turn, it.look) }.filter { it.file.isFile }

    /** Riprende le pagine rimaste. */
    fun resume() {
        left = 0
        scan = draft.getBoolean(SCAN, false)
        goal = PagesGoal.decode(draft.getString(GOAL, null)!!)
        photos.clear()
        photos += keptPhotos()
        sheet = SheetSetup.decode(draft.getString(SHEET, null) ?: remembered.getString(SHEET, null))
        sameLook = draft.getBoolean(SAME, false)
        name = draft.getString(NAME, null)
        saved[OPEN] = true
        add(lines(ARRIVING).map(Uri::parse))
    }

    fun start(name: String, goal: PagesGoal, scan: Boolean = false) {
        clear()
        this.goal = goal
        this.scan = scan
        this.name = name
        sheet = SheetSetup.decode(remembered.getString(SHEET, null))
        sameLook = false
        saved[OPEN] = true
        saved[SCAN] = scan
        keep()
    }

    /** Pagine dallo scanner; il nome è la data, o il titolo se lo si riconosce. */
    fun scan(goal: PagesGoal) = start(tr(R.string.scan_name, longDay(LocalDate.now().toString())), goal, scan = true)

    /** Se lo scanner va aperto da sé: una volta sola, non quando si ritorna qui. */
    fun opensScanner(): Boolean = (saved.get<Boolean>(SCAN) == true).also { saved[SCAN] = false }

    fun close() {
        clear()
        name = null
        saved[OPEN] = false
    }

    /** Butta le pagine, anche quelle rimaste da prima. */
    fun clear() {
        val old = folder.listFiles().orEmpty().toList()
        left = 0
        photos.clear()
        arriving.clear()
        draft.edit().clear().apply()
        app.scope.launch(Dispatchers.IO) { old.forEach { it.delete() } }
    }

    private fun keep() = draft.edit().putString(NAME, name).putString(GOAL, goal.encoded()).putBoolean(SCAN, scan).putString(SHEET, sheet.encoded()).putBoolean(SAME, sameLook)
        .putString(PHOTOS, photos.joinToString("\n") { DraftPage(it.turn, it.file.name, it.look).encoded() }).putString(ARRIVING, arriving.joinToString("\n")).apply()

    private fun new(extension: String) = File(folder.also { it.mkdirs() }, "${UUID.randomUUID()}.$extension")

    fun add(uris: List<Uri>) {
        if (uris.isEmpty() || name == null) return
        arriving += uris
        adding = true
        keep()
        scope.launch {
            // un gruppo per volta: le pagine restano nell'ordine in cui sono arrivate
            copying.withLock {
                val first = photos.isEmpty()
                var lost = 0
                for (uri in uris) {
                    if (uri !in arriving) break
                    val copy = withContext(Dispatchers.IO) { copy(uri) }
                    // intanto si è lasciato perdere
                    if (!arriving.remove(uri)) {
                        copy?.delete()
                        break
                    }
                    if (copy == null) lost++ else photos += arrived(copy)
                    keep()
                    // la copia dello scanner non serve più a nessuno
                    if (copy != null && scan && uri.scheme == "file") withContext(Dispatchers.IO) { File(uri.path!!).takeIf { it.startsWith(app.cacheDir) }?.delete() }
                }
                adding = arriving.isNotEmpty()
                if (lost > 0) say(UiText.plural(R.plurals.edit_photos_lost, lost, lost))
                if (first && scan && goal !is PagesGoal.Append) photos.firstOrNull()?.let { propose(it) }
            }
        }
    }

    private fun copy(uri: Uri): File? {
        val type = app.contentResolver.getType(uri)
        // di un file del telefono il tipo lo dice il nome
        val file = new(if (type == null && uri.scheme == "file") FileTypes.extensionOf(uri.path!!).ifEmpty { "jpg" } else FileTypes.all.firstOrNull { type in it.mimes }?.extension ?: "jpg")
        return runCatching { app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } } }.map { file }.getOrElse {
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
        if (title == null || name != before || page.file !in photos.map { it.file }) return@launch
        name = title
        keep()
    }

    fun rename(next: String) {
        if (name == null || next.isBlank()) return
        name = Library.cleanTitle(next)
        keep()
    }

    /** Il file in cui la fotocamera scrive il prossimo scatto. */
    fun shot(): File = new("jpg").also { saved[SHOT] = it.path }

    internal fun addShot(file: File, taken: Boolean) {
        if (saved.get<String>(SHOT) == file.path) saved[SHOT] = null
        if (photos.any { it.file == file }) return
        if (taken && name != null && file.length() > 0) {
            photos += arrived(file)
            keep()
        } else file.delete()
    }

    fun move(photo: PhotoPage, by: Int) {
        val from = photos.indexOf(photo)
        val to = from + by
        if (from < 0 || to !in photos.indices) return
        photos.add(to, photos.removeAt(from))
        keep()
    }

    fun turn(photo: PhotoPage) {
        val at = photos.indexOf(photo)
        if (at < 0) return
        photos[at] = photo.copy(turn = (photo.turn + 90) % 360)
        keep()
    }

    // una pagina nuova prende l'aspetto comune, se vale per tutte; il ritaglio mai da solo
    private fun arrived(file: File) = PhotoPage(file).let { p -> if (sameLook) photos.firstOrNull()?.let { p.copy(look = p.look.styledAs(it.look)) } ?: p else p }

    /** Toglie la pagina; il file resta finché non si chiude, così si può rimettere con [restore]. */
    fun remove(photo: PhotoPage): Int {
        val at = photos.indexOf(photo)
        photos.remove(photo)
        keep()
        return at
    }

    fun restore(photo: PhotoPage, at: Int) {
        if (!photo.file.isFile || photos.any { it.file == photo.file }) return
        photos.add(at.coerceIn(0, photos.size), photo)
        keep()
    }

    /** Sposta la pagina da [from] a [to], trascinandola. */
    fun place(from: Int, to: Int) {
        if (from !in photos.indices || to !in photos.indices || from == to) return
        photos.add(to, photos.removeAt(from))
        keep()
    }

    /** Le regolazioni nuove di [photo]; se l'aspetto vale per tutte, aspetto, luce e contrasto passano anche alle altre. */
    fun adjust(photo: PhotoPage, look: PageLook) {
        val at = photos.indexOfFirst { it.file == photo.file }
        if (at < 0) return
        val style = sameLook && !look.sameStyle(photos[at].look)
        photos[at] = photos[at].copy(look = look)
        if (style) for (i in photos.indices) if (i != at) photos[i] = photos[i].copy(look = photos[i].look.styledAs(look))
        keep()
    }

    /** Accende o spegne «vale per tutte»: acceso, l'aspetto di [from] passa subito a tutte le pagine. */
    fun shareLook(on: Boolean, from: PhotoPage?) {
        sameLook = on
        val look = from?.let { f -> photos.firstOrNull { it.file == f.file } }?.look
        if (on && look != null) for (i in photos.indices) photos[i] = photos[i].copy(look = photos[i].look.styledAs(look))
        keep()
    }

    fun chooseSheet(next: SheetSetup) {
        sheet = next
        remembered.edit().putString(SHEET, next.encoded()).apply()
        keep()
    }

    /** Rimette le regolazioni di prima, per esempio dopo «Trova i fogli». */
    fun putBack(before: List<PhotoPage>) {
        val looks = before.associate { it.file to it.look }
        for (i in photos.indices) looks[photos[i].file]?.let { photos[i] = photos[i].copy(look = it) }
        keep()
    }

    /** Cerca il foglio in una foto; null se non è sicuro. Bloccante. */
    fun findSheet(page: PhotoPage): Corners? = runCatching { SheetFinder.find(PhotoPdf.source(page.file, SheetFinder.SIDE)) }.getOrNull()

    /** Cerca il foglio in tutte le pagine e ritaglia dove lo trova; dà le pagine com'erano prima e quante ha ritagliato. */
    suspend fun findSheets(): Pair<List<PhotoPage>, Int> {
        val before = photos.toList()
        val found = withContext(Dispatchers.Default) { before.associate { it.file to findSheet(it) } }
        var count = 0
        for (i in photos.indices) found[photos[i].file]?.let { c ->
            photos[i] = photos[i].copy(look = photos[i].look.copy(corners = c))
            count++
        }
        keep()
        return before to count
    }

    // ---------------------------------------------------------------- scrittura

    private val work get() = File(app.cacheDir, "photo-pdf")

    private fun <T> working(block: (File) -> T): T {
        val here = File(work, "${UUID.randomUUID()}").also { it.mkdirs() }
        try {
            return block(here)
        } finally {
            here.deleteRecursively()
        }
    }

    /** Fa il PDF, in fondo a [base] se c'è, e lo dà a [keep], che lo mette al suo posto. Bloccante. */
    fun <T> make(photos: List<PhotoPage>, progress: Progress, base: File? = null, password: String = "", keep: (File) -> T): T = working { work ->
        val pdf = File(work, "photos.pdf")
        val step = { i: Int -> progress.step(i.toLong(), photos.size.toLong(), "") }
        val sheet = sheet
        val place = { w: Int, h: Int -> sheet.place(scan, w, h) }
        if (scan) OcrEngine(app).use { ocr ->
            PhotoPdf.write(photos, pdf, work, { page ->
                var lines = emptyList<OcrLine>()
                // il testo si cerca sulla pagina già regolata: cade nel punto giusto
                val jpeg = PhotoPdf.jpeg(page, sheet.side(true), sheet.jpeg(true)) { lines = OcrLayout.ordered(ocr.lines(it)) }
                PhotoPdf.Sheet(jpeg, lines)
            }, place, base, password, step)
        } else PhotoPdf.write(photos, pdf, work, { PhotoPdf.Sheet(PhotoPdf.jpeg(it, sheet.side(false), sheet.jpeg(false))) }, place, step = step)
        keep(pdf)
    }

    /** Le pagine come JPEG, che [keep] mette al loro posto: quelle non girate restano com'erano. Bloccante. */
    fun <T> images(photos: List<PhotoPage>, progress: Progress, keep: (List<File>) -> T): T = working { work ->
        keep(photos.mapIndexed { i, page ->
            progress.step(i.toLong(), photos.size.toLong(), "")
            File(work, "$i.jpg").also { if (page.turn == 0 && page.look.plain && page.file.extension == "jpg") page.file.copyTo(it) else it.writeBytes(PhotoPdf.jpeg(page, 4096, 90).bytes) }
        })
    }

    /** Quanto pesa davvero una pagina, fatta col foglio di adesso: per stimare il peso del PDF. Bloccante. */
    fun sample(page: PhotoPage, sheet: SheetSetup): Long = PhotoPdf.jpeg(page, sheet.side(scan), sheet.jpeg(scan)).bytes.size.toLong()

    private companion object {
        const val OPEN = "photoPdfOpen"
        const val SHOT = "photoPdfShot"
        const val NAME = "name"
        const val GOAL = "goal"
        const val SCAN = "scan"
        const val PHOTOS = "photos"
        const val ARRIVING = "arriving"
        const val SHEET = "sheet"
        const val SAME = "same"
    }
}
