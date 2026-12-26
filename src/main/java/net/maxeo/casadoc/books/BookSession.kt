package net.maxeo.casadoc.books

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Book
import net.maxeo.casadoc.view.book.BookPage
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** Quello che serve sapere di un libro aperto. [text] è falso per un libro solo da ascoltare: allora i capitoli sono le parti dell'audio. */
class BookInfo(
    val key: String,
    val title: String,
    val author: String,
    val text: Boolean,
    val chapters: List<String>,
    /** Quanto è lungo ogni capitolo: caratteri, o secondi per un libro solo da ascoltare. */
    val sizes: List<Long>,
    /** Le righe dell'indice: titolo, livello, capitolo e il punto dentro il capitolo (l'`id` nella pagina, o vuoto). */
    val contents: List<Contents>,
) {
    private val before = sizes.runningFold(0L) { sum, s -> sum + maxOf(1, s) }

    /** Quanto se n'è passato a [place], da 0 a 1. */
    fun progress(place: BookPlace): Double {
        val total = before.last().takeIf { it > 0 } ?: return 0.0
        val c = place.chapter.coerceIn(0, maxOf(0, sizes.size - 1))
        return ((before[c] + place.at * maxOf(1, sizes.getOrElse(c) { 1 })) / total).coerceIn(0.0, 1.0)
    }

    /** «Capitolo 3», o il suo titolo. */
    fun name(chapter: Int) = chapters.getOrNull(chapter)?.trim()?.ifEmpty { null } ?: tr(R.string.audio_chapter_number, chapter + 1)

    /** Il titolo che si vede per [chapter], dall'indice o dal capitolo; vuoto se non ne ha. */
    fun titleOf(chapter: Int): String = (entry(chapter)?.title ?: chapters.getOrNull(chapter)).orEmpty().trim()

    /** La riga dell'indice in cui si è: l'ultima che porta a [chapter] o prima. */
    fun entry(chapter: Int): Contents? = contents.lastOrNull { it.chapter <= chapter }
}

class Contents(val title: String, val level: Int, val chapter: Int, val anchor: String)

/** Come si vuole il testo: grandezza in pixel e colori (light, dark, sepia, black). */
data class Look(val size: Int, val theme: String)

/**
 * Un libro aperto nel lettore: il file, quello che se ne ricorda e il punto a cui si è. Si apre con [open] fuori dal thread
 * principale; tutto il resto dal thread principale.
 */
class BookSession(private val app: CasadocApp, val path: String, private val shelfKey: String?, val shownTitle: String) {
    private val store get() = app.books.store
    private val main = Handler(Looper.getMainLooper())

    var info by mutableStateOf<BookInfo?>(null)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var record by mutableStateOf(BookRecord())
        private set

    /** Il punto a cui si è: dove si legge o, mentre si ascolta, dove si sente. */
    var place by mutableStateOf(BookPlace(0))
        private set

    /** Fin dove arriva quello che si vede del capitolo, da 0 a 1, e il testo da cui comincia: per i segnalibri. */
    var seenTo by mutableStateOf(0.0)
        private set
    private var seenText = ""

    /** Il punto è arrivato dalla pagina o dal ricordo, non è più quello iniziale. */
    var placed by mutableStateOf(false)
        private set

    @Volatile var look = Look(18, "light")

    /** La pagina che mostra il testo, finché c'è: per mandarle i comandi. */
    var run: ((String) -> Unit)? = null

    val file = File(path)
    var page: BookPage? = null
        private set
    var spoken: SpokenBook? = null
        private set
    var audio by mutableStateOf<AudioBook?>(null)
        private set

    /** Il libro ha dentro il suo audio, coi tempi del testo. */
    val narrated get() = page?.book?.narration != null

    /** I file dell'audiolibro collegato che non ci sono più. */
    var missing by mutableStateOf(emptyList<String>())
        private set

    /** Si è appena collegato un audiolibro: va detto se l'abbinamento ai capitoli torna. */
    var askMatch by mutableStateOf(false)

    val bridge = BookBridge(this)
    private var saved = 0L
    private var closed = false

    // ---------------------------------------------------------------- apertura

    /** Bloccante: legge il libro, o l'audiolibro se è solo da ascoltare. */
    fun open() {
        try {
            val opened = if (AudioBook.isAudio(file.name)) openAudio() else openText()
            main.post {
                if (closed) return@post
                info = opened.first
                record = opened.second
                opened.second.place?.let {
                    place = it
                    placed = true
                }
                loadAudio()
                // si ricorda che lo si è aperto adesso
                change { it.copy(opened = System.currentTimeMillis()) }
            }
        } catch (e: UnreadableException) {
            main.post { problem = e.message }
        } catch (e: IOException) {
            main.post { problem = tr(R.string.common_file_damaged) }
        } catch (e: RuntimeException) {
            AppLog.warning(TAG, LogEvent.BOOK_OPEN, e)
            main.post { problem = tr(R.string.common_file_damaged) }
        } catch (e: OutOfMemoryError) {
            main.post { problem = tr(R.string.common_file_too_large) }
        }
    }

