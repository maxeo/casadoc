package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Media
import net.maxeo.casadoc.view.powerpoint.model.Presentation
import net.maxeo.casadoc.view.powerpoint.model.Slide
import java.time.LocalDate

/** Una presentazione di PowerPoint 97-2003. All'apertura si leggono il documento e i titoli; le slide si leggono quando servono. */
internal class PptPresentation(private val file: PptFile) : Presentation {
    /** Una pagina nell'elenco del documento; [texts] sono i suoi testi, quando PowerPoint li ha scritti qui invece che nella slide. */
    class Entry(val part: Int, val id: Int, val texts: List<PptRecord>)

    private val document = file.document
    private val environment = document.child(PptRecord.ENVIRONMENT)
    private val drawings = document.child(PptRecord.DRAWING_GROUP)?.child(PptRecord.DGG)
    private val entries: List<Entry>
    private val masterEntries = entries(1)
    private val noteEntries by lazy(LazyThreadSafetyMode.NONE) { entries(2).associateBy { it.id } }
    private val masters = HashMap<Int, PptSheet?>()
    private val firstNumber: Int

    val pictures = PptPictures(file.container, drawings?.child(PptRecord.BLIP_STORE))
    val fonts: Map<Int, String> = environment?.child(PptRecord.FONTS)?.children(PptRecord.FONT).orEmpty().associate { it.instance to it.text().take(64) }

    /** Lo stile di tutti i testi, e quello di ogni livello. */
    val commonStyle: PptStyle
    val commonStyles: List<PptStyle>?

    /** Filmati e suoni, dal loro numero. */
    val media = HashMap<Int, Media>()
    private val links = HashMap<Int, PptRecord>()
    private val headers = document.children(PptRecord.HEADERS_FOOTERS).firstOrNull { it.instance == 3 }

    /** I numeri degli elenchi dei testi che stanno nell'elenco delle slide, dalla slide e dal posto del testo. */
    private val outlineNumbers by lazy(LazyThreadSafetyMode.NONE) {
        val out = HashMap<Pair<Int, Int>, List<Pair<Int, Int>?>>()
        var key: Pair<Int, Int>? = null
        val tagged = document.child(PptRecord.DOC_INFO)?.children(PptRecord.TAGS).orEmpty().flatMap(PptText::tagged)
        for (r in tagged.flatMap { if (it.type == PptRecord.OUTLINE_PROPS_9) it.inside(0) else listOf(it) }) {
            if (r.type == PptRecord.OUTLINE_HEADER && r.size >= 4) key = r.i32(0) to r.instance
            else if (r.type == PptRecord.TEXT_STYLE_9) key?.let { out[it] = PptText.numbers(r) }
        }
        out
    }

    override val width: Double
    override val height: Double
    override val titles: List<String>
    override val warnings: List<String>

    init {
        val atom = document.child(PptRecord.DOCUMENT_ATOM)?.takeIf { it.size >= 8 }
        width = (atom?.i32(0) ?: 0).takeIf { it in 6..600_000 }?.div(6.0) ?: 960.0
        height = (atom?.i32(4) ?: 0).takeIf { it in 6..600_000 }?.div(6.0) ?: 720.0
        firstNumber = if (atom != null && atom.size >= 34) atom.u16(32) else 1
        val all = entries(0)
        if (all.isEmpty()) throw UnreadableException(tr(R.string.office_presentation_empty))
        warnings = SlideLimits.tooMany(all.size)
        entries = all.take(SlideLimits.MAX_SLIDES)
        val character = environment?.child(PptRecord.DEFAULT_CHARACTER)?.let { whole { PptInput(it).character() } }
        val paragraph = environment?.child(PptRecord.DEFAULT_PARAGRAPH)?.let { whole { PptInput(it).paragraph() } }
        commonStyle = (character ?: PptStyle()).over(paragraph)
        commonStyles = environment?.child(PptRecord.MASTER_STYLE)?.let { whole { PptStyle.levels(it) } }
        for (r in document.child(PptRecord.EXTERNAL_LIST)?.children.orEmpty()) whole {
            if (r.type == PptRecord.LINK) r.child(PptRecord.LINK_ATOM)?.let { links[it.i32(0)] = r }
            MEDIA[r.type]?.let { kind -> (r.child(PptRecord.MEDIA_ATOM) ?: r.children.firstNotNullOfOrNull { it.child(PptRecord.MEDIA_ATOM) })?.let { media[it.i32(0)] = kind } }
        }
        titles = entries.map { entry -> whole { title(entry) }.orEmpty() }
    }

