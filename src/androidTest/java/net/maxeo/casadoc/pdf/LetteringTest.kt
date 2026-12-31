package net.maxeo.casadoc.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Il testo che Helvetica non ha resta testo. Come si vede lo guarda [LetteringDeviceTest]; sul PC i caratteri di pdfbox-android non partono. */
class LetteringTest {
    @get:Rule val temp = TemporaryFolder()

    @Before fun start() = PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun blank(fields: PDAcroForm.(PDPage) -> Unit = {}) = File(temp.root, "vuoto.pdf").also { file ->
        PDDocument().use { pdf ->
            val page = PDPage(PDRectangle.A4)
            pdf.addPage(page)
            val form = PDAcroForm(pdf)
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            form.fields(page)
            if (form.fields.isNotEmpty()) pdf.documentCatalog.acroForm = form
            pdf.save(file)
        }
    }

    private fun PDAcroForm.text(page: PDPage, name: String, value: String?, width: Float = 200f, height: Float = 24f, y: Float = 700f, change: PDTextField.() -> Unit = {}) {
        val field = PDTextField(this)
        field.partialName = name
        field.defaultAppearance = "/Helv 12 Tf 0 0 1 rg"
        field.widgets[0].apply {
            rectangle = PDRectangle(50f, y, width, height)
            this.page = page
            page.annotations = page.annotations + this
        }
        // come i moduli fatti altrove: il valore c'è, il disegno no
        if (value != null) field.cosObject.setString(COSName.V, value)
        field.change()
        fields = fields + field
    }

    private fun text(file: File) = PDDocument.load(file).use { PDFTextStripper().getText(it).lines().joinToString("\n") { l -> l.trim() }.trim() }

    @Test fun mixedTextStaysText() {
        val target = File(temp.root, "a.pdf")
        val words = "Nota 2026: 日本語の meeting です"
        PdfEditing.edit(blank(), target, listOf(Leaf(0)), listOf(Mark(1, 0, 0.1f, 0.1f, 0.8f, 0.05f, Content.Text(words, TextShape.measure(words)))), temp.root)
        assertEquals(words, text(target))
        assertNull(TextShape.unwritable(words))
        assertEquals("😀", TextShape.unwritable("日本 😀"))
        // una lettera accentata scritta in due pezzi è quella di sempre
        assertNull(TextShape.unwritable("perche\u0301"))
    }

    /** In un PDF con password anche i caratteri nuovi finiscono cifrati, e si rileggono. */
    @Test fun protectedPdfKeepsTheText() {
        val source = File(temp.root, "p.pdf")
        PDDocument.load(blank()).use { pdf ->
            pdf.protect(StandardProtectionPolicy("capo", "casa", AccessPermission()).apply { encryptionKeyLength = 128 })
            pdf.save(source)
        }
        val target = File(temp.root, "a.pdf")
        val words = "東京 会议 회의"
        PdfEditing.edit(source, target, listOf(Leaf(0)), listOf(Mark(1, 0, 0.1f, 0.1f, 0.8f, 0.05f, Content.Text(words, TextShape.measure(words)))), temp.root, "capo")
        PDDocument.load(target, "casa").use { assertEquals(words, PDFTextStripper().getText(it).trim()) }
    }

    /** Oltre 255 segni diversi serve un secondo carattere. */
    @Test fun manyDifferentLetters() {
        val lines = (0 until 600).map { (0x4E00 + it).toChar() }.chunked(30).map { it.joinToString("") }
        val target = File(temp.root, "a.pdf")
        val all = lines.joinToString("\n")
        PdfEditing.edit(blank(), target, listOf(Leaf(0)), listOf(Mark(1, 0, 0.05f, 0.05f, 0.9f, 0.6f, Content.Text(all, TextShape.measure(all)))), temp.root)
        assertEquals(all.replace("\n", ""), text(target).replace("\n", ""))
        PDDocument.load(target).use { pdf -> assertEquals(3, pdf.getPage(0).resources.fontNames.count()) }
    }