    private fun openText(): Pair<BookInfo, BookRecord> {
        val source = Readers.open(file, file.name)
        val book = (source as? BookPage)?.book ?: run {
            source.close()
            throw UnreadableException(tr(R.string.books_not_a_book))
        }
        page = source
        spoken = SpokenBook(file, source, OcrStore.key(file))
        val key = BookStore.keyOf(book.id)
        val titles = Book.titles(book.contents, book.chapters.size).mapIndexed { i, t -> t.ifBlank { book.chapters[i].title } }
        val contents = book.contents.map { Contents(it.title, it.level, it.target.part, it.target.id) }
            .ifEmpty { titles.mapIndexedNotNull { i, t -> if (t.isBlank()) null else Contents(t, 0, i, "") } }
        val info = BookInfo(key, book.title.ifBlank { shownTitle }, book.author, true, titles, book.chapters.map { it.size }, contents)
        return info to (store[key] ?: BookRecord())
    }

    private fun openAudio(): Pair<BookInfo, BookRecord> {
        val key = shelfKey ?: Books.audioKey(listOf(file))
        val record = store[key] ?: BookRecord()
        val link = record.audio ?: AudioBook.link(listOf(file))
        val audio = AudioBook.load(link)
        main.post { if (!closed) this.audio = audio }
        val titles = audio.sections.map { it.title }
        val info = BookInfo(key, shownTitle, "", false, titles, audio.sections.map { it.length.toLong() }, titles.mapIndexed { i, t -> Contents(t, 0, i, "") })
        return info to record.copy(audio = link)
    }

    /** Prepara l'audiolibro collegato, se c'è: in sottofondo. */
    fun loadAudio() {
        val link = record.audio ?: return
        if (info?.text != true) {
            missing = AudioBook.missing(link)
            return
        }
        app.scope.launch {
            val gone = withContext(Dispatchers.IO) { AudioBook.missing(link) }
            missing = gone
            if (gone.isNotEmpty()) return@launch
            val loaded = withContext(Dispatchers.IO) { runCatching { AudioBook.load(link) }.getOrNull() }
            if (record.audio == link) audio = loaded
        }
    }

    /** Prepara l'audio che sta dentro il libro, se non è già pronto; torna che cosa dire se non va. */
    suspend fun prepareNarration(): UiText? {
        val i = info ?: return UiText(R.string.common_file_damaged)
        val narration = page?.book?.narration ?: return UiText(R.string.common_file_damaged)
        val made = try {
            withContext(Dispatchers.IO) { NarratedBook.load(narration, i.chapters.indices.map(i::name), File(app.cacheDir, "books-audio"), "${i.key}-${file.length()}-${file.lastModified()}") }
        } catch (e: FileProblem) {
            return e.text
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            // il libro si è chiuso, o è rovinato
            AppLog.warning(TAG, LogEvent.BOOK_OPEN, e)
            null
        } ?: return UiText(R.string.common_file_damaged)
        // intanto si può aver collegato un altro audiolibro
        if (record.audio == null) audio = made
        return null
    }

    /** Collega [link] a questo libro, con l'abbinamento ai capitoli. */
    fun link(link: AudioLink?) {
        change { it.copy(audio = link, narrator = if (link == null) Narrator.VOICE else it.narrator) }
        audio = null
        missing = emptyList()
        loadAudio()
    }

    // ---------------------------------------------------------------- dove si è

    /** Il capitolo [part] e la lettera [letter] su [count], dalla pagina che si scorre. */
    internal fun read(part: Int, letter: Int, count: Int, to: Double, text: String) {
        placed = true
        // mentre si ascolta il segno, e il segnalibro, li dà quello che si sente
        if (app.books.listening.active && app.books.listening.session === this) return
        seenTo = to
        seenText = text
        move(BookPlace(part, Fractions.of(letter, count)))
    }

    /** Dove si sente, da chi legge ad alta voce. */
    fun heard(to: BookPlace, text: String = "") {
        placed = true
        // il segnalibro va dove si sente, non dove si guarda
        seenTo = to.at
        seenText = text
        move(to)
    }

    private fun move(to: BookPlace) {
        val i = info ?: return
        place = to
        val progress = i.progress(to)
        val now = System.currentTimeMillis()
        record = record.copy(place = to, progress = progress, chapterTitle = i.titleOf(to.chapter).take(200))
        if (now - saved > SAVE_EVERY) save()
    }

    /** Scrive subito quello che si ricorda. */
    fun save() {
        val i = info ?: return
        saved = System.currentTimeMillis()
        val keep = record
        // il titolo del capitolo va anche nei ricordi di prima, che non l'avevano
        val title = keep.place?.let { i.titleOf(it.chapter).take(200) } ?: keep.chapterTitle
        thread { store.change(i.key) { it.copy(place = keep.place, progress = keep.progress, chapterTitle = title) } }
    }

    private fun change(update: (BookRecord) -> BookRecord) {
        val i = info ?: return
        record = update(record)
        val keep = record
        thread { store.change(i.key) { update(it).copy(place = keep.place, progress = keep.progress) } }
    }

