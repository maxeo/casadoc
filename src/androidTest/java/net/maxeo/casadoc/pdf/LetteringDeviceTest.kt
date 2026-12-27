package net.maxeo.casadoc.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.fonts.SystemFonts
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.fontbox.ttf.TrueTypeCollection
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.ocr.OcrScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.system.measureTimeMillis

/** Giapponese, cinese e coreano coi caratteri e i riconoscitori veri. I PDF restano in `files/lettering` della cartella esterna, per guardarli altrove. */
@RunWith(AndroidJUnit4::class)
class LetteringDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.getExternalFilesDir(null), "lettering")

    @Before fun clean() {
        folder.mkdirs()
        PDFBoxResourceLoader.init(context)
    }

    private fun blank(name: String, build: PDAcroForm.(PDPage) -> Unit = {}) = File(folder, name).also { file ->
        PDDocument().use { pdf ->
            val page = PDPage(PDRectangle.A4)
            pdf.addPage(page)
            val form = PDAcroForm(pdf)
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            form.build(page)
            if (form.fields.isNotEmpty()) pdf.documentCatalog.acroForm = form
            pdf.save(file)
        }
    }

    private fun PDAcroForm.field(page: PDPage, name: String, value: String?, width: Float, height: Float, y: Float, change: PDTextField.() -> Unit = {}) {
        val field = PDTextField(this)
        field.partialName = name
        field.defaultAppearance = "/Helv 14 Tf 0 g"
        field.widgets[0].apply {
            rectangle = PDRectangle(60f, y, width, height)
            this.page = page
            page.annotations = page.annotations + this
        }
        if (value != null) field.cosObject.setString(COSName.V, value)
        field.change()
        fields = fields + field
    }

    private fun render(file: File, side: Int = 1200): Bitmap = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
        pdf.openPage(0).use { page ->
            Bitmap.createBitmap(side * page.width / page.height, side, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                File(folder, file.name + ".png").outputStream().use { out -> it.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        }
    }

    /** Quanto è nera la fascia della pagina fra due altezze, da 0 a 1. */
    private fun Bitmap.ink(from: Float, to: Float): Int {
        var n = 0
        for (y in (from * height).toInt() until (to * height).toInt()) for (x in 0 until width) if (Color.green(getPixel(x, y)) < 100) n++
        return n
    }

    private fun squeeze(s: String) = s.replace(Regex("\\s"), "")

    /** Il perché di `Lettering`: i caratteri del telefono non entrano in un PDF. */
    @Test fun systemFontsCannotBeEmbedded() {
        val fonts = SystemFonts.getAvailableFonts().mapNotNull { it.file }.distinct().filter { "CJK" in it.name }
        for (f in fonts) {
            val target = File(folder, "${f.name}.pdf")
            var ink = 0
            val why = runCatching {
                PDDocument().use { pdf ->
                    TrueTypeCollection(f).use { all ->
                        var first = true
                        all.processAllFonts { ttf ->
                            if (!first) return@processAllFonts
                            first = false
                            val font = PDType0Font.load(pdf, ttf, true)
                            val page = PDPage(PDRectangle.A4).also(pdf::addPage)
                            PDPageContentStream(pdf, page).use {
                                it.beginText()
                                it.setFont(font, 40f)
                                it.newLineAtOffset(60f, 700f)
                                it.showText("東京")
                                it.endText()
                            }
                            pdf.save(target)
                        }
                    }
                }
                ink = render(target).ink(0f, 1f)
            }.exceptionOrNull()
            Log.i(TAG, "${f.name} ${f.length() / 1024} KB: $why, ${target.length() / 1024} KB, disegnati $ink punti")
            assertTrue(f.name, why != null || ink == 0)
        }
    }

    @Test fun mixedTextIsDrawnAndFound() {
        val lines = listOf("Verbale 2026: 東京で会議、10時から", "会议记录：北京的图书馆", "회의록 2026년 5월", "Привет Ελλάδα Łódź")
        val source = blank("vuoto.pdf")
        val target = File(folder, "misto.pdf")
        for (s in lines) assertNull(s, TextShape.unwritable(s))
        assertEquals("😀", TextShape.unwritable("東京 😀"))
        assertEquals("س", TextShape.unwritable("سلام").orEmpty().take(1))
        val marks = lines.mapIndexed { i, s ->
            val em = TextShape.measure(s)
            val height = 0.03f
            Mark(i, 0, 0.1f, 0.1f + i * 0.1f, height / em.y * em.x * 842 / 595, height, Content.Text(s, em))
        }
        val time = measureTimeMillis { PdfEditing.edit(source, target, listOf(Leaf(0)), marks, context.cacheDir) }
        Log.i(TAG, "testo aggiunto: ${source.length()} -> ${target.length()} byte in $time ms")
        val page = PdfText.read(target, context.cacheDir).pages.single()
        for (s in lines) assertTrue("$s in ${page.text}", squeeze(s) in squeeze(page.text))
        val drawn = render(target)
        for (i in lines.indices) assertTrue("riga $i", drawn.ink(0.1f + i * 0.1f, 0.14f + i * 0.1f) > 300)
        if (Build.VERSION.SDK_INT >= 35) PdfRenderer(ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { p ->
                val read = p.textContents.joinToString("") { it.text }
                for (s in lines) assertTrue("PdfRenderer: $s in $read", squeeze(s) in squeeze(read))
                assertEquals(1, p.searchText("図書館").size + p.searchText("图书馆").size)
            }
        }
    }

    @Test fun formsAreFilledAndOldValuesAreSeen() {
        val source = blank("modulo.pdf") { page ->
            field(page, "old", "山田太郎", 300f, 24f, 750f)
            field(page, "new", null, 300f, 24f, 690f)
            field(page, "narrow", null, 60f, 24f, 630f)
            field(page, "tall", null, 200f, 60f, 540f) { isMultiline = true }
            field(page, "cells", null, 200f, 24f, 480f) {
                maxLen = 8
                isComb = true
            }
        }
        assertTrue("il valore che c'era", render(PdfForm.read(source, context.cacheDir)!!.shown!!.file!!).ink(0.07f, 0.12f) > 200)
        val target = File(folder, "modulo-compilato.pdf")
        val values = mapOf("new" to "Rossi 花子 2026", "narrow" to "東京都千代田区丸の内", "tall" to "東京都千代田区丸の内一丁目、とても長い住所です。建物の名前と部屋の番号も書きます。", "cells" to "山田1234")
        PdfForm.fill(source, target, values, emptyMap(), context.cacheDir)
        Log.i(TAG, "modulo: ${source.length()} -> ${target.length()} byte")
        val drawn = render(target)
        // PdfRenderer disegna i moduli: il testo sta nei riquadri
        for ((name, at) in mapOf("old" to 750f, "new" to 690f, "narrow" to 630f, "tall" to 540f, "cells" to 480f)) assertTrue(name, drawn.ink(1 - (at + 60) / 842, 1 - at / 842) > 40)
        val read = squeeze(PdfText.read(PdfForm.read(target, context.cacheDir)!!.shown!!.file!!, context.cacheDir).pages.single().text)
        for (v in values.values + "山田太郎") assertTrue("$v in $read", squeeze(v) in read)
    }

    private fun page(lines: List<String>, language: String, vertical: Boolean = false): Bitmap = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).also { b ->
        b.eraseColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 44f
            textLocales = LocaleList.forLanguageTags(language)
        }
        val canvas = Canvas(b)
        lines.forEachIndexed { i, s ->
            if (vertical) s.forEachIndexed { n, c -> canvas.drawText("$c", 1000f - i * 90, 200f + n * 52, paint) } else canvas.drawText(s, 120f, 200f + i * 90, paint)
        }
    }

    private val pages = mapOf(
        "ja" to listOf("今日はとても良い天気でした。", "公園まで歩いて行きました。", "会議は2026年5月11日です。", "資料を忘れないでください。"),
        "zh-CN" to listOf("今天天气很好，我们去公园散步。", "会议时间是2026年5月11日。", "请不要忘记带上资料。", "图书馆在学校的旁边。"),
        "ko" to listOf("오늘은 날씨가 아주 좋습니다.", "공원까지 걸어갔습니다.", "회의는 2026년 5월 11일입니다.", "자료를 잊지 마세요."),
        "it" to listOf("Oggi il tempo è molto bello.", "Siamo andati al parco a piedi.", "La riunione è il 11 maggio 2026.", "Non dimenticare i documenti."),
    )

    /** Quanta parte di [wanted] si ritrova, a pezzi di due lettere. */
    private fun found(wanted: List<String>, lines: List<OcrLine>): Int {
        val read = squeeze(OcrLayout.pageText(OcrLayout.ordered(lines), 1240, 1754).text)
        val pairs = squeeze(wanted.joinToString("")).windowed(2)
        return pairs.count { it in read } * 100 / pairs.size
    }

    @Test fun everyScriptIsRecognized() {
        val alone = mapOf("ja" to OcrScript.JAPANESE, "zh-CN" to OcrScript.CHINESE, "ko" to OcrScript.KOREAN, "it" to OcrScript.LATIN)
        for ((language, lines) in pages) {
            val bitmap = page(lines, language)
            for (scripts in listOf(listOf(OcrScript.LATIN), listOf(alone.getValue(language)), OcrScript.entries.toList()).distinct()) OcrEngine(context, scripts).use { ocr ->
                val first = measureTimeMillis { ocr.lines(bitmap) }
                lateinit var read: List<OcrLine>
                val time = measureTimeMillis { read = ocr.lines(bitmap) }
                val part = found(lines, read)
                Log.i(TAG, "$language con $scripts: $part%, $first ms la prima volta, poi $time ms")
                if (alone.getValue(language) in scripts) assertTrue("$language con $scripts: $part%", part >= 85)
            }
        }
    }

    /** La scansione diventa un PDF in cui si cerca, senza che si veda niente di scritto sopra l'immagine. */
    @Test fun scansHaveHiddenText() {
        for (language in listOf("ja", "zh-CN", "ko")) {
            val file = File(folder, "scan-$language.png").also { f -> f.outputStream().use { page(pages.getValue(language), language).compress(Bitmap.CompressFormat.PNG, 100, it) } }
            val target = File(folder, "scan-$language.pdf")
            var plain = 0
            OcrEngine(context, listOf(OcrScript.of(java.util.Locale.forLanguageTag(language)))).use { ocr ->
                PhotoPdf.write(listOf(PhotoPage(file)), target, context.cacheDir, { page ->
                    var lines = emptyList<OcrLine>()
                    val jpeg = PhotoPdf.jpeg(page, PhotoPdf.SCAN_SIDE, PhotoPdf.SCAN_QUALITY) { lines = OcrLayout.ordered(ocr.lines(it)) }
                    plain = jpeg.bytes.size
                    PhotoPdf.Sheet(jpeg, lines)
                }, PhotoPlace::scan)
            }
            Log.i(TAG, "scansione $language: immagine $plain, PDF ${target.length()} byte")
            val text = PdfText.read(target, context.cacheDir).pages.single()
            val word = mapOf("ja" to "公園まで", "zh-CN" to "图书馆", "ko" to "공원까지").getValue(language)
            assertTrue("$word in ${text.text}", text.find(word).isNotEmpty())
            render(target)
        }
    }

    /** Il giapponese in verticale non è previsto: qui si vede soltanto che cosa ne esce. */
    @Test fun verticalJapanese() {
        val lines = pages.getValue("ja")
        val read = OcrEngine(context, listOf(OcrScript.JAPANESE)).use { it.lines(page(lines, "ja", vertical = true)) }
        Log.i(TAG, "verticale ${found(lines, read)}%: ${OcrLayout.pageText(OcrLayout.ordered(read), 1240, 1754).text.replace('\n', '/')}")
    }

    private companion object {
        const val TAG = "LetteringTest"
    }
}
