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
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.pdf.PhotoPlace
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

    /** Quante pagine sono rimaste da quando l'app si è chiusa: si chiede che farne. */
    var left by mutableIntStateOf(0)
        private set

    private val draft = app.getSharedPreferences("pages", Context.MODE_PRIVATE)

    // sotto shots/, dove la fotocamera può scrivere e Android non fa pulizia
    private val folder = File(app.filesDir, "shots/pages")

    /** Le immagini ancora da copiare. */
    private val arriving = mutableListOf<Uri>()
    private val copying = Mutex()

    init {
        app.scope.launch(Dispatchers.IO) { work.listFiles()?.forEach { it.deleteRecursively() } }
        val kept = lines(PHOTOS).map { PhotoPage(File(folder, it.substringAfter(' ')), it.substringBefore(' ').toInt()) }.filter { it.file.isFile }
        val coming = lines(ARRIVING)
        when {
            saved.get<Boolean>(OPEN) == true && draft.contains(NAME) -> resume()
            kept.isEmpty() && coming.isEmpty() -> clear()
            else -> left = kept.size + coming.size
        }
    }

    private fun lines(key: String) = draft.getString(key, null).orEmpty().lines().filter { it.isNotEmpty() }

    /** Riprende le pagine rimaste. */
    fun resume() {
        left = 0
        scan = draft.getBoolean(SCAN, false)
        goal = PagesGoal.decode(draft.getString(GOAL, null)!!)
        photos.clear()
        photos += lines(PHOTOS).map { PhotoPage(File(folder, it.substringAfter(' ')), it.substringBefore(' ').toInt()) }.filter { it.file.isFile }
        name = draft.getString(NAME, null)
        saved[OPEN] = true
        add(lines(ARRIVING).map(Uri::parse))
    }

    fun start(name: String, goal: PagesGoal, scan: Boolean = false) {
        clear()
        this.goal = goal
        this.scan = scan
        this.name = name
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

    private fun keep() = draft.edit().putString(NAME, name).putString(GOAL, goal.encoded()).putBoolean(SCAN, scan)
        .putString(PHOTOS, photos.joinToString("\n") { "${it.turn} ${it.file.name}" }).putString(ARRIVING, arriving.joinToString("\n")).apply()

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
                    if (copy == null) lost++ else photos += PhotoPage(copy)
                    keep()
                    // la copia dello scanner non serve più a nessuno
                    if (copy != null && uri.scheme == "file") withContext(Dispatchers.IO) { File(uri.path!!).takeIf { it.startsWith(app.cacheDir) }?.delete() }
                }
                adding = arriving.isNotEmpty()
                if (lost > 0) say(UiText.plural(R.plurals.edit_photos_lost, lost, lost))
                if (first && scan && goal !is PagesGoal.Append) photos.firstOrNull()?.let { propose(it) }
            }
        }
    }

    private fun copy(uri: Uri): File? {
        val file = new(app.contentResolver.getType(uri)?.let { t -> FileTypes.all.firstOrNull { t in it.mimes }?.extension } ?: "jpg")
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

    /** Il file in cui la fotocamera scrive il prossimo scatto. */
    fun shot(): File = new("jpg").also { saved[SHOT] = it.path }

    fun addShot(taken: Boolean) {
        val file = saved.get<String>(SHOT)?.let(::File) ?: return
        saved[SHOT] = null
        if (taken && file.length() > 0) {
            photos += PhotoPage(file)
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

    fun remove(photo: PhotoPage) {
        photos.remove(photo)
        keep()
        photo.file.delete()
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
        if (scan) OcrEngine(app).use { ocr ->
            PhotoPdf.write(photos, pdf, work, { page ->
                var lines = emptyList<OcrLine>()
                val jpeg = PhotoPdf.jpeg(page, PhotoPdf.SCAN_SIDE, PhotoPdf.SCAN_QUALITY) { lines = OcrLayout.ordered(ocr.lines(it)) }
                PhotoPdf.Sheet(jpeg, lines)
            }, PhotoPlace::scan, base, password, step)
        } else PhotoPdf.write(photos, pdf, work, step = step)
        keep(pdf)
    }

    /** Le pagine come JPEG, che [keep] mette al loro posto: quelle non girate restano com'erano. Bloccante. */
    fun <T> images(photos: List<PhotoPage>, progress: Progress, keep: (List<File>) -> T): T = working { work ->
        keep(photos.mapIndexed { i, page ->
            progress.step(i.toLong(), photos.size.toLong(), "")
            File(work, "$i.jpg").also { if (page.turn == 0 && page.file.extension == "jpg") page.file.copyTo(it) else it.writeBytes(PhotoPdf.jpeg(page, 4096, 90).bytes) }
        })
    }

    private companion object {
        const val OPEN = "photoPdfOpen"
        const val SHOT = "photoPdfShot"
        const val NAME = "name"
        const val GOAL = "goal"
        const val SCAN = "scan"
        const val PHOTOS = "photos"
        const val ARRIVING = "arriving"
    }
}