    fun setNarrator(n: Narrator) = change { it.copy(narrator = n) }

    /** Una frase toccata nella pagina: chi ascolta riparte da lì. */
    internal fun tapped(part: Int, letter: Int, count: Int) = app.books.listening.tapped(this, BookPlace(part, Fractions.of(letter, count)))

    // ---------------------------------------------------------------- segnalibri

    /** I segnalibri che si vedono adesso. */
    val marked get() = Bookmarks.inView(record.bookmarks, place.chapter, place.at - 0.0005, maxOf(seenTo, place.at) + 0.0005).isNotEmpty()

    /** Mette o toglie il segnalibro dove si guarda; dice se adesso c'è. */
    fun toggleBookmark(): Boolean {
        val before = marked
        change { it.copy(bookmarks = Bookmarks.toggle(it.bookmarks, place, place.at - 0.0005, maxOf(seenTo, place.at) + 0.0005, seenText)) }
        return !before
    }

    fun removeBookmark(mark: Bookmark) = change { it.copy(bookmarks = it.bookmarks - mark) }

    // ---------------------------------------------------------------- comandi alla pagina

    fun go(to: BookPlace) {
        val shown = to.onText()
        place = to
        run?.invoke("window.book?.go(${shown.chapter}, ${shown.at})")
        if (info?.text == false) move(to)
    }

    fun goTo(entry: Contents) {
        if (entry.anchor.isEmpty()) return go(BookPlace(entry.chapter))
        place = BookPlace(entry.chapter)
        run?.invoke("window.book?.goId(${entry.chapter}, ${JSONQuote(entry.anchor)})")
    }

    fun mark(part: Int, sentence: IntRange?, word: IntRange?, follow: Boolean) {
        if (sentence == null) run?.invoke("window.book?.mark(-1)")
        else run?.invoke("window.book?.mark($part, ${sentence.first}, ${sentence.last}, ${word?.first ?: -1}, ${word?.last ?: -1}, $follow)")
    }

    fun applyLook(next: Look) {
        look = next
        run?.invoke("window.book?.look(${next.size}, '${next.theme}')")
    }

    /** Bloccante, dal thread della pagina: il punto da cui comincia, portando quello salvato dalla versione di prima. */
    internal fun start(legacy: String): String {
        val key = info?.key ?: return "{}"
        var at = store[key]?.place
        if (at == null) {
            val (found, mark) = migrate(legacy)
            at = found
            if (found != null) {
                fun moved(r: BookRecord) = r.copy(place = found, progress = info?.progress(found) ?: 0.0,
                    bookmarks = mark?.let { Bookmarks.toggle(r.bookmarks, it.place, it.place.at, it.place.at, it.text) } ?: r.bookmarks)
                store.change(key, ::moved)
                main.post {
                    if (record.place == null) {
                        place = found
                        record = moved(record)
                    }
                }
            }
        }
        val shown = (if (placed) place else at ?: place).onText()
        return Json.compact(JsonObject("part" to JsonNumber(shown.chapter.toLong()), "at" to JsonNumber(shown.at), "size" to JsonNumber(look.size.toLong()), "theme" to JsonText(look.theme)))
    }

    /** I punti della versione di prima: il segno, e il punto della voce come segnalibro se era altrove. */
    private fun migrate(legacy: String): Pair<BookPlace?, Bookmark?> {
        val text = spoken ?: return null to null
        val fromPage = legacy.takeIf { it.length > 2 }?.let { LegacyPlaces.fromPage(it, text::html) }
        // il punto della voce del telefono, che si riconosceva dal contenuto del file
        var said = ""
        val voice = app.speech.bookmarks[text.key]?.takeIf { it.section < text.sections }?.let { mark ->
            val chapter = runCatching { text.text(mark.section) }.getOrNull() ?: return@let null
            said = chapter.sentenceText(mark.place)
            chapter.letterOf(mark.place)?.let { BookPlace(mark.section, chapter.fraction(it)) } ?: BookPlace(mark.section)
        }
        val (place, mark) = LegacyPlaces.merge(fromPage, voice)
        return place to mark?.let { Bookmark(it, said) }
    }

    fun close() {
        if (closed) return
        closed = true
        run = null
        save()
        val source = page
        page = null
        // può essere ancora in corso una lettura: chiudere aspetta che finisca
        thread { synchronized(spoken ?: Any()) { source?.close() } }
    }

    private companion object {
        const val TAG = "CasadocBooks"
        const val SAVE_EVERY = 3_000L

        fun JSONQuote(s: String) = Json.compact(JsonText(s))
    }
}

/** Quello che la pagina del libro dice all'app (book.js): da un thread della WebView, e da lì al thread principale. */
class BookBridge(private val session: BookSession) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface fun start(legacy: String): String = session.start(legacy)

    @JavascriptInterface fun place(part: Int, letter: Int, count: Int, to: Double, text: String) {
        main.post { session.read(part, letter, count, to, text) }
    }

    @JavascriptInterface fun tapped(part: Int, letter: Int, count: Int) {
        main.post { session.tapped(part, letter, count) }
    }
}
