package net.maxeo.casadoc.cases

import android.app.ActivityManager
import android.graphics.Bitmap
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.pdf.AndroidPdfText
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PdfWindows
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.SheetSource
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread

/**
 * Apre i file difficili sul dispositivo e scrive tempo e memoria di ognuno nel log («HardCases») e in results.md, accanto alle immagini
 * delle pagine dei PDF, in Android/data/<app>/files/hard-cases. I file messi in hard-cases/more si misurano con gli altri, e con `-e large 1`
 * anche quelli molto grandi ([HardCases.large]). Come si lancia e che cosa misura: docs/development.md.
 */
@RunWith(AndroidJUnit4::class)
class HardCasesDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.getExternalFilesDir(null), "hard-cases").apply { mkdirs() }
    private val work = File(context.cacheDir, "hard-cases").apply { mkdirs() }
    private val only = InstrumentationRegistry.getArguments().getString("only").orEmpty().split(',').filter { it.isNotEmpty() }
    private val large = InstrumentationRegistry.getArguments().getString("large") == "1"

    /** Il massimo di memoria usato mentre si apre un file: quella di Java, che ha un limite, e quella nativa, dove Android disegna i PDF. */
    private class Peak {
        @Volatile private var going = true
        var java = 0L
            private set
        var native = 0L
            private set
        private val watcher = thread(isDaemon = true) {
            while (going) {
                look()
                Thread.sleep(5)
            }
        }

        private fun look() {
            java = maxOf(java, Runtime.getRuntime().run { totalMemory() - freeMemory() })
            native = maxOf(native, Debug.getNativeHeapAllocatedSize())
        }

        fun stop() {
            look()
            going = false
            watcher.join()
        }
    }

    @Test fun measure() {
        PDFBoxResourceLoader.init(context)
        val results = File(folder, "results.md")
        val limit = context.getSystemService(ActivityManager::class.java).memoryClass
        results.writeText("Memoria di Java al massimo: $limit MB\n\n| File | MB | Apertura ms | Prima parte ms | Tutto ms | Java MB | Nativa MB | Esito |\n|---|--:|--:|--:|--:|--:|--:|---|\n")
        val failed = ArrayList<String>()
        fun wanted(name: String) = only.isEmpty() || only.any(name::contains)
        val big = if (large) HardCases.large else emptyList()
        val cases = (HardCases.all + big).associateBy { it.name }
        val files = (HardCases.all + big).filter { wanted(it.name) }.map { it.name to { it.file(work) } } + File(folder, "more").listFiles().orEmpty().filter { wanted(it.name) }.map { it.name to { it } }
        for ((name, make) in files) {
            val file = make()
            Runtime.getRuntime().gc()
            Thread.sleep(200)
            val start = System.nanoTime()
            val times = ArrayList<Long>()
            fun mark() { times += (System.nanoTime() - start) / 1_000_000 }
            val before = Debug.getNativeHeapAllocatedSize()
            val peak = Peak()
            val outcome = try {
                when (FileTypes.of(name, "")?.kind) {
                    FileKind.PDF -> pdf(file, ::mark, limit)
                    FileKind.ARCHIVE -> archive(file, ::mark)
                    else -> page(file, ::mark)
                }
            } catch (e: OutOfMemoryError) {
                if (cases[name]?.outOfMemory == true) {
                    "MEMORIA FINITA (atteso)"
                } else {
                    failed += "$name: memoria finita"
                    "MEMORIA FINITA"
                }
            } catch (e: Exception) {
                // un file rovinato può non aprirsi, gli altri no
                if (cases[name]?.broken != true) failed += "$name: $e"
                "${e.javaClass.simpleName}: ${e.message}"
            }
            peak.stop()
            val row = "| $name | ${"%.1f".format(file.length() / 1e6)} | ${List(3) { times.getOrNull(it) ?: "—" }.joinToString(" | ")} | ${peak.java shr 20} | ${(peak.native - before) shr 20} | $outcome |"
            Log.i("HardCases", row)
            results.appendText(row + "\n")
            if (file.parentFile == work) file.delete()
        }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    private fun page(file: File, mark: () -> Unit): String = Readers.open(file, file.name).use { page ->
        mark()
        var length = draw(page, 0)
        mark()
        for (part in 1 until page.info.parts.size) length += draw(page, part)
        mark()
        "${page.info.parts.size} parti, $length" + page.info.warnings.joinToString("") { "; $it" }
    }

    // apertura, prima la cartella principale, poi tutti i file: quello che fa il visore e quello che fa «Estrai tutto»
    private fun archive(file: File, mark: () -> Unit): String = Archives.open(file).use { archive ->
        mark()
        val root = archive.list("").size
        mark()
        val all = archive.files().size
        mark()
        "$root righe in cima, $all file" + if (archive.truncated) ", elenco tagliato" else ""
    }

    private fun draw(page: PageSource, part: Int): Long {
        if (page !is SheetSource) return page.html(part).length.toLong()
        val size = page.select(part)
        return listOf(0.0, maxOf(0.0, size.height - 800)).sumOf { page.window(Box(0.0, it, 412.0, 800.0), "")!!.html.length.toLong() }
    }

    // apertura e prima pagina come nel visore; «tutto» è il testo per la ricerca, che si legge a parte
    private fun pdf(file: File, mark: () -> Unit, memory: Int): String = PdfPages(file).use { pdf ->
        mark()
        var drawn = 0
        for (p in 0 until minOf(pdf.count, SHOWN)) {
            val image = pdf.render(p, SIDE)
            if (p == 0) mark()
            if (image == null) continue
            drawn++
            File(folder, "${file.nameWithoutExtension}-${p + 1}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
        }
        // come nel visore: pdfbox si apre solo se Android non dice che il modulo non c'è
        val boxes = if (!AndroidPdfText.mayHaveForm(file.content(), context)) "0 campi" else runCatching { PdfForm.read(file, work) }.fold({ "${it?.boxes?.size ?: 0} campi" }, { "modulo: $it" })
        File(work, "shown.pdf").takeIf { it.exists() }?.let { shown ->
            PdfPages(shown).use { p -> for (n in 0 until minOf(p.count, SHOWN)) p.render(n, SIDE)?.let { image -> File(folder, "${file.nameWithoutExtension}-shown-${n + 1}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
            shown.delete()
        }
        // dei PDF molto lunghi solo un gruppo di pagine, come nel visore
        val windows = PdfWindows(file.content(), context, work, pdf.count, if (memory >= 192) 2_000_000 else 1_000_000, locked = false)
        val text = runCatching { windows.read(0) }.fold({ t -> "${t.pages.sumOf { it.text.length }} caratteri${t.window?.let { " in ${it.count()} pagine" }.orEmpty()}" }, { "testo: $it" })
        mark()
        "$drawn pagine disegnate di ${pdf.count}, $boxes, $text"
    }

    private companion object {
        const val SHOWN = 12
        const val SIDE = 1600
    }
}
