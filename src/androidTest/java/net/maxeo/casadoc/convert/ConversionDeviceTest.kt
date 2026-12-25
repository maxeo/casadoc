package net.maxeo.casadoc.convert

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.ui.files.FileJobs
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Tutte le conversioni possibili dei file di una cartella del telefono, che si dà con «-e samples /sdcard/…»: servono WebView, codificatori e
 * lettori veri. Con «-e only pdf,docx» solo quelle estensioni, con «-e password …» la password degli archivi. La tabella degli esiti è in
 * results.txt nella stessa cartella, accanto a quello che è uscito, da guardare poi sul PC.
 */
@RunWith(AndroidJUnit4::class)
class ConversionDeviceTest {
    private val arguments = InstrumentationRegistry.getArguments()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CasadocApp
    private val folder get() = File(arguments.getString("samples")!!)

    private fun samples(): List<File> {
        assumeTrue(arguments.getString("samples") != null)
        val only = arguments.getString("only")?.split(',')
        return folder.listFiles()!!.filter { it.isFile && it.name != "results.txt" && (only == null || it.extension in only) }.sortedBy { it.name }
    }

    private fun digest(file: File) = MessageDigest.getInstance("SHA-256").also { d -> file.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } } }.digest().toList()

    @Test fun everyConversion() {
        val files = samples()
        val report = File(folder, "results.txt")
        for (file in files) {
            val before = digest(file)
            for (target in Converters.targets(app, file.extension.lowercase())) {
                val start = System.currentTimeMillis()
                val said = try {
                    // ogni coppia nella sua cartella, con una copia che fa da originale
                    val place = File(folder, "out/${file.name}/$target").also { it.deleteRecursively(); it.mkdirs() }
                    val source = file.copyTo(File(place, file.name))
                    val made = ConvertRun(app).convert(source, target, ConvertOptions(password = arguments.getString("password"), keepDetails = true), Progress())
                    assertEquals(before, digest(source))
                    source.delete()
                    "ok\t${made.files.size}\t${made.files.sumOf { it.length() }}\t${made.notes.joinToString(" | ")}"
                } catch (e: Throwable) {
                    "${if (e is Exception) "no" else "CRASH"}\t0\t0\t${(e as? Exception)?.let(FileJobs::explain)} [${generateSequence<Throwable>(e) { it.cause }.joinToString(" < ") { "${it.javaClass.simpleName} ${it.message}" }.replace('\n', ' ').take(300)}]"
                }
                report.appendText("${file.name}\t$target\t$said\t${System.currentTimeMillis() - start} ms\n")
            }
        }
    }

    @Test fun cancellingLeavesNothing() {
        for (file in samples()) for (target in Converters.targets(app, file.extension.lowercase())) {
            val place = File(folder, "cancel").also { it.deleteRecursively(); it.mkdirs() }
            val source = file.copyTo(File(place, file.name))
            val before = digest(source)
            val begin = System.nanoTime()
            lateinit var progress: Progress
            var steps = 0
            progress = Progress { _, _, _ -> if (++steps > 3 || System.nanoTime() - begin > 300_000_000) progress.cancel() }
            try {
                ConvertRun(app).convert(source, target, ConvertOptions(password = arguments.getString("password")), progress)
            } catch (_: CancellationException) {
                assertEquals("${file.name} $target", listOf(file.name), place.list()!!.toList())
            } catch (_: Exception) {
                assertEquals("${file.name} $target", listOf(file.name), place.list()!!.toList())
            }
            assertEquals(before, digest(source))
            assertEquals("${file.name} $target", emptyList<String>(), File("/sdcard/.Casadoc/temp").list().orEmpty().toList())
            place.deleteRecursively()
        }
    }
}
