package net.maxeo.casadoc.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Debug
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.PagesStart
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrLayout
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.pages.PageLook
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.pdf.PhotoPlace
import net.maxeo.casadoc.pdf.tools.PdfSource
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.pdf.tools.SheetKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random
import kotlin.system.measureTimeMillis

/** La scansione dall'arrivo delle pagine in poi, con pagine finte al posto di quelle dello scanner di Google: il resto è tutto vero. */
@RunWith(AndroidJUnit4::class)
class ScanDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as CasadocApp
    private val library get() = app.library
    private val draft = context.getSharedPreferences("pages", Context.MODE_PRIVATE)

    // dove le lascia lo scanner di Google: nella cache dell'app
    private val folder = File(context.cacheDir, "scan-test").also { it.mkdirs() }

    @Before fun start() {
        PDFBoxResourceLoader.init(context)
        app.settings.introSeen()
        draft.edit().clear().commit()
    }

    @After fun clean() {
        folder.deleteRecursively()
        draft.edit().clear().commit()
        library.list().forEach { library.delete(it.id) }
    }

    /** Un A4 inventato con [word] in mezzo al testo; con [grain] sembra una foto e non una pagina ripulita. */
    private fun page(name: String, word: String, title: String? = null, grain: Boolean = false): File {
        val sheet = Bitmap.createBitmap(2480, 3508, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(Color.WHITE)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f }
        if (title != null) c.drawText(title, 250f, 400f, Paint(ink).apply { textSize = 110f })
        for (i in 0 until 40) c.drawText(if (i == 5) "La parola da cercare è $word in questa riga" else "Riga $i di una lettera inventata per provare la scansione dei fogli", 250f, 650f + i * 66, ink)
        if (grain) {
            val random = Random(7)
            val row = IntArray(sheet.width)
            for (y in 0 until sheet.height) {
                sheet.getPixels(row, 0, row.size, 0, y, row.size, 1)
                for (x in row.indices) {
                    val v = (Color.red(row[x]) * (0.72 + 0.18 * x / row.size) + random.nextGaussian() * 4).toInt().coerceIn(0, 255)
                    row[x] = Color.rgb(v, v, (v * 0.96).toInt())
                }
                sheet.setPixels(row, 0, row.size, 0, y, row.size, 1)
            }
        }
        return File(folder, name).also { f ->
            f.outputStream().use { sheet.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            sheet.recycle()
        }
    }

    private fun until(what: String, seconds: Int = 90, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    private fun ActivityScenario<MainActivity>.model(block: (AppViewModel) -> Unit) = onActivity { block(ViewModelProvider(it)[AppViewModel::class.java]) }

    private fun <T> ActivityScenario<MainActivity>.ask(block: (AppViewModel) -> T): T {
        var out: Result<T>? = null
        model { out = Result.success(block(it)) }
        return out!!.getOrThrow()
    }

    private fun text(pdf: File) = PdfText.read(pdf, context.cacheDir).pages

    // mostra la schermata senza aprire lo scanner di Google
    private fun ActivityScenario<MainActivity>.scan(goal: PagesGoal, vararg pages: File) {
        model {
            it.photoPdf.start(goal, PagesStart.SCANNER)
            it.photoPdf.opening()
            it.photoPdf.add(pages.map(Uri::fromFile), scan = true)
        }
        until("le pagine") { ask { !it.photoPdf.adding && it.photoPdf.photos.size == pages.size } }
    }

    @Test fun pagesBecomeASearchablePdf() = ActivityScenario.launch(MainActivity::class.java).use { s ->
        val pages = arrayOf(page("1.jpg", "castagne", title = "Verbale di assemblea"), page("2.jpg", "mirtilli"))
        s.scan(PagesGoal.New(NewPlace.Documents(null)), *pages)
        assertTrue("le copie dello scanner si buttano", pages.none { it.exists() })
        until("il titolo") { s.ask { it.photoPdf.name } == "Verbale di assemblea" }
        // la seconda diventa la prima
        s.model {
            it.photoPdf.move(it.photoPdf.photos[1].id, -1)
            it.pages.save()
        }
        until("il documento") { library.list().isNotEmpty() && s.ask { it.photoPdf.name == null && it.work == null } }
        val file = library.file(library.list().single().id)!!
        assertEquals("Verbale di assemblea.pdf", file.name)
        val read = text(file)
        assertEquals(listOf(true, false), read.map { it.find("mirtilli").isNotEmpty() })
        assertTrue(read[1].find("cercare è castagne in questa").isNotEmpty())
        PDDocument.load(file).use { pdf -> assertEquals(listOf(595 to 841, 595 to 841), pdf.pages.map { it.mediaBox.width.toInt() to it.mediaBox.height.toInt() }) }
        assertTrue("non resta niente", File(context.filesDir, "shots/pages").listFiles().isNullOrEmpty() && !draft.contains("name"))
    }

    @Test fun turnedPageIsReadUpright() {
        val upright = page("1.jpg", "castagne")
        // di traverso, come la darebbe chi tiene il telefono in orizzontale
        val across = File(folder, "2.jpg").also { it.writeBytes(PhotoPdf.jpeg(PhotoPage(upright, 270), 3508, 92).bytes) }
        val target = File(folder, "a.pdf")
        OcrEngine(context).use { ocr -> PhotoPdf.write(listOf(PhotoPage(across, 90)), target, folder, { sheet(it, ocr) }, PhotoPlace::scan) }
        val area = text(target).single().find("castagne").single().single()
        assertTrue("${area.top}", area.right - area.left > area.bottom - area.top && area.top in 0.26f..0.29f)
    }

    private fun sheet(page: PhotoPage, ocr: OcrEngine): PhotoPdf.Sheet {
        var lines = emptyList<net.maxeo.casadoc.ocr.OcrLine>()
        return PhotoPdf.jpeg(page, PhotoPdf.SCAN_SIDE, PhotoPdf.SCAN_QUALITY) { lines = OcrLayout.ordered(ocr.lines(it)) }.let { PhotoPdf.Sheet(it, lines) }
    }

    @Test fun imagesAreAttached() = ActivityScenario.launch(MainActivity::class.java).use { s ->
        val id = library.create("Casa", null)
        s.scan(PagesGoal.Attach(id), page("1.jpg", "uno"), page("2.jpg", "due"))
        s.model {
            it.photoPdf.turn(setOf(it.photoPdf.photos[1].id))
            it.pages.save("Ricevute", images = true)
        }
        until("gli allegati") { library.open(id).manifest.attachments.size == 2 && s.ask { it.photoPdf.name == null } }
        assertEquals(listOf("Ricevute 1", "Ricevute 2"), library.open(id).manifest.attachments.map { it.title.removeSuffix(".jpg") })
    }

    @Test fun pagesAreAddedToACopy() = ActivityScenario.launch(MainActivity::class.java).use { s ->
        val base = File(folder, "base.pdf")
        OcrEngine(context).use { ocr -> PhotoPdf.write(listOf(PhotoPage(page("b.jpg", "castagne"))), base, folder, { sheet(it, ocr) }, PhotoPlace::scan) }
        val file = library.file(library.createFile(base, "Contratto.pdf", null))!!
        val before = file.readBytes()
        s.scan(PagesGoal.Append(null, file.path), page("1.jpg", "mirtilli"))
        s.model { it.pages.save() }
        until("la copia") { library.list().size == 2 && s.ask { it.photoPdf.name == null && it.work == null } }
        assertTrue("l'originale non cambia", before.contentEquals(file.readBytes()))
        val copy = library.list().mapNotNull { it.file }.single { it != file }
        val read = text(copy)
        assertEquals(listOf(true, false), read.map { it.find("castagne").isNotEmpty() })
        assertTrue(read[1].find("mirtilli").isNotEmpty())
    }

    /** L'app chiusa di colpo: le pagine copiate e quelle ancora da copiare si ritrovano, col loro giro e il loro posto. */
    @Test fun pagesSurviveTheApp() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.scan(PagesGoal.New(NewPlace.Documents(null)), page("1.jpg", "uno"), page("2.jpg", "due"))
            s.model { it.photoPdf.turn(setOf(it.photoPdf.photos[0].id)) }
        }
        // una terza non ha fatto in tempo
        draft.edit().putString("arriving", Uri.fromFile(page("3.jpg", "tre")).toString()).commit()
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            assertEquals(3, s.ask { it.photoPdf.left })
            s.model { it.photoPdf.resume() }
            until("le pagine") { s.ask { !it.photoPdf.adding && it.photoPdf.photos.size == 3 } }
            assertEquals(listOf(90, 0, 0), s.ask { m -> m.photoPdf.photos.map { it.turn } })
            // Android ricrea la schermata: si resta dove si era, senza chiedere
            s.recreate()
            assertEquals(3, s.ask { it.photoPdf.photos.size })
            s.model { it.photoPdf.close() }
        }
        ActivityScenario.launch(MainActivity::class.java).use { s -> assertEquals(0, s.ask { it.photoPdf.left }) }
    }

    /** Scansioni, foto e pagine di un PDF con la password insieme: ognuna resta quello che è, e la bozza si riprende. */
    @Test fun mixedPagesSurviveAndAreSaved() {
        val plain = File(folder, "plain.pdf")
        OcrEngine(context).use { ocr -> PhotoPdf.write(listOf("castagne", "mirtilli", "nocciole").mapIndexed { i, w -> PhotoPage(page("p$i.jpg", w)) }, plain, folder, { sheet(it, ocr) }, PhotoPlace::scan) }
        val locked = File(folder, "locked.pdf")
        PdfTools.lock(PdfSource(plain), locked, "segreta", folder, Progress())
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.scan(PagesGoal.New(NewPlace.Documents(null)), page("1.jpg", "lamponi"))
            s.model { it.photoPdf.add(listOf(Uri.fromFile(page("2.jpg", "fragole")))) }
            until("la foto") { s.ask { it.photoPdf.photos.size == 2 && !it.photoPdf.adding } }
            s.model { it.photoPdf.fromPdf.open(Uri.fromFile(locked), "locked.pdf") }
            until("la domanda della password") { s.ask { it.photoPdf.fromPdf.choice?.let { c -> c.locked && !c.busy } == true } }
            s.model {
                it.photoPdf.fromPdf.choice!!.password = "sbagliata"
                it.photoPdf.fromPdf.unlock()
            }
            until("il no") { s.ask { it.photoPdf.fromPdf.choice?.let { c -> c.problem != null && !c.busy } == true } }
            s.model {
                it.photoPdf.fromPdf.choice!!.password = "segreta"
                it.photoPdf.fromPdf.unlock()
            }
            until("le pagine del PDF") { s.ask { it.photoPdf.fromPdf.choice?.count == 3 } }
            s.model {
                assertEquals(listOf(0, 1, 2), it.photoPdf.fromPdf.choice!!.chosen())
                it.photoPdf.fromPdf.choice!!.pages = "1, 3"
                it.photoPdf.fromPdf.take()
                val ids = it.photoPdf.photos.map { p -> p.id }
                it.photoPdf.gather(setOf(ids[3]), 0)
                it.photoPdf.turn(setOf(ids[2]))
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            assertEquals(4, s.ask { it.photoPdf.left })
            s.model { it.photoPdf.resume() }
            assertEquals(listOf(2 to 0, null to 0, null to 0, 0 to 90), s.ask { m -> m.photoPdf.photos.map { it.index to it.turn } })
            assertEquals(listOf(false, true, false, false), s.ask { m -> m.photoPdf.photos.map { it.scan } })
            s.model { it.pages.save("Miste") }
            until("il documento") { library.list().isNotEmpty() && s.ask { it.photoPdf.name == null && it.work == null } }
        }
        val file = library.file(library.list().single().id)!!
        val read = text(file)
        // la foto non passa dal riconoscimento del testo
        assertEquals(listOf("nocciole", "lamponi", null, "castagne"), read.map { p -> listOf("castagne", "mirtilli", "nocciole", "lamponi", "fragole").firstOrNull { p.find(it).isNotEmpty() } })
        PDDocument.load(file).use { pdf -> assertEquals(listOf(0, 0, 0, 90), pdf.pages.map { it.rotation }) }
    }

    /** Una pagina di un PDF fatta di una foto si regola come una foto, e il suo testo si riconosce; rimessa com'era torna quella del PDF. */
    @Test fun photoPagesOfAPdfAreAdjusted() = ActivityScenario.launch(MainActivity::class.java).use { s ->
        val source = File(folder, "foto.pdf")
        // come la fa l'app: la foto al centro dell'A4, senza testo sotto
        PhotoPdf.write(listOf(page("1.jpg", "castagne"), page("2.jpg", "mirtilli")).map { PhotoPage(it) }, source, folder)
        s.model {
            it.photoPdf.start(PagesGoal.New(NewPlace.Documents(null)))
            it.photoPdf.fromPdf.open(Uri.fromFile(source), "foto.pdf")
        }
        until("le pagine del PDF") { s.ask { it.photoPdf.fromPdf.choice?.count == 2 } }
        s.model { it.photoPdf.fromPdf.take() }
        until("che cosa sono") { s.ask { m -> m.photoPdf.photos.all { m.photoPdf.kind(it) == SheetKind.PHOTO } } }
        for (i in 0..1) {
            s.model { m -> m.viewModelScope.launch { m.photoPdf.flatten(m.photoPdf.photos[i].id) } }
            until("l'immagine") { s.ask { it.photoPdf.photos[i].cut != null } }
        }
        s.model {
            it.photoPdf.adjust(it.photoPdf.photos[0], PageLook(appearance = Appearance.BLACK_WHITE))
            it.pages.save("Regolate")
        }
        until("il documento") { library.list().isNotEmpty() && s.ask { it.photoPdf.name == null && it.work == null } }
        val read = text(library.file(library.list().single().id)!!)
        // la seconda, con l'immagine ma senza regolazioni, resta la pagina di prima
        assertEquals(listOf(true, false), listOf(read[0].find("castagne").isNotEmpty(), read[1].find("mirtilli").isNotEmpty()))
    }

    /** Una bozza lasciata dalla 0.4.11, scansione o foto, si legge ancora. */
    @Test fun oldDraftsAreRead() {
        for (scan in listOf(true, false)) {
            ActivityScenario.launch(MainActivity::class.java).use { s -> s.scan(PagesGoal.New(NewPlace.Documents(null)), page("1.jpg", "uno"), page("2.jpg", "due")) }
            // le righe come le scriveva: «gradi nome», e «scan» per tutto il documento
            val old = draft.all.entries.single { (_, v) -> v is String && "s=1" in v }
            draft.edit().putString(old.key, (old.value as String).replace(" s=1", "")).putBoolean("scan", scan).remove("automatic").commit()
            ActivityScenario.launch(MainActivity::class.java).use { s ->
                s.model { it.photoPdf.resume() }
                assertEquals(listOf(scan, scan), s.ask { m -> m.photoPdf.photos.map { it.scan } })
                s.model { it.photoPdf.close() }
            }
        }
    }

    /** Quanto pesa, quanto ci mette e quanta memoria prende: i numeri vanno nel registro (docs/scanner.md). */
    @Test fun weights() {
        val clean = page("clean.jpg", "castagne")
        val photo = page("photo.jpg", "castagne", grain = true)
        OcrEngine(context).use { ocr ->
            for ((name, file) in listOf("pulita" to clean, "foto" to photo)) {
                for (quality in listOf(60, 75, 85)) Log.i(TAG, "$name qualità $quality: ${PhotoPdf.jpeg(PhotoPage(file), PhotoPdf.SCAN_SIDE, quality).bytes.size / 1024} KB")
                // il testo si riconosce davvero, pagina per pagina, solo per dieci pulite: il peso è lo stesso, e la memoria con trenta non sale
                val once by lazy { sheet(PhotoPage(file), ocr) }
                for (count in listOf(1, 10, 30)) {
                    val target = File(folder, "$name-$count.pdf")
                    var most = 0L
                    val time = measureTimeMillis {
                        PhotoPdf.write(List(count) { PhotoPage(file) }, target, folder, { if (file == clean && count == 10) sheet(it, ocr) else once }, PhotoPlace::scan) { most = maxOf(most, Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().run { totalMemory() - freeMemory() }) }
                    }
                    Log.i(TAG, "$name $count pagine: ${target.length() / 1024} KB in $time ms, memoria ${most / 1048576} MB")
                    assertEquals(count, text(target).count { it.find("castagne").isNotEmpty() })
                    // più di così non si manda per email
                    assertTrue(target.length() < count * 900_000L)
                }
            }
        }
    }

    private companion object {
        const val TAG = "ScanDeviceTest"
    }
}