    @Test fun formsShowWhatIsWritten() {
        val source = blank { page ->
            text(page, "old", "山田太郎")
            text(page, "new", null, y = 600f)
            text(page, "narrow", null, width = 40f, y = 500f)
            text(page, "tall", null, width = 120f, height = 60f, y = 400f) { isMultiline = true }
            text(page, "cells", null, y = 300f) {
                maxLen = 8
                isComb = true
            }
        }
        // il valore che c'era si vede anche sullo schermo
        val shown = PdfForm.read(source, temp.root)!!
        assertEquals("山田太郎", text(shown.shown!!.file!!))
        val target = File(temp.root, "b.pdf")
        val long = "東京都千代田区丸の内一丁目、とても長い住所です。建物の名前と部屋の番号。"
        val values = mapOf("new" to "Rossi 花子", "narrow" to "東京都千代田区丸の内", "tall" to long, "cells" to "山田1234")
        PdfForm.fill(source, target, values, emptyMap(), temp.root)
        val read = text(PdfForm.read(target, temp.root)!!.shown!!.file!!).replace(Regex("\\s"), "")
        for (v in values.values + "山田太郎") assertTrue("$v in $read", v.replace(" ", "") in read)
        PDDocument.load(target).use { pdf ->
            val form = pdf.documentCatalog.acroForm
            for ((name, v) in values) assertEquals(v, form.getField(name).valueAsString)
        }
        // riscritto in latino, quello di prima non resta sotto
        val again = File(temp.root, "c.pdf")
        PdfForm.fill(target, again, mapOf("new" to "Bianchi"), emptyMap(), temp.root)
        text(PdfForm.read(again, temp.root)!!.shown!!.file!!).let {
            assertTrue(it, "Bianchi" in it)
            assertFalse(it, "花子" in it)
        }
    }

    /** Reso definitivo, quello che si è scritto è nella pagina e non c'è più niente da compilare; altrimenti resta un modulo. */
    @Test fun finalFormBecomesPage() {
        val source = blank { page ->
            text(page, "old", "Verdi")
            text(page, "new", null, y = 600f)
        }
        val values = mapOf("new" to "Rossi")
        val open = File(temp.root, "aperto.pdf")
        PdfForm.fill(source, open, values, emptyMap(), temp.root)
        assertNotNull(PdfForm.read(open, temp.root))
        val filled = File(temp.root, "finito.pdf")
        PdfForm.fill(source, filled, values, emptyMap(), temp.root, flat = true)
        // chi firma con «Modifica» dopo aver compilato
        val edited = File(temp.root, "modificato.pdf")
        PdfEditing.edit(open, edited, listOf(Leaf(0)), emptyList(), temp.root, flat = true)
        for (file in listOf(filled, edited)) {
            assertNull(PdfForm.read(file, temp.root))
            PDDocument.load(file).use { pdf ->
                assertNull(pdf.documentCatalog.acroForm)
                assertTrue(pdf.getPage(0).annotations.isEmpty())
            }
            text(file).let { assertTrue(it, "Rossi" in it && "Verdi" in it) }
        }
    }

    /** Un tratto da un angolo all'altro. */
    private fun ink() = listOf(listOf(Spot(100f, 100f), Spot(500f, 250f), Spot(900f, 400f))).let { Content.Ink(it, Signature.of(it, 10f)) }

