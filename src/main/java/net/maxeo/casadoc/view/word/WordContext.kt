package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.Relationship
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.chart.Charts
import net.maxeo.casadoc.view.word.model.DocumentPage
import net.maxeo.casadoc.view.word.model.RunFormat

/** Quello che i pezzi del lettore hanno in comune mentre leggono un documento: parti, stili, elenchi, campi aperti, limiti e avvisi. */
internal class WordContext(private val pack: OfficePackage, val main: String, private val images: PackageImages, private val maxBlocks: Int) {
    val settings = related(main, "settings")
    val theme = WordTheme(related(main, "theme"))
    val styles = WordStyles(related(main, "styles"))
    val colors = DrawingColors(theme, theme.font("minor"))
    val numbering = WordNumbering(related(main, "numbering"))
    val notes = WordNotes(this, related(main, "footnotes"), pack.related(main, "footnotes"), related(main, "endnotes"), pack.related(main, "endnotes"))
    val fields = WordFields()

    val blocks = BlockReader(this)
    val paragraphs = ParagraphReader(this)
    val tables = TableReader(this)
    val drawings = DrawingReader(this)
    val vml = VmlReader(this)

    val warnings = LinkedHashSet<String>()

    /** La parte del pacchetto che si sta leggendo: i suoi collegamenti valgono solo per lei. */
    var part = main
        private set

    /** Dove cade quello che si sta leggendo, per mettere al loro posto immagini e forme. */
    var area = Area(DocumentPage())

    /** I segnalibri trovati fra un paragrafo e l'altro: vanno al prossimo. */
    val bookmarks = ArrayList<String>()

    /** Quante caselle di testo ci sono attorno a quello che si sta leggendo. */
    var shapeDepth = 0

    private var count = 0
    var limitReached = false
        private set

    private val css = HashMap<RunFormat, String>()

    fun warn(message: String) {
        warnings += message
    }

    fun xml(part: String): XmlNode? = pack.xml(part)

    fun relationship(id: String?): Relationship? = id?.let { pack.relationship(part, it) }

    /** L'indirizzo di un'immagine collegata; null se manca, è fuori dal file o non si può mostrare. */
    fun image(id: String?): String? = relationship(id)?.takeIf { !it.external }?.let { images.address(it.target) }

    /** I grafici già disegnati: il nome con cui la pagina li chiede e il loro SVG. */
    val charts = LinkedHashMap<String, String>()

    /** Disegna un grafico e ne dà l'indirizzo; null se non si riesce. */
    fun chart(id: String?, width: Double, height: Double): String? {
        if (charts.size >= MAX_CHARTS) return null
        val part = relationship(id)?.takeIf { !it.external }?.target ?: return null
        val name = "chart-${charts.size + 1}.svg"
        charts[name] = Charts.svg(xml(part) ?: return null, width, height, colors) ?: return null
        return "res/$name"
    }

    /** Lo stile di un formato: pochi formati si ripetono in tutto il documento. */
    fun css(format: RunFormat): String = css.getOrPut(format) { format.css() }

    /** Legge un'altra parte, con campi suoi. */
    fun <T> inPart(name: String, area: Area, read: () -> T): T {
        val (oldPart, oldArea) = part to this.area
        part = name
        this.area = area
        try {
            return fields.isolated(read)
        } finally {
            part = oldPart
            this.area = oldArea
        }
    }

    fun <T> inArea(area: Area, read: () -> T): T {
        val old = this.area
        this.area = area
        try {
            return read()
        } finally {
            this.area = old
        }
    }

    /** Conta un paragrafo o una tabella; falso quando sono troppi. */
    fun countBlock(): Boolean {
        if (count >= maxBlocks) {
            if (!limitReached) warn(tr(R.string.office_document_too_long, Formats.number(maxBlocks.toLong())))
            limitReached = true
        }
        count++
        return !limitReached
    }

    private fun related(main: String, type: String) = pack.related(main, type)?.let(pack::xml)

    private companion object {
        const val MAX_CHARTS = 200
    }
}
