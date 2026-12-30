package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.audio.PageSpeech
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileType
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.ocr.OcrPlan
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.text.TextFile
import java.io.File

/** Il testo di un file da mettere nell'indice. */
class FoundText(
    val text: String,
    /** Ha delle pagine che sono immagini, e non si sono riconosciute. */
    val scanned: Boolean = false,
    /** Almeno una parte viene dal riconoscimento. */
    val recognized: Boolean = false,
)

/** Chi riconosce il testo nelle immagini. */
interface Recognizer {
    /** Null se la foto non si riesce a leggere. */
    fun photo(file: File): String?

    /** Il testo delle [pages] di un PDF; mancano quelle che non si riescono a leggere. */
    fun pages(file: File, pages: List<Int>, check: () -> Unit): Map<Int, String>
}

/** Chi legge i PDF che hanno troppe pagine per pdfbox. */
fun interface LongPdfs {
    /** Dà a [page] il testo di una pagina dopo l'altra, finché ne vuole. Falso, senza leggere niente, se [file] non è così lungo o non si apre. */
    fun read(file: File, check: () -> Unit, page: (String) -> Boolean): Boolean
}

/** Da un file al suo testo, coi lettori dei visori e della lettura ad alta voce. Niente classi di Android: si prova sul PC. */
object FileTexts {
    /** Quanti caratteri si tengono di un file: un romanzo intero ne ha circa 600.000. */
    const val LIMIT = 1_000_000

    private const val MB = 1L shl 20
    private const val TEXT_BYTES = 4 * MB
    private const val PAGE_BYTES = 40 * MB
    private const val PDF_BYTES = 200 * MB
    private const val PHOTO_BYTES = 60 * MB

    /** Le pagine di una scansione che si riconoscono: ognuna costa circa quanto una foto. */
    private const val MAX_SCANS = 60

    private val PAGES = setOf(Reader.WEB, Reader.WORD, Reader.ODT, Reader.RTF, Reader.DOC, Reader.EPUB, Reader.FB2, Reader.MOBI, Reader.MAIL, Reader.POWERPOINT, Reader.ODP, Reader.PPT)
    private val SHEETS = setOf(Reader.EXCEL, Reader.ODS, Reader.XLS)
    private val TEXTS = setOf(Reader.TEXT, Reader.CSV, Reader.NOTEBOOK)

    // quelle che il telefono sa aprire da sé
    private val PHOTOS = setOf("jpg", "jpeg", "jpe", "jfif", "png", "webp", "heic", "heif", "hif", "avif", "bmp")

    // chiavi e certificati: niente da cercare, e meglio non averne una copia in più
    private val SECRETS = setOf("pem", "crt", "cer", "key", "pub", "asc")

    fun isPhoto(name: String) = FileTypes.extensionOf(name) in PHOTOS

    /** Se di un file che si chiama [name], grande [size] byte, si può cercare il testo; che lo abbia davvero lo dice [read]. */
    fun supports(name: String, size: Long): Boolean {
        if (size == 0L) return false
        val extension = FileTypes.extensionOf(name)
        if (extension in PHOTOS) return size <= PHOTO_BYTES
        if (extension in SECRETS) return false
        val type: FileType = FileTypes.of(name) ?: return extension.isEmpty() || extension == "ts"
        return when (type.reader) {
            null -> type.extension == "pdf" && size <= PDF_BYTES
            in TEXTS -> true
            in PAGES, in SHEETS -> size <= PAGE_BYTES
            else -> false
        }
    }

