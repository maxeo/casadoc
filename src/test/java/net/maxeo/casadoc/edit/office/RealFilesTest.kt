package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.word.WordReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * File di programmi veri, in `resources/officeedit`: apri, cambia una parola o una cella, salva, e nient'altro è diverso. I risultati restano in
 * `build/officeedit`, da riaprire con quei programmi.
 */
class RealFilesTest {
    private fun files(extension: String) = File(javaClass.getResource("/officeedit")!!.toURI()).listFiles()!!.filter { it.extension == extension }.sorted().also { assertTrue(it.size >= 3) }

    private fun keep(file: File, name: String) = file.copyTo(File("build/officeedit/$name").apply { parentFile!!.mkdirs() }, overwrite = true)

    @Test fun wordFiles() {
        for (f in files("docx")) Edited(f).use { e ->
            val ids = WordReader.open(f, f.name, marked = true).use { p -> Regex("data-p=\"(\\d+)\"").findAll(p.html(0)).map { it.groupValues[1] }.distinct().toList() }
            var tried = 0
            for (id in ids) {
                val c = e.work.choose(id)
                if (c.problem != null || c.text.none { it.isLetter() }) continue
                val at = c.text.indexOfFirst { it.isLetter() }
                e.work.type(id, c.text.replaceRange(at, at + 1, "Ω"))
                val before = Edited.entries(f).getValue("word/document.xml").decodeToString()
                val after = e.text("word/document.xml")
                // una lettera sola: tutto quello che c'è prima e dopo è uguale
                val from = before.commonPrefixWith(after).length
                assertEquals("${f.name} $id", before.substring(from + 1), after.substring(from + 1))
                assertNotNull(e.work.move(back = true))
                tried++
            }
            assertTrue("${f.name}: $tried", tried > 5)
            val id = ids.first { i -> e.work.choose(i).let { c -> c.problem == null && c.text.any { it.isLetter() } } }
            e.work.type(id, e.work.choose(id).text + " corretto 🌻")
            (e.work as WordWork).addAfter(id).let { e.work.type(it, "Paragrafo nuovo") }
            keep(e.saved("word/document.xml"), f.name)
        }
    }

    @Test fun excelFiles() {
        for (f in files("xlsx")) Edited(f).use { e ->
            val cells = e.work.page(f).use { s -> (s as SheetSource).select(0); Regex("data-at=\"([A-Z]+[0-9]+)\"").findAll(s.window(net.maxeo.casadoc.view.Box(0.0, 0.0, 900.0, 700.0), "")!!.html).map { it.groupValues[1] }.toList() }
            var tried = 0
            // una ogni tante basta: ogni volta si riscrive e si ricontrolla tutto il file
            for (cell in cells.filterIndexed { i, _ -> i % 5 == 0 }) {
                val c = e.work.choose("0!$cell")
                if (c.problem != null) continue
                e.work.type(c.id, "Ω")
                assertEquals("Ω", e.work.choose(c.id).text)
                val out = File.createTempFile("cella", ".xlsx")
                e.work.build(out, checked = true)
                out.delete()
                while (e.work.move(back = true) != null) Unit
                tried++
            }
            assertTrue("${f.name}: $tried", tried > 5)
            Edited.same(f, e.saved())
            // il primo numero diventa 1000: chi dipende da lui si ricalcola
            val number = cells.map { "0!$it" }.first { i -> e.work.choose(i).let { c -> c.problem == null && c.text.replace(',', '.').toDoubleOrNull() != null } }
            e.work.type(number, "1000,5")
            keep(File.createTempFile("foglio", ".xlsx").apply { deleteOnExit() }.also { e.work.build(it, checked = true) }, f.name)
            println("${f.name}: $number, ${(e.work as ExcelWork).staleCount} formule da rifare")
        }
    }
}
