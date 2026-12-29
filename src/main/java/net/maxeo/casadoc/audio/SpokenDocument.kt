package net.maxeo.casadoc.audio

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.File

/**
 * Come si chiama una pagina di un testo da ascoltare. Frasi intere, perché genere e articoli cambiano da lingua a lingua: [number]
 * «Capitolo 3», [of] «Capitolo 3 di 8», [only] «Solo questo capitolo», [end] «Alla fine del capitolo», [stops] «si ferma alla fine del capitolo».
 */
enum class SpokenUnit(
    @StringRes val number: Int, @StringRes val of: Int, @StringRes val previous: Int, @StringRes val next: Int, @StringRes val only: Int, @StringRes val end: Int, @StringRes val stops: Int,
) {
    PAGE(R.string.audio_page_number, R.string.audio_page_of, R.string.audio_page_previous, R.string.audio_page_next, R.string.audio_page_only, R.string.audio_page_end, R.string.audio_page_stops),
    CHAPTER(R.string.audio_chapter_number, R.string.audio_chapter_of, R.string.audio_chapter_previous, R.string.audio_chapter_next, R.string.audio_chapter_only, R.string.audio_chapter_end, R.string.audio_chapter_stops),
    SLIDE(R.string.audio_slide_number, R.string.audio_slide_of, R.string.audio_slide_previous, R.string.audio_slide_next, R.string.audio_slide_only, R.string.audio_slide_end, R.string.audio_slide_stops),
    MAIL(R.string.audio_mail_number, R.string.audio_mail_of, R.string.audio_mail_previous, R.string.audio_mail_next, R.string.audio_mail_only, R.string.audio_mail_end, R.string.audio_mail_stops),
    PART(R.string.audio_part_number, R.string.audio_part_of, R.string.audio_part_previous, R.string.audio_part_next, R.string.audio_part_only, R.string.audio_part_end, R.string.audio_part_stops)
}

/**
 * Un testo da ascoltare, diviso in pagine ([titles], vuoti se non ne hanno) e letto una sezione per volta: tutte le pagine insieme
 * per un PDF, una pagina per gli altri. [read] può metterci un po': mai dal thread principale.
 */
abstract class SpokenDocument : Closeable {
    /** Riconosce il testo dal suo contenuto. */
    abstract val key: String
    abstract val unit: SpokenUnit
    abstract val titles: List<String>
    abstract val sections: Int

    /** Il nome che aveva il segnalibro prima della 0.4.12, se era un altro. */
    open val before: String? get() = null

    /** Da dove viene, se è un file. */
    open val file: File? get() = null

    /** La lingua che il testo dichiara, se lo fa; si sa dopo la prima lettura. */
    open val language: String? get() = null

    abstract fun read(section: Int): List<Paragraph>

    /** Una lettura dopo la chiusura riapre quello che serve. */
    override fun close() {}

    /** Se una sezione ha più pagine: allora da una all'altra ci si muove anche dentro la sezione. */
    open val paged: Boolean get() = sections == 1

    open fun sectionOf(page: Int) = if (sections == 1) 0 else page.coerceIn(0, sections - 1)

    /** La pagina con cui comincia la sezione [section]. */
    open fun firstPage(section: Int) = section

    /** «Capitolo 3», o il suo titolo. */
    fun name(page: Int) = titles.getOrNull(page)?.trim()?.ifEmpty { null } ?: tr(unit.number, page + 1)
}

/**
 * Il testo delle pagine di un PDF. Il punto a cui si è arrivati si conserva sotto l'impronta del file, come per gli altri testi: così lo si
 * ritrova anche senza rifare il testo. Prima era quella del testo, che di un PDF protetto ([locked]) non si è mai scritta.
 */
class SpokenPages(pages: List<String>, override val file: File? = null, locked: Boolean = false) : SpokenDocument() {
    private val paragraphs = SpokenText.of(pages)
    override val key = file?.let { OcrStore.key(it) } ?: Bookmarks.key(paragraphs)
    override val before = if (file == null || locked) null else Bookmarks.key(paragraphs)
    override val unit get() = SpokenUnit.PAGE
    override val titles = pages.map { "" }
    override val sections get() = 1

