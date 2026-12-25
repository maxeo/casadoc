package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Presentation
import net.maxeo.casadoc.view.powerpoint.model.Slide
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Una presentazione pptx. All'apertura si leggono solo misure e titoli; di ogni slide si tiene il disegno solo mentre lo si costruisce,
 * mentre layout, master e temi, che servono a tante slide, restano nel pacchetto.
 */
internal class PptxPresentation(private val pack: OfficePackage) : Presentation {
    private val main = pack.related("", "officeDocument") ?: "ppt/presentation.xml"
    private val root: XmlNode = pack.xml(main)?.takeIf { it.name == "presentation" } ?: throw UnreadableException(tr(R.string.office_not_powerpoint))
    private val images = PackageImages(pack)
    private val slides: List<String>

    override val width = root.child("sldSz").px("cx")?.takeIf { it >= 1 } ?: 960.0
    override val height = root.child("sldSz").px("cy")?.takeIf { it >= 1 } ?: 720.0
    override val warnings: List<String>
    override val titles: List<String>

    init {
        val all = root.child("sldIdLst")?.children("sldId").orEmpty().mapNotNull { id -> pack.relationship(main, id["r:id"])?.takeIf { it.type == "slide" && !it.external && pack.has(it.target) }?.target }
        if (all.isEmpty()) throw UnreadableException(tr(R.string.office_presentation_empty))
        slides = all.take(SlideLimits.MAX_SLIDES)
        warnings = SlideLimits.tooMany(all.size)
        titles = slides.map(::title)
    }

    override fun slide(index: Int): Slide {
        val part = slides[index]
        val slide = pack.open(part)?.use(Xml::parse) ?: throw UnreadableException(tr(R.string.office_slide_missing))
        val layoutPart = pack.related(part, "slideLayout")
        val masterPart = layoutPart?.let { pack.related(it, "slideMaster") }
        val layout = layoutPart?.let(pack::xml)
        val master = masterPart?.let(pack::xml)
        val theme = masterPart?.let { pack.related(it, "theme") }?.let(pack::xml)?.child("themeElements")
        fun themeFont(name: String) = theme?.path("fontScheme", name, "latin")?.get("typeface")?.takeIf { it.isNotBlank() }
        val context = SlideContext(
            pack,
            images,
            SlideColors(theme?.child("clrScheme"), slide.path("clrMapOvr", "overrideClrMapping") ?: master?.child("clrMap")),
            themeFont("majorFont"),
            themeFont("minorFont"),
            root.child("defaultTextStyle"),
            master?.child("txStyles"),
            pack.related(main, "tableStyles")?.let(pack::xml),
            slides,
            index,
        )
        fun tree(n: XmlNode?) = n?.path("cSld", "spTree")
        val shapes = ShapeReader(context, Placeholders(tree(layout)), Placeholders(tree(master)))
        // la slide può nascondere le forme di layout e master, il layout quelle del master
        val showLayout = layout != null && slide.bool("showMasterSp") != false
        val showMaster = showLayout && master != null && layout?.bool("showMasterSp") != false
        val elements = buildList {
            if (showMaster) addAll(shapes.read(tree(master), masterPart!!, false))
            if (showLayout) addAll(shapes.read(tree(layout), layoutPart!!, false))
            addAll(shapes.read(tree(slide), part, true))
        }
        val background = listOf(slide to part, layout to layoutPart, master to masterPart).firstNotNullOfOrNull { (n, owner) -> background(n, owner.orEmpty(), context) }
        return Slide(background ?: WHITE, elements, notes(part), context.warnings.toList())
    }

    override fun resource(name: String): PageResource? = images.resource(name)

    override fun close() = pack.close()

    private fun background(part: XmlNode?, owner: String, context: SlideContext): String? {
        val bg = part?.path("cSld", "bg") ?: return null
        val own = bg.child("bgPr") ?: return context.colors.first(bg.child("bgRef"))
        return Fills.fill(own, context, owner)?.let { if (it == Fills.NONE) WHITE else it }
    }

    // le note stanno nel segnaposto di testo di una pagina a parte; quelle rovinate non tolgono la slide
    private fun notes(slide: String): String = try {
        val page = pack.related(slide, "notesSlide")?.let { pack.open(it) }?.use(Xml::parse)
        val body = page?.path("cSld", "spTree").shapes().firstOrNull { it.name == "sp" && Placeholder.of(it)?.family == "body" }?.child("txBody")
        body?.children("p").orEmpty().joinToString("\n") { p -> p.children.joinToString("") { if (it.name == "br") "\n" else it.child("t")?.text.orEmpty() } }.trim()
    } catch (e: UnreadableException) {
        ""
    }

    private fun title(slide: String): String = try {
        val finder = TitleFinder()
        pack.open(slide)?.use { Xml.read(it, finder) }
        SlideLimits.title(finder.title)
    } catch (e: UnreadableException) {
        ""
    }

    /** Cerca il testo del titolo scorrendo la slide, senza costruirne l'albero: all'apertura si fa per tutte. */
    private class TitleFinder : DefaultHandler() {
        var title = ""
        private var isTitle = false
        private var inText = false
        private val text = StringBuilder()

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            when (localName) {
                "sp" -> {
                    isTitle = false
                    text.clear()
                }
                "ph" -> isTitle = a.getValue("type").let { it == "title" || it == "ctrTitle" }
                "p", "br" -> text.append(' ')
                "t" -> inText = isTitle && title.isEmpty()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) text.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            if (localName == "t") inText = false
            if (localName == "sp" && isTitle && title.isBlank()) title = text.toString()
            if (localName == "sp") isTitle = false
        }
    }

    private companion object {
        const val WHITE = "#ffffff"
    }
}