    override fun slide(index: Int): Slide {
        val entry = entries[index]
        val part = file.part(entry.part)?.takeIf { it.type == PptRecord.SLIDE } ?: throw UnreadableException(tr(R.string.office_slide_missing))
        val sheet = PptSheet(part, master(masterOf(part)))
        val own = part.children(PptRecord.HEADERS_FOOTERS).firstOrNull()
        val inside = sheet.shapes.flatMap { it.nested() }.any { it.child(PptRecord.CLIENT_DATA)?.child(PptRecord.HF_PLACEHOLDER) != null }
        val context = PptContext(this, entry, index, index + firstNumber, PptHeaders.of(own ?: headers), !inside)
        val elements = buildList {
            if (sheet.showsMaster) sheet.parent?.let { addAll(PptShapes(context, it).read(fromMaster = true)) }
            addAll(PptShapes(context, sheet).read())
        }
        val background = sheet.background?.let { shape -> sheet.colors.fill(shape, pictures) }
        val notes = noteEntries[sheet.notesId]?.let { note -> whole { notes(note) } }.orEmpty()
        return Slide(background ?: "#ffffff", elements, notes, context.warnings.toList())
    }

    override fun resource(name: String) = pictures.resource(name)

    override fun close() = file.close()

    /** La slide con numero [id] nel file, contando da zero. */
    fun indexOf(id: Int): Int? = entries.indexOfFirst { it.id == id }.takeIf { it >= 0 }

    val slides get() = entries.indices

    fun hyperlink(id: Int): PptRecord? = links[id]

    fun outlineNumbers(slide: Int, text: Int) = outlineNumbers[slide to text].orEmpty()

    /** Le pagine di un tipo: 0 le slide, 1 i mastri, 2 le note. */
    private fun entries(kind: Int): List<Entry> {
        val out = ArrayList<Entry>()
        var texts = ArrayList<PptRecord>()
        for (r in document.children(PptRecord.LIST_WITH_TEXT).filter { it.instance == kind }.flatMap { it.children }) {
            if (r.type == PptRecord.SLIDE_PERSIST && r.size >= 16) {
                texts = ArrayList()
                out += Entry(r.i32(0), r.i32(12), texts)
            } else texts += r
        }
        return out
    }

    private fun masterOf(part: PptRecord) = part.child(PptRecord.SLIDE_ATOM)?.let { if (it.size >= 16) it.i32(12) else null }

    /** Il mastro numero [id]; quello delle slide di titolo ne ha a sua volta uno. Se manca vale il primo. */
    private fun master(id: Int?, inner: Boolean = false): PptSheet? {
        val entry = masterEntries.firstOrNull { it.id == id } ?: (if (inner) null else masterEntries.firstOrNull()) ?: return null
        return masters.getOrPut(entry.id) {
            val part = file.part(entry.part)
            when (part?.type) {
                PptRecord.MAIN_MASTER -> PptSheet(part, null)
                // più di due uno sull'altro non ce ne sono: un file che lo dice gira in tondo
                PptRecord.SLIDE -> PptSheet(part, if (inner) null else master(masterOf(part), inner = true))
                else -> null
            }
        }
    }

    private fun title(entry: Entry): String {
        fun first(records: List<PptRecord>): String? {
            val at = records.indexOfFirst { it.type == PptRecord.TEXT_HEADER && it.i32(0).let { t -> t == 0 || t == 6 } }
            return if (at < 0) null else PptText.plain(records.drop(at + 1).takeWhile { it.type != PptRecord.TEXT_HEADER }).takeIf { it.isNotBlank() }
        }
        val text = first(entry.texts) ?: file.part(entry.part)?.let { part -> PptSheet(part, null).shapes.asSequence().flatMap { it.nested() }.firstNotNullOfOrNull { s -> s.child(PptRecord.TEXTBOX)?.let { first(it.children) } } }
        return SlideLimits.title(text.orEmpty().replace('\u000B', ' '))
    }

    private fun notes(entry: Entry): String {
        val part = file.part(entry.part)?.takeIf { it.type == PptRecord.NOTES } ?: return ""
        return PptSheet(part, null).shapes.flatMap { it.nested() }.mapNotNull { it.child(PptRecord.TEXTBOX)?.children }
            .filter { records -> records.firstOrNull { it.type == PptRecord.TEXT_HEADER }?.i32(0) == NOTES_TEXT }
            .joinToString("\n") { PptText.plain(it).replace('\r', '\n').replace('\u000B', '\n') }.trim()
    }