    /** Se nella parte [area] della prima pagina c'è dell'inchiostro, come la disegna Android. */
    private fun inked(file: File, area: Area) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { pdf ->
            pdf.openPage(0).use { page ->
                val b = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                (area.left * 595).toInt().until((area.right * 595).toInt()).any { x -> (area.top * 842).toInt().until((area.bottom * 842).toInt()).any { y -> Color.red(b.getPixel(x, y)) < 100 } }
            }
        }
    }

    /** Se il modulo non ha il disegno della casella accesa, la spunta si vede lo stesso, da compilare o definitivo; spenta no. */
    @Test fun checkWithoutDrawingIsShown() {
        val source = blank { page ->
            fields = fields + PDCheckBox(this).apply {
                partialName = "si"
                widgets[0].rectangle = PDRectangle(50f, 500f, 40f, 40f)
                widgets[0].page = page
                page.annotations = page.annotations + widgets[0]
                fun empty() = PDFormXObject(PDDocument()).cosObject
                widgets[0].cosObject.setItem(COSName.AP, COSDictionary().apply { setItem(COSName.N, COSDictionary().apply { setItem(COSName.getPDFName("Yes"), empty()); setItem(COSName.getPDFName("Off"), empty()) }) })
                widgets[0].setAppearanceState("Off")
            }
        }
        val area = PdfForm.read(source, temp.root)!!.boxes.single().area
        val open = File(temp.root, "aperta.pdf")
        PdfForm.fill(source, open, mapOf("si" to "Yes"), emptyMap(), temp.root)
        assertTrue(inked(PdfForm.read(open, temp.root)!!.shown!!.file!!, area))
        val done = File(temp.root, "definitiva.pdf")
        PdfForm.fill(source, done, mapOf("si" to "Yes"), emptyMap(), temp.root, flat = true)
        assertTrue(inked(done, area))
        val off = File(temp.root, "spenta.pdf")
        PdfForm.fill(open, off, mapOf("si" to PdfForm.OFF), emptyMap(), temp.root, flat = true)
        assertFalse(inked(off, area))
    }

    /** In un modulo ancora da compilare la firma nel suo spazio si vede ovunque, e si rifà; reso definitivo resta e basta. */
    @Test fun signatureInFieldCanBeRedone() {
        val source = blank { page ->
            text(page, "nome", null)
            fields = fields + PDSignatureField(this).apply {
                partialName = "firma"
                widgets[0].rectangle = PDRectangle(50f, 500f, 200f, 60f)
                widgets[0].page = page
                page.annotations = page.annotations + widgets[0]
            }
        }
        fun space(file: File) = PdfForm.read(file, temp.root)!!.boxes.single { it.field.kind == FieldKind.SIGNATURE }
        val area = space(source).area
        assertNull(space(source).field.ink)
        var last = source
        for (turn in 1..2) {
            val signed = File(temp.root, "firmato$turn.pdf")
            PdfForm.fill(last, signed, mapOf("nome" to "Rossi$turn"), mapOf("firma" to ink()), temp.root)
            assertTrue(inked(signed, area))
            val again = space(signed)
            assertEquals(area, again.area)
            assertEquals(ink().raw, again.field.ink!!.raw)
            assertEquals(ink().signature!!.aspect, again.field.ink!!.signature!!.aspect, 0.01f)
            PDDocument.load(signed).use { assertEquals(1, KeptInk.read(it).size) }
            last = signed
        }
        val done = File(temp.root, "definitivo.pdf")
        PdfForm.fill(last, done, emptyMap(), emptyMap(), temp.root, flat = true)
        assertTrue(inked(done, area))
        assertNull(PdfForm.read(done, temp.root))
        PDDocument.load(done).use { assertTrue(KeptInk.read(it).isEmpty()) }
    }

    /** Anche quella messa a mano con «Modifica»: spostata non lascia niente dov'era, e si può togliere. */
    @Test fun signatureByHandCanBeMovedAndRemoved() {
        val source = blank { page -> text(page, "nome", "Verdi") }
        val here = Area(0.1f, 0.5f, 0.5f, 0.62f)
        val there = Area(0.5f, 0.75f, 0.9f, 0.87f)
        val first = File(temp.root, "messa.pdf")
        PdfEditing.edit(source, first, listOf(Leaf(0)), listOf(Mark(1, 0, here.left, here.top, 0.4f, 0.12f, ink())), temp.root)
        assertTrue(inked(first, here))
        val form = PdfForm.read(first, temp.root)!!
        assertTrue(inked(form.shown!!.file!!, here))
        assertFalse(inked(form.bare!!.file!!, here))
        val moved = File(temp.root, "spostata.pdf")
        PdfEditing.edit(first, moved, listOf(Leaf(0)), form.inks.map { it.copy(left = there.left, top = there.top) }, temp.root, kept = true)
        assertFalse(inked(moved, here))
        assertTrue(inked(moved, there))
        // chi compila senza toccarla la lascia dov'è
        val filled = File(temp.root, "compilata.pdf")
        PdfForm.fill(moved, filled, mapOf("nome" to "Bianchi"), emptyMap(), temp.root)
        assertTrue(inked(filled, there))
        assertEquals(1, PdfForm.read(filled, temp.root)!!.inks.size)
        val gone = File(temp.root, "tolta.pdf")
        PdfEditing.edit(filled, gone, listOf(Leaf(0)), emptyList(), temp.root, kept = true)
        assertFalse(inked(gone, there))
        assertTrue(PdfForm.read(gone, temp.root)!!.inks.isEmpty())
    }

    /** Quello che manca anche nel telefono si segna, e il valore resta intero: un altro programma può averlo. */
    @Test fun missingLettersAreMarked() {
        val source = blank { page ->
            text(page, "a", "日本😀")
            needAppearances = true
        }
        val target = File(temp.root, "b.pdf")
        PdfForm.fill(source, target, emptyMap(), emptyMap(), temp.root)
        PDDocument.load(target).use { pdf ->
            assertEquals("日本😀", pdf.documentCatalog.acroForm.getField("a").valueAsString)
            assertTrue(pdf.documentCatalog.acroForm.needAppearances)
        }
        assertEquals("日本□", text(PdfForm.read(target, temp.root)!!.shown!!.file!!))
    }

    @Test fun hiddenTextInEveryScript() {
        fun word(s: String, x: Float, y: Float, w: Float) = OcrWord(s, listOf(Spot(x, y), Spot(x + w, y), Spot(x + w, y + 20), Spot(x, y + 20)))
        val target = File(temp.root, "a.pdf")
        val lines = listOf(OcrLine(listOf(word("東京", 100f, 100f, 40f), word("都庁。", 142f, 100f, 60f))), OcrLine(listOf(word("안녕", 100f, 200f, 40f), word("하세요", 150f, 200f, 60f))),
            OcrLine(listOf(word("Łódź", 100f, 300f, 40f), word("città", 150f, 300f, 60f))))
        PhotoPdf.write(listOf(PhotoPage(File("a"))), target, temp.root, { PhotoPdf.Sheet(PhotoPdf.Jpeg("x".toByteArray(), 1000, 1414), lines) }, PhotoPlace::scan)
        assertEquals("東京都庁。\n안녕 하세요\nŁódź città", text(target))
        // le lettere non hanno niente da disegnare
        PDDocument.load(target).use { pdf ->
            val font = pdf.getPage(0).resources.run { fontNames.map { (cosObject.getDictionaryObject(COSName.FONT) as COSDictionary).getDictionaryObject(it) as COSDictionary } }.single { it.getNameAsString(COSName.SUBTYPE) == "Type3" }
            assertNotNull(font.getDictionaryObject(COSName.TO_UNICODE))
            assertEquals((font.getDictionaryObject(COSName.WIDTHS) as COSArray).size(), (font.getDictionaryObject(COSName.CHAR_PROCS) as COSDictionary).size())
        }
    }

    /** I riquadri del riconoscimento si accavallano di qualche punto: lo spazio resta fra le parole, anche in una riga storta. */
    @Test fun spacesStayBetweenWordsThatTouch() {
        val words = listOf("Riga" to 38f, "1" to 14f, "di" to 21f, "cercare" to 80f, "è" to 4f, "castagna" to 90f)
        for (slope in listOf(0f, .04f)) {
            var x = 100f
            val line = OcrLine(words.map { (text, w) ->
                val (from, to) = x to x + w + 3
                x += w
                fun at(x: Float, y: Float) = Spot(x, y + x * slope)
                OcrWord(text, listOf(at(from, 100f), at(to, 100f), at(to, 122f), at(from, 122f)))
            })
            val target = File(temp.root, "a.pdf")
            PhotoPdf.write(listOf(PhotoPage(File("a"))), target, temp.root, { PhotoPdf.Sheet(PhotoPdf.Jpeg("x".toByteArray(), 1000, 1414), listOf(line)) }, PhotoPlace::scan)
            assertEquals("Riga 1 di cercare è castagna", PdfText.read(target, temp.root).pages.single().text.trim())
        }
    }
}
