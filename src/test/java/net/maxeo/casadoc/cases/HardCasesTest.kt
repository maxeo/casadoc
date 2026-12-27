package net.maxeo.casadoc.cases

import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.SheetSource
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.PrintStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** I file difficili sul PC: quelli rovinati a ogni giro di prove, le misure solo con `-Pmeasure=cartella` (docs/development.md). */
class HardCasesTest {
    private fun readable(name: String) = FileTypes.of(name, "")?.kind == FileKind.PAGE

    /** Un file rovinato si apre a metà o dice che è rovinato: la pagina riceve sempre una risposta. */
    @Test fun brokenFilesGiveAnAnswer() {
        val folder = File.createTempFile("casi", "").apply { delete(); mkdirs() }
        try {
            for (case in HardCases.all.filter { it.broken && readable(it.name) }) {
                val file = case.file(folder)
                PageServer({ Readers.open(file, file.name) }) { null }.use { server ->
                    val answer = String(server.answer("open").bytes)
                    assertTrue("${case.name}: $answer", "\"error\"" in answer || "\"parts\"" in answer)
                }
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    /**
     * Uno strumento: apre ogni file della cartella `-Pmeasure` (dopo averci scritto quelli di [HardCases]) in una JVM tutta sua con la memoria di
     * un telefono, e cerca la memoria più piccola in cui si apre lo stesso. Lascia la tabella in build/measure.md.
     */
    @Test fun measure() {
        val folder = File(System.getProperty("measure.folder").orEmpty().ifEmpty { null }.also { assumeTrue(it != null) }!!)
        val only = System.getProperty("measure.only").orEmpty().split(',').filter { it.isNotEmpty() }
        folder.mkdirs()
        val files = (HardCases.all.filter { readable(it.name) && (only.isEmpty() || only.any(it.name::contains)) }.map { it.file(folder) } +
            folder.listFiles().orEmpty().filter { readable(it.name) && (only.isEmpty() || only.any(it.name::contains)) }).distinct().sortedBy { it.name }
        val workers = Executors.newFixedThreadPool(3)
        val rows = try {
            files.map { f -> workers.submit<String> { row(f) } }.map { it.get() }
        } finally {
            workers.shutdown()
        }
        File("build/measure.md").writeText("| File | MB | Apertura ms | Prima parte ms | Tutto ms | Memoria minima MB | Esito a $PHONE MB |\n|---|--:|--:|--:|--:|--:|---|\n" + rows.joinToString("\n", postfix = "\n"))
    }

    private fun row(file: File): String {
        val phone = run(file, PHONE)
        // la più piccola che basta, fra misure fisse: sotto i 16 MB non interessa
        var least = "—"
        if (phone.size == 4) {
            var (low, high) = 0 to SIZES.indexOf(PHONE)
            while (low < high) {
                val middle = (low + high) / 2
                if (run(file, SIZES[middle]).getOrNull(3) == phone[3]) high = middle else low = middle + 1
            }
            least = "${if (high == 0) "≤" else ""}${SIZES[high]}"
        }
        val times = if (phone.size == 4) phone.take(3) else listOf("—", "—", "—")
        return "| ${file.name} | ${"%.1f".format(file.length() / 1e6)} | ${times.joinToString(" | ")} | $least | ${phone.last().take(160)} |"
    }

    /** Apertura, prima parte, tutto (in millisecondi) ed esito; o solo l'errore. */
    private fun run(file: File, memory: Int): List<String> {
        val classes = System.getProperty("java.class.path").orEmpty()
        val arguments = File.createTempFile("args", ".txt").apply { writeText("-cp \"${classes.replace("\\", "\\\\")}\"") }
        try {
            val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-Xmx${memory}m", "-XX:+UseSerialGC", "@${arguments.path}", "net.maxeo.casadoc.cases.OpenOne", file.path).redirectErrorStream(true).start()
            val stopper = Thread { if (!process.waitFor(60, TimeUnit.SECONDS)) process.destroyForcibly() }.apply { isDaemon = true; start() }
            val out = process.inputStream.bufferedReader().readText()
            stopper.join()
            return (out.lines().lastOrNull { it.startsWith("RESULT ") } ?: return listOf("KO: ${out.lines().firstOrNull { "Error" in it || "Exception" in it } ?: "oltre 60 secondi"}")).removePrefix("RESULT ").split('\t')
        } finally {
            arguments.delete()
        }
    }

    private companion object {
        const val PHONE = 256
        val SIZES = listOf(16, 24, 32, 48, 64, 96, 128, 160, 192, 224, 256)
    }
}

/** Il programma che apre un file solo, come fa il visore: lo apre, disegna la prima parte e poi tutte. */
object OpenOne {
    @JvmStatic fun main(arguments: Array<String>) {
        val file = File(arguments[0])
        val start = System.nanoTime()
        fun passed() = "${(System.nanoTime() - start) / 1_000_000}"
        val line = try {
            Readers.open(file, file.name).use { page ->
                val opened = passed()
                var length = draw(page, 0)
                val first = passed()
                for (part in 1 until page.info.parts.size) length += draw(page, part)
                if (page is SheetSource) length += page.find("articolo inventato numero 77")
                listOf(opened, first, passed(), "${page.info.parts.size} parti, $length" + page.info.warnings.joinToString("") { "; $it" }).joinToString("\t")
            }
        } catch (e: Throwable) {
            "KO: ${e.javaClass.simpleName}: ${e.message}"
        }
        PrintStream(System.out, true, "UTF-8").println("RESULT $line")
    }

    private fun draw(page: PageSource, part: Int): Long {
        if (page !is SheetSource) return page.html(part).length.toLong()
        val size = page.select(part)
        // in cima e in fondo
        return listOf(0.0, maxOf(0.0, size.height - 800)).sumOf { page.window(Box(0.0, it, 412.0, 800.0), "")!!.html.length.toLong() }
    }
}