    /** Le forme di un gruppo, anche quelle dentro altri gruppi. */
    private fun PptRecord.nested(depth: Int = 0): List<PptRecord> = when {
        type == PptRecord.SHAPE -> listOf(this)
        type == PptRecord.GROUP && depth < SlideLimits.MAX_DEPTH -> children.flatMap { it.nested(depth + 1) }
        else -> emptyList()
    }

    private companion object {
        const val NOTES_TEXT = 2

        /** AVI e altri filmati, poi CD, MIDI e suoni. */
        val MEDIA = mapOf(4101 to Media.VIDEO, 4102 to Media.VIDEO, 4103 to Media.VIDEO, 4109 to Media.AUDIO, 4110 to Media.AUDIO, 4111 to Media.AUDIO, 4112 to Media.AUDIO)

        /** Un pezzo rovinato non impedisce di aprire il resto. */
        fun <T> whole(read: () -> T): T? = try {
            read()
        } catch (e: IndexOutOfBoundsException) {
            null
        }
    }
}

/** Data, intestazione e piè di pagina di una slide; vuoti quelli che non si vedono. */
internal class PptHeaders(val showsDate: Boolean, val showsNumber: Boolean, val showsFooter: Boolean, val date: String, val header: String, val footer: String) {
    companion object {
        fun of(r: PptRecord?): PptHeaders {
            val flags = r?.child(PptRecord.HEADERS_FOOTERS_ATOM)?.let { if (it.size >= 4) it.u16(2) else null } ?: 0
            fun text(kind: Int) = r?.child(PptRecord.STRING, kind)?.text().orEmpty()
            return PptHeaders(flags and 1 != 0, flags and 8 != 0, flags and 0x20 != 0, if (flags and 4 != 0) text(0) else today(), text(1), text(2))
        }

        fun today(): String = Formats.numericDate(LocalDate.now())
    }
}

/** Quello che serve mentre si costruisce una slide: il file, i campi da riempire, i collegamenti e i limiti. */
internal class PptContext(private val presentation: PptPresentation, private val entry: PptPresentation.Entry, private val index: Int, val number: Int, val headers: PptHeaders, private val masterFields: Boolean) : SlideLimits() {
    val pictures get() = presentation.pictures
    val media: Map<Int, Media> get() = presentation.media
    val commonStyle get() = presentation.commonStyle
    val commonStyles get() = presentation.commonStyles

    fun font(id: Int?): String? = id?.let(presentation.fonts::get)

    /** Se un segnaposto del mastro si vede: solo data, numero e piè di pagina, quando la slide non ha i suoi. */
    fun showsField(placeholder: Int) = masterFields && when (placeholder) {
        7 -> headers.showsDate
        8 -> headers.showsNumber
        9 -> headers.showsFooter
        else -> false
    }

    /** I record del testo numero [text] fra quelli scritti nell'elenco delle slide. */
    fun outline(text: Int): List<PptRecord> {
        val starts = entry.texts.indices.filter { entry.texts[it].type == PptRecord.TEXT_HEADER }
        val from = starts.getOrNull(text) ?: return emptyList()
        return entry.texts.subList(from, starts.getOrElse(text + 1) { entry.texts.size })
    }

    fun outlineNumbers(text: Int) = presentation.outlineNumbers(entry.id, text)

    /** Dove porta un'azione (`InteractiveInfo`). */
    fun link(r: PptRecord): Link? {
        val atom = r.child(PptRecord.INTERACTIVE_ATOM)?.takeIf { it.size >= 11 } ?: return null
        return when (atom.u8(8)) {
            JUMP -> when (atom.u8(10)) {
                1 -> index + 1
                2 -> index - 1
                3 -> 0
                4 -> presentation.slides.last
                else -> null
            }?.takeIf { it in presentation.slides }?.let { Link.ToSlide(it) }
            HYPERLINK -> presentation.hyperlink(atom.i32(4))?.let(::target)
            else -> null
        }
    }

    private fun target(link: PptRecord): Link? {
        val address = link.child(PptRecord.STRING, 1)?.text().orEmpty()
        val place = link.child(PptRecord.STRING, 3)?.text().orEmpty()
        if (address.isNotEmpty()) return Link.Web(if (place.isEmpty() || '#' in address) address else "$address#$place")
        // «numero nel file, posto, titolo»
        return place.substringBefore(',').trim().toIntOrNull()?.let(presentation::indexOf)?.let { Link.ToSlide(it) }
    }

    private companion object {
        const val JUMP = 3
        const val HYPERLINK = 4
    }
}