    /**
     * Legge [file]; null se dentro non è un documento. Un file rovinato o con la password lancia un'eccezione. Ogni tanto chiama [check],
     * che per fermare la lettura ne lancia una sua. Senza [recognizer] foto e scansioni non si leggono; senza [long] ogni PDF si apre con pdfbox.
     */
    fun read(file: File, temporaries: File, recognizer: Recognizer?, long: LongPdfs? = null, check: () -> Unit = {}): FoundText? {
        val head = file.inputStream().use { s -> ByteArray(FileTypes.HEAD).let { b -> b.copyOf(maxOf(0, s.read(b))) } }
        return when (FileTypes.kindOf(head, file.name)) {
            FileKind.PDF -> long?.let { long(file, recognizer, it, check) } ?: pdf(file, temporaries, recognizer, check)
            FileKind.PHOTO -> recognizer?.photo(file)?.let { FoundText(IndexText.clean(it), recognized = true) }
            FileKind.PAGE -> FoundText(when (FileTypes.readerOf(file.name)) {
                in TEXTS -> plain(file, check)
                in SHEETS -> open(file) { sheets(it, check) }
                in PAGES -> open(file) { pages(it, check) }
                else -> return null
            })
            else -> null
        }
    }

    // di un testo enorme si legge solo l'inizio
    private fun plain(file: File, check: () -> Unit): String {
        val text = TextFile(file.inputStream().use { s ->
            val b = ByteArray(minOf(file.length(), TEXT_BYTES).toInt())
            var n = 0
            while (n < b.size) n += s.read(b, n, b.size - n).also { if (it < 0) return@use b.copyOf(n) }
            b
        })
        val out = IndexText()
        for (i in 0 until text.parts) {
            check()
            if (!out.add(text.text(i))) break
        }
        return out.toString()
    }

    private fun <T> open(file: File, read: (PageSource) -> T): T = Readers.open(file, file.name).use(read)

    private fun pages(source: PageSource, check: () -> Unit): String {
        val out = IndexText()
        val web = source.info.style == "text"
        for (i in source.info.parts.indices) {
            check()
            // di una pagina web conta la pagina, non il codice che segue
            if (web && i > 0) break
            val spoken = PageSpeech.read(source.html(i), i, whole = true) { address -> source.resource(address.removePrefix("res/"))?.let { String(it.bytes) } }
            if (!spoken.paragraphs.all { out.add(it.text) }) break
        }
        return out.toString()
    }

    private fun sheets(source: PageSource, check: () -> Unit): String {
        val out = IndexText()
        if (source is SheetSource) for (i in source.info.parts.indices) {
            check()
            source.select(i)
            var more = out.add(source.info.parts[i])
            var cells = 0
            source.texts {
                if (++cells % 1000 == 0) check()
                more = out.add(it)
                more
            }
            if (!more) break
        }
        return out.toString()
    }

    // il testo si aggiunge man mano: tutto insieme non starebbe in memoria. Quello delle scansioni va in fondo
    private fun long(file: File, recognizer: Recognizer?, reader: LongPdfs, check: () -> Unit): FoundText? {
        val out = IndexText()
        val missing = ArrayList<Int>()
        var count = 0
        var more = true
        val read = reader.read(file, check) { text ->
            if (text.isBlank()) missing += count
            count++
            more = out.add(text)
            more
        }
        if (!read) return null
        if (more && recognizer != null && missing.isNotEmpty()) recognizer.pages(file, missing.take(MAX_SCANS), check).toSortedMap().values.all(out::add)
        return FoundText(out.toString(), scanned = recognizer == null && missing.isNotEmpty(), recognized = recognizer != null && missing.isNotEmpty())
    }

    private fun pdf(file: File, temporaries: File, recognizer: Recognizer?, check: () -> Unit): FoundText {
        val pages = PdfText.read(file, temporaries) {
            check()
            it < LIMIT
        }.pages
        val missing = OcrPlan.missing(pages)
        val seen = if (recognizer == null || missing.isEmpty()) emptyMap() else recognizer.pages(file, missing.take(MAX_SCANS), check)
        val out = IndexText()
        pages.withIndex().all { (i, p) -> out.add(seen[i] ?: p.text) }
        return FoundText(out.toString(), scanned = recognizer == null && missing.isNotEmpty(), recognized = recognizer != null && missing.isNotEmpty())
    }
}