    override fun read(section: Int) = paragraphs
}

/**
 * Un PDF molto lungo, letto a gruppi di [size] pagine: ogni gruppo è una sezione, che [text] prende dal file quando serve. Così la voce passa
 * da sé da uno all'altro fino in fondo, anche a schermo spento, e il segnalibro sa in quale si era.
 */
class SpokenWindows(count: Int, private val size: Int, override val file: File, private val text: (IntRange) -> List<String>) : SpokenDocument() {
    override val key = OcrStore.key(file)
    override val unit get() = SpokenUnit.PAGE
    override val titles = List(count) { "" }
    override val sections = (count + size - 1) / size
    override val paged get() = true
    override fun sectionOf(page: Int) = page.coerceIn(titles.indices) / size
    override fun firstPage(section: Int) = section * size
    override fun read(section: Int) = firstPage(section).let { SpokenText.of(text(it until minOf(titles.size, it + size)), it) }
}

/** Il testo di un file del visore a pagine, preso dal suo lettore. Il file si apre qui: può volerci qualche secondo. */
class SpokenFile(override val file: File, private val type: String) : SpokenDocument() {
    private var source: PageSource? = null
    override val key = OcrStore.key(file)
    override val unit: SpokenUnit
    override val titles: List<String>
    override val sections get() = titles.size

    @Volatile override var language: String? = null
        private set

    // una pagina web si legge com'è impaginata: le parti del visore sono il suo codice
    private val web = FileTypes.readerOf(file.name, type) == Reader.WEB

    init {
        val info = source().info
        titles = if (web) listOf("") else info.parts
        val reader = FileTypes.readerOf(file.name, type)
        // un file che non è quello che dice il nome si vede come byte: non è un testo; di una pagina web enorme c'è solo il codice
        if (if (web) source().resource(PAGE) == null else (info.style == "text") != (reader == Reader.TEXT)) {
            close()
            throw UnreadableException(tr(R.string.audio_text_unreadable))
        }
        unit = when (info.style) {
            "book" -> SpokenUnit.CHAPTER
            "powerpoint" -> SpokenUnit.SLIDE
            "mail" -> SpokenUnit.MAIL
            else -> SpokenUnit.PART
        }
    }

    private fun source() = source ?: Readers.open(file, file.name, type).also { source = it }

    @Synchronized override fun read(section: Int): List<Paragraph> {
        val from = source()
        val html = if (web) from.resource(PAGE)?.let { String(it.bytes) }.orEmpty() else from.html(section)
        val spoken = PageSpeech.read(html, section) { address -> from.resource(address.removePrefix("res/"))?.let { String(it.bytes) } }
        if (language == null) language = spoken.language
        // un documento Word intero in memoria c'è già nella pagina
        if (sections == 1) close()
        val number = "${section + 1}"
        return if (unit != SpokenUnit.SLIDE) spoken.paragraphs else spoken.paragraphs.map { if (it.text == number) Paragraph(section, number, true) else it }
    }

    @Synchronized override fun close() {
        source?.close()
        source = null
    }

    companion object {
        private const val PAGE = "page.html"
        private val READERS = setOf(Reader.WEB, Reader.WORD, Reader.ODT, Reader.RTF, Reader.DOC, Reader.EPUB, Reader.FB2, Reader.MOBI, Reader.MAIL, Reader.POWERPOINT, Reader.ODP, Reader.PPT)
        private val TEXTS = setOf("txt", "text", "md", "markdown")

        /** Se è un testo da ascoltare: non codice, dati, fogli e modelli. */
        fun supports(name: String, type: String): Boolean = FileTypes.of(name, type)?.let { it.reader in READERS || it.reader == Reader.TEXT && it.extension in TEXTS } == true
    }
}
