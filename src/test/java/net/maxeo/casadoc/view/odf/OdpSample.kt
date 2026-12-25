package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.powerpoint.model.Slide
import net.maxeo.casadoc.view.powerpoint.model.SlideElement
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Costruisce piccoli odp inventati: una pagina mastro «Base» e le slide richieste, ognuna col contenuto della sua `draw:page`. */
class OdpSample(private vararg val slides: String) {
    /** Stili automatici delle slide e del mastro, stili con un nome, forme del mastro. */
    var styles = ""
    var masterStyles = ""
    var common = ""
    var master = ""
    var pageAttributes = ""
    var declarations = ""
    val parts = LinkedHashMap<String, ByteArray>()

    private fun body() = "<office:body><office:presentation>$declarations${slides.withIndex().joinToString("") { (i, s) -> "<draw:page draw:name=\"Pagina ${i + 1}\" draw:master-page-name=\"Base\" $pageAttributes>$s</draw:page>" }}</office:presentation></office:body>"

    private fun shared() = "<office:styles>$common</office:styles><office:automatic-styles>" +
        "<style:page-layout style:name=\"PM1\"><style:page-layout-properties fo:page-width=\"960px\" fo:page-height=\"720px\"/></style:page-layout>$masterStyles"

    private val masters get() = "<office:master-styles><style:master-page style:name=\"Base\" style:page-layout-name=\"PM1\" draw:style-name=\"dpM\">$master</style:master-page></office:master-styles>"

    fun write(file: File): File {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
            }
            put("mimetype", "application/vnd.oasis.opendocument.presentation".toByteArray())
            put("styles.xml", "<office:document-styles $NS>${shared()}</office:automatic-styles>$masters</office:document-styles>".toByteArray())
            put("content.xml", "<office:document-content $NS><office:automatic-styles>$styles</office:automatic-styles>${body()}</office:document-content>".toByteArray())
            parts.forEach(::put)
        }
        return file
    }

    fun flat(file: File): File = file.apply { writeText("<?xml version=\"1.0\"?><office:document $NS>${shared()}$styles</office:automatic-styles>$masters${body()}</office:document>") }

    internal fun <T> use(flat: Boolean = false, read: (OdpPresentation) -> T): T {
        val file = File.createTempFile("prova", if (flat) ".fodp" else ".odp")
        try {
            return OdpPresentation(OdpFile.open(if (flat) flat(file) else write(file))).use(read)
        } finally {
            file.delete()
        }
    }

    fun slide(index: Int = 0): Slide = use { it.slide(index) }

    inline fun <reified T : SlideElement> only(): T = slide().elements.single() as T

    companion object {
        val NS = listOf("office", "style", "text", "table", "presentation", "chart", "script").joinToString(" ") { "xmlns:$it=\"urn:oasis:names:tc:opendocument:xmlns:$it:1.0\"" } +
            " xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\"" +
            " xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""

        fun style(family: String, name: String, properties: String, parent: String? = null) =
            "<style:style style:family=\"$family\" style:name=\"$name\"${parent?.let { " style:parent-style-name=\"$it\"" }.orEmpty()}>$properties</style:style>"

        fun place(x: Number, y: Number, width: Number, height: Number) = "svg:x=\"${x}px\" svg:y=\"${y}px\" svg:width=\"${width}px\" svg:height=\"${height}px\""

        fun box(place: String, text: String, attributes: String = "") = "<draw:frame $attributes $place><draw:text-box>$text</draw:text-box></draw:frame>"

        fun custom(place: String, path: String, equations: String = "", attributes: String = "", style: String = "gr1") =
            "<draw:custom-shape draw:style-name=\"$style\" $place><draw:enhanced-geometry svg:viewBox=\"0 0 21600 21600\" $attributes draw:enhanced-path=\"$path\">$equations</draw:enhanced-geometry></draw:custom-shape>"

        /** Rosso pieno col bordo blu. */
        val PAINTED = style("graphic", "gr1", "<style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#ff0000\" draw:stroke=\"solid\" svg:stroke-width=\"2px\" svg:stroke-color=\"#0000ff\"/>")
    }
}
