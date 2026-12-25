package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.powerpoint.model.Slide
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Costruisce piccoli pptx inventati: un master col tema e gli stili, un layout e le slide richieste. Le misure sono in pixel. */
class PptxSample(private vararg val slides: String) {
    var layout = ""
    var master = ""
    var slideAttributes = ""
    var background = ""

    /** Altre voci del pacchetto. */
    val parts = LinkedHashMap<String, ByteArray>()

    /** Collegamenti in più di ogni slide: id, tipo, indirizzo; quelli con «://» sono esterni. */
    val relations = ArrayList<Triple<String, String, String>>()

    fun write(file: File): File {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
            }
            fun put(name: String, xml: String) = put(name, xml.toByteArray())
            fun tree(shapes: String) = "<p:cSld>$background<p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree></p:cSld>"
            put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>")
            put("_rels/.rels", relations(Triple("rId1", "officeDocument", "ppt/presentation.xml")))
            put("ppt/presentation.xml", "<p:presentation $NS><p:sldIdLst>${slides.indices.joinToString("") { "<p:sldId id=\"${256 + it}\" r:id=\"rIdS${it + 1}\"/>" }}</p:sldIdLst>" +
                "<p:sldSz cx=\"9144000\" cy=\"6858000\"/><p:defaultTextStyle><a:lvl1pPr><a:defRPr sz=\"1800\"/></a:lvl1pPr></p:defaultTextStyle></p:presentation>")
            put("ppt/_rels/presentation.xml.rels", relations(*slides.indices.map { Triple("rIdS${it + 1}", "slide", "slides/slide${it + 1}.xml") }.toTypedArray()))
            put("ppt/slideMasters/slideMaster1.xml", "<p:sldMaster $NS>${tree(master).replace(background, "")}<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" hlink=\"hlink\"/><p:txStyles>$STYLES</p:txStyles></p:sldMaster>")
            put("ppt/slideMasters/_rels/slideMaster1.xml.rels", relations(Triple("rId1", "theme", "../theme/theme1.xml")))
            put("ppt/theme/theme1.xml", THEME)
            put("ppt/slideLayouts/slideLayout1.xml", "<p:sldLayout $NS>${tree(layout).replace(background, "")}</p:sldLayout>")
            put("ppt/slideLayouts/_rels/slideLayout1.xml.rels", relations(Triple("rId1", "slideMaster", "../slideMasters/slideMaster1.xml")))
            slides.forEachIndexed { i, s ->
                put("ppt/slides/slide${i + 1}.xml", if (s.startsWith("<")) "<p:sld $NS$slideAttributes>${tree(s)}</p:sld>" else s)
                put("ppt/slides/_rels/slide${i + 1}.xml.rels", relations(Triple("rIdL", "slideLayout", "../slideLayouts/slideLayout1.xml"), *relations.toTypedArray()))
            }
            parts.forEach(::put)
        }
        return file
    }

    internal fun <T> use(read: (PptxPresentation) -> T): T {
        val file = File.createTempFile("prova", ".pptx")
        try {
            return PptxPresentation(OfficePackage.open(write(file))).use(read)
        } finally {
            file.delete()
        }
    }

    fun slide(index: Int = 0): Slide = use { it.slide(index) }

    /** L'unico elemento della prima slide. */
    inline fun <reified T : SlideElement> only(): T = slide().elements.single() as T

    companion object {
        const val NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""

        private const val STYLES = "<p:titleStyle><a:lvl1pPr algn=\"l\"><a:defRPr sz=\"4400\" b=\"1\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill></a:defRPr></a:lvl1pPr></p:titleStyle>" +
            "<p:bodyStyle><a:lvl1pPr marL=\"342900\" indent=\"-342900\"><a:buChar char=\"&#8226;\"/><a:defRPr sz=\"2800\"/></a:lvl1pPr>" +
            "<a:lvl2pPr marL=\"742950\" indent=\"-285750\"><a:buChar char=\"-\"/><a:defRPr sz=\"2400\"/></a:lvl2pPr></p:bodyStyle><p:otherStyle/>"

        private val COLORS = mapOf("dk1" to "000000", "lt1" to "FFFFFF", "dk2" to "1F2937", "lt2" to "E7E6E6", "accent1" to "FF0000", "accent2" to "00FF00", "accent3" to "0000FF", "accent4" to "FFFF00", "accent5" to "FF00FF", "accent6" to "00FFFF", "hlink" to "0563C1")

        val THEME = "<a:theme $NS><a:themeElements><a:clrScheme name=\"x\">${COLORS.entries.joinToString("") { (n, c) -> "<a:$n><a:srgbClr val=\"$c\"/></a:$n>" }}</a:clrScheme>" +
            "<a:fontScheme name=\"x\"><a:majorFont><a:latin typeface=\"Georgia\"/></a:majorFont><a:minorFont><a:latin typeface=\"Verdana\"/></a:minorFont></a:fontScheme></a:themeElements></a:theme>"

        /** Un PNG di un pixel. */
        val PNG: ByteArray = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")

        fun emu(px: Number) = Math.round(px.toDouble() * 9525)

        fun relations(vararg all: Triple<String, String, String>) = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" + all.joinToString("") { (id, type, target) ->
            "<Relationship Id=\"$id\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/$type\" Target=\"$target\"${if ("://" in target || target.startsWith("javascript:")) " TargetMode=\"External\"" else ""}/>"
        } + "</Relationships>"

        fun place(x: Number, y: Number, width: Number, height: Number, attributes: String = "") =
            "<a:xfrm$attributes><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(width)}\" cy=\"${emu(height)}\"/></a:xfrm>"

        fun paragraph(text: String, properties: String = "", run: String = "") = "<a:p>$properties<a:r>$run<a:t>$text</a:t></a:r></a:p>"

        /** Una forma; [properties] segue la posizione dentro `spPr`, [text] sono i paragrafi, [name] il contenuto di `cNvPr`. */
        fun shape(place: String, text: String = "", properties: String = "<a:prstGeom prst=\"rect\"/>", name: String = "", style: String = "") =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"s\">$name</p:cNvPr><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>$place$properties</p:spPr>$style" +
                (if (text.isEmpty()) "" else "<p:txBody><a:bodyPr/><a:lstStyle/>$text</p:txBody>") + "</p:sp>"

        fun placeholder(type: String, index: String? = null, text: String = "", place: String = "") =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"ph\"/><p:cNvSpPr/><p:nvPr><p:ph type=\"$type\"${index?.let { " idx=\"$it\"" }.orEmpty()}/></p:nvPr></p:nvSpPr><p:spPr>$place</p:spPr>" +
                (if (text.isEmpty()) "" else "<p:txBody><a:bodyPr/><a:lstStyle/>$text</p:txBody>") + "</p:sp>"

        /** Un gruppo messo in [place], coi figli nelle coordinate che partono da ([childX], [childY]). */
        fun group(place: String, childX: Number, childY: Number, childWidth: Number, childHeight: Number, children: String, fill: String = "") =
            "<p:grpSp><p:nvGrpSpPr><p:cNvPr id=\"5\" name=\"g\"/></p:nvGrpSpPr><p:grpSpPr>" +
                place.replace("</a:xfrm>", "<a:chOff x=\"${emu(childX)}\" y=\"${emu(childY)}\"/><a:chExt cx=\"${emu(childWidth)}\" cy=\"${emu(childHeight)}\"/></a:xfrm>") + "$fill</p:grpSpPr>$children</p:grpSp>"

        fun picture(place: String, crop: String = "", properties: String = "", id: String = "rIdImg") =
            "<p:pic><p:nvPicPr><p:cNvPr id=\"6\" name=\"i\" descr=\"Logo\"/><p:cNvPicPr/><p:nvPr>$properties</p:nvPr></p:nvPicPr><p:blipFill><a:blip r:embed=\"$id\"/>$crop</p:blipFill><p:spPr>$place</p:spPr></p:pic>"

        fun frame(kind: String, content: String, place: String = place(100, 100, 200, 50)) =
            "<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"7\" name=\"f\"/><p:nvPr/></p:nvGraphicFramePr>${place.replace("a:xfrm", "p:xfrm")}<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/$kind\">$content</a:graphicData></a:graphic></p:graphicFrame>"

        fun fill(hex: String) = "<a:solidFill><a:srgbClr val=\"$hex\"/></a:solidFill>"

        fun geometry(name: String) = "<a:prstGeom prst=\"$name\"/>"
    }
}
