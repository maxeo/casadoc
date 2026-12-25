package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.powerpoint.SlideLimits
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.Presentation
import net.maxeo.casadoc.view.powerpoint.model.Slide

/** Una presentazione OpenDocument. All'apertura si leggono stili, pagine mastro e titoli; le slide si rileggono a gruppi quando servono. */
internal class OdpPresentation(private val file: OdpFile) : Presentation {
    private val contentStyles: OdpStyles
    private val masterStyles: OdpStyles
    private val declarations: OdpNames
    private val firstMaster: XmlNode?
    private val pages: List<OdpPage>
    private var group = IntRange.EMPTY
    private var built: Map<Int, XmlNode> = emptyMap()

    override val width: Double
    override val height: Double
    override val titles: List<String>
    override val warnings: List<String>

    init {
        val content = OdpContent().apply { read(file.content()) }
        val shared = file.styles()?.let { OdpContent().apply { read(it) } } ?: content
        contentStyles = OdpStyles(shared.common, content.automatic)
        masterStyles = OdpStyles(shared.common, shared.automatic)
        declarations = content.declarations
        firstMaster = shared.firstMaster
        if (content.pages.isEmpty()) throw UnreadableException(tr(R.string.office_presentation_empty))
        warnings = SlideLimits.tooMany(content.pages.size)
        pages = content.pages.take(SlideLimits.MAX_SLIDES)
        titles = pages.map { it.title }
        val paper = masterStyles.find("page-layout", firstMaster?.get("page-layout-name"))?.child("page-layout-properties")
        width = OdfUnits.px(paper?.get("page-width"))?.takeIf { it >= 1 } ?: 1058.0
        height = OdfUnits.px(paper?.get("page-height"))?.takeIf { it >= 1 } ?: 794.0
    }

    override fun slide(index: Int): Slide {
        val page = page(index)
        val master = masterStyles.find("master-page", page["master-page-name"]) ?: firstMaster
        val look = contentStyles.chain("drawing-page", page["style-name"])
        val masterLook = masterStyles.chain("drawing-page", master?.get("style-name"))
        fun shown(attribute: String) = look.property(PAGE, attribute)
        val context = OdpContext(file, index, width, height, page, declarations, ::target)

        val onContent = OdpShapes(context, contentStyles)
        val onMaster = OdpShapes(context, masterStyles)
        val elements = buildList {
            if (master != null && shown("background-objects-visible") != "false") addAll(onMaster.master(master) { kind -> shown("display-$kind") == "true" })
            addAll(onContent.read(page))
        }
        // l'ultima strada è di LibreOffice: lo sfondo del mastro sta in uno stile che si chiama come lui
        val named = master?.get("name")?.let { masterStyles.chain("presentation", "$it-background") }.orEmpty()
        val background = OdpFills.fill(look, PAGE, contentStyles, file)
            ?: (if (shown("background-visible") == "false") null else OdpFills.fill(masterLook, PAGE, masterStyles, file) ?: OdpFills.fill(named, "graphic-properties", masterStyles, file))
        return Slide(background ?: "#ffffff", elements, notes(page), context.warnings.toList())
    }

    override fun resource(name: String) = file.resource(name)

    override fun close() = file.close()

    private fun page(index: Int): XmlNode {
        if (index !in group) {
            group = index - index % GROUP until index - index % GROUP + GROUP
            built = emptyMap()
            built = OdpContent(group).apply { read(file.content()) }.built
        }
        return built[index] ?: throw UnreadableException(tr(R.string.office_slide_missing))
    }

    private fun notes(page: XmlNode): String = page.child("notes")?.children.orEmpty().filter { it["class"] == "notes" && it["placeholder"] != "true" }
        .joinToString("\n") { frame -> frame.descendants().filter { it.name == "p" }.joinToString("\n", transform = OdpText::plain) }.trim()

    /** Dove porta un collegamento: `#nome` è una slide, chiamata col suo nome o col suo codice. */
    private fun target(href: String): Link? {
        if (!href.startsWith("#")) return Link.Web(href)
        val name = href.drop(1)
        val index = pages.indexOfFirst { it.name == name || it.id == name }
        val found = if (index >= 0) index else NUMBERED.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: -1
        return if (found in pages.indices) Link.ToSlide(found) else null
    }

    private companion object {
        const val PAGE = "drawing-page-properties"

        /** Quante slide si tengono insieme: per ognuna si dovrebbe rileggere il file dall'inizio. */
        const val GROUP = 10

        /** Le slide senza un nome si richiamano così. */
        val NUMBERED = Regex("(?:page|Slide|Diapositiva) ?(\\d{1,5})")
    }
}

/** Quello che serve mentre si costruisce una slide: il file, i collegamenti, i testi richiamati per nome e i limiti. */
internal class OdpContext(
    val file: OdpFile,
    val index: Int,
    val width: Double,
    val height: Double,
    private val page: XmlNode,
    private val declarations: OdpNames,
    val target: (String) -> Link?,
) : SlideLimits() {
    /** Il testo di un campo del mastro (`footer`, `header`, `date-time`), che ogni slide può avere diverso. */
    fun declared(field: String): String {
        val name = page["use-$field-name"] ?: return ""
        val declaration = declarations.styles["$field-decl" to name] ?: return ""
        return if (field == "date-time" && declaration["source"] == "current-date") Formats.numericDate(java.time.LocalDate.now()) else declaration.text
    }
}
