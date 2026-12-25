package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import org.junit.Assert.assertEquals
import java.io.File

/** PDF inventati: ogni pagina ha scritto [label] e il suo numero. I pezzi si fanno a mano, perché sul PC i caratteri di pdfbox non ci sono. */
class SamplePdf(val label: String, count: Int) {
    val pdf = PDDocument()
    private val drawn = HashMap<Int, String>()
    private val font = dict("Type" to name("Font"), "Subtype" to name("Type1"), "BaseFont" to name("Helvetica"))

    init {
        for (i in 1..count) pdf.addPage(PDPage(PDRectangle.A4).apply {
            cosObject.setItem("Resources", dict("Font" to dict("F1" to font)) as COSBase)
        })
        for (i in 1..count) write(i - 1, "BT /F1 12 Tf 50 700 Td ($label$i) Tj ET")
    }

    fun write(page: Int, text: String) {
        val all = drawn[page].orEmpty() + text + "\n"
        drawn[page] = all
        pdf.getPage(page).cosObject.setItem(COSName.CONTENTS, stream(all.toByteArray()) as COSBase)
    }

    fun stream(data: ByteArray, filter: COSName? = COSName.FLATE_DECODE, vararg entries: Pair<String, COSBase>): COSStream = pdf.document.createCOSStream().apply {
        (if (filter == null) createRawOutputStream() else createOutputStream(filter)).use { it.write(data) }
        for ((k, v) in entries) setItem(k, v)
    }

    /** Mette un'immagine sulla pagina, larga e alta [points] settantaduesimi di pollice. */
    fun image(page: Int, id: String, image: COSStream, points: Int) {
        objects(page).setItem(id, image as COSBase)
        write(page, "q $points 0 0 $points 20 20 cm /$id Do Q")
    }

    fun objects(page: Int): COSDictionary = pdf.getPage(page).cosObject.dictionary(COSName.RESOURCES)!!.let { r -> r.dictionary(COSName.XOBJECT) ?: COSDictionary().also { r.setItem(COSName.XOBJECT, it as COSBase) } }

    fun annotation(page: Int, note: COSDictionary) {
        val p = pdf.getPage(page).cosObject
        note.setItem("P", p as COSBase)
        (p.array(COSName.ANNOTS) ?: COSArray().also { p.setItem(COSName.ANNOTS, it as COSBase) }).add(note as COSBase)
    }

    /** Un collegamento alla destinazione di nome [target]. */
    fun link(page: Int, target: String) = annotation(page, dict("Subtype" to name("Link"), "Rect" to numbers(0, 0, 10, 10), "A" to dict("S" to name("GoTo"), "D" to COSString(target))))

    fun destination(target: String, page: Int) {
        val catalog = pdf.documentCatalog.cosObject
        val all = catalog.dictionary(COSName.DESTS) ?: COSDictionary().also { catalog.setItem(COSName.DESTS, it as COSBase) }
        all.setItem(target, fit(page) as COSBase)
    }

    private fun fit(page: Int) = COSArray().apply {
        add(pdf.getPage(page).cosObject as COSBase)
        add(name("Fit") as COSBase)
    }

    fun bookmark(title: String, page: Int) {
        val outline = pdf.documentCatalog.documentOutline ?: PDDocumentOutline().also { pdf.documentCatalog.documentOutline = it }
        outline.addLast(PDOutlineItem().apply {
            this.title = title
            cosObject.setItem(COSName.DEST, fit(page) as COSBase)
        })
    }

    /** Un campo di testo con un riquadro su ognuna delle [pages]. */
    fun field(name: String, value: String, vararg pages: Int) {
        val catalog = pdf.documentCatalog.cosObject
        val form = catalog.dictionary(COSName.ACRO_FORM) ?: dict("Fields" to COSArray(), "DA" to COSString("/Helv 9 Tf 0 g"), "DR" to dict("Font" to dict("Helv" to font))).also { catalog.setItem(COSName.ACRO_FORM, it as COSBase) }
        val field = dict("FT" to name("Tx"), "T" to COSString(name), "V" to COSString(value), "Kids" to COSArray())
        for (p in pages) {
            val widget = dict("Subtype" to name("Widget"), "Rect" to numbers(0, 0, 50, 10), "Parent" to field)
            field.array(COSName.KIDS)!!.add(widget as COSBase)
            annotation(p, widget)
        }
        form.array(COSName.FIELDS)!!.add(field as COSBase)
    }

    fun save(folder: File, name: String = "$label.pdf"): File = File(folder, name).also {
        pdf.save(it)
        pdf.close()
    }

    companion object {
        fun name(x: String): COSName = COSName.getPDFName(x)
        fun dict(vararg entries: Pair<String, COSBase>) = COSDictionary().apply { for ((k, v) in entries) setItem(k, v) }
        fun numbers(vararg x: Int) = COSArray().apply { x.forEach { add(COSInteger.get(it.toLong()) as COSBase) } }

        /** Quello che è scritto sulle pagine, una stringa per pagina. */
        fun texts(pdf: PDDocument) = pdf.pages.map { p -> Regex("""\((\w+)\) Tj""").findAll(p.contents.use { it.readBytes() }.decodeToString()).joinToString(" ") { it.groupValues[1] } }

        /** Sfumature con un po' di rumore, come una foto: [channels] byte per punto. */
        fun photo(width: Int, height: Int, channels: Int): ByteArray {
            val random = java.util.Random(7)
            return ByteArray(width * height * channels) { i ->
                val at = i / channels
                (at % width * 200 / width + at / width * 40 / height + i % channels * 5 + random.nextInt(8)).toByte()
            }
        }

        /** L'inizio vero di un JPEG, con le sue misure, e poi [size] byte a caso: che cosa si vede lo sa solo Android. */
        fun jpeg(width: Int, height: Int, channels: Int = 3, size: Int = width * height): ByteArray {
            fun two(x: Int) = byteArrayOf((x shr 8).toByte(), x.toByte())
            val frame = byteArrayOf(8) + two(height) + two(width) + channels.toByte() + ByteArray(channels * 3)
            return two(0xffd8) + two(0xffc0) + two(frame.size + 2) + frame + two(0xffda) + ByteArray(size).also { java.util.Random(3).nextBytes(it) } + two(0xffd9)
        }
    }
}

/** Fa JPEG finti, grandi quanto dice la qualità, e tiene i punti ricevuti. */
class FakeImages : ImageCodec {
    val received = ArrayList<IntArray>()

    override fun redo(jpeg: ByteArray, width: Int, height: Int, quality: Int) = SamplePdf.jpeg(width, height, 3, width * height * quality / 400)

    override fun encode(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray {
        assertEquals(width * height, pixels.size)
        received += pixels
        return redo(ByteArray(0), width, height, quality)
    }
}
