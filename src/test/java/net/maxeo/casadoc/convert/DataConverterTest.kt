package net.maxeo.casadoc.convert

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.excel.Xlsx
import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

/** I testi sono in italiano: nel CSV che esce i decimali hanno la virgola. */
class DataConverterTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, text: String) = File(folder.newFolder(), name).apply { writeText(text) }

    private fun convert(source: File, target: Target): List<File> {
        val before = source.readBytes()
        val out = folder.newFolder()
        DataConverter.convert(source, target, out, Progress())
        assertTrue(before.contentEquals(source.readBytes()))
        return out.listFiles()!!.sortedBy { it.name }
    }

    private fun text(name: String, content: String, target: Target) = convert(file(name, content), target).single().readText().removePrefix("\uFEFF")

    /** Le celle del primo foglio: tipo e testo come si vede. */
    private fun cells(xlsx: File, index: Int = 0): Map<String, String> = ExcelReader.workbook(xlsx).use { book ->
        val sheet = book.sheet(index)
        val out = LinkedHashMap<String, String>()
        sheet.forEach { row, column, i ->
            val c = sheet.cell(i)
            out["${'A' + column - 1}$row"] = if (c.kind == CellKind.NUMBER) "#" + NumberFormat.format(c.number, c.style.numberFormat).text else c.text
        }
        out
    }

    @Test fun codesStayTextAndNumbersKeepTheirLook() {
        val x = cells(convert(file("a.csv", "cap;prezzo;conto;formula;giorno;tel\n00184;1.234,50;12345678901234567;=1+1;2024-02-29;+39333\n20100;7,00;1;-x;2024-13-01;5\n"), Target.XLSX).single())
        assertEquals("00184", x["A2"])
        assertEquals("#1.234,50", x["B2"])
        assertEquals("#7,00", x["B3"])
        assertEquals("12345678901234567", x["C2"])
        assertEquals("=1+1", x["D2"])
        assertEquals("#2024-02-29", x["E2"])
        assertEquals("2024-13-01", x["E3"])
        assertEquals("+39333", x["F2"])
    }

    @Test fun thousandsAndDecimalsAreToldApartByTheColumn() {
        // la prima colonna si capisce da sola, la seconda ha tutti e due i segni: resta testo
        assertEquals("[\n{\"a\":1234,\"b\":\"1.5\"},\n{\"a\":5.25,\"b\":\"1,5\"}\n]\n", text("a.csv", "a;b\n1.234;1.5\n5,25;1,5\n", Target.JSON))
        assertEquals("[\n{\"a\":1.234},\n{\"a\":2}\n]\n", text("b.csv", "a,b\n1.234,\n2,\n", Target.JSON).replace(",\"b\":null", ""))
        // senza prove 1.234 può essere tutti e due
        assertEquals("[\n{\"a\":\"1.234\",\"b\":\"x\"}\n]\n", text("c.csv", "a;b\n1.234;x\n", Target.JSON))
    }

    @Test fun rowsBecomeObjectsOnlyWithTitles() {
        assertEquals("[\n[1,2],\n[3,4]\n]\n", text("a.csv", "1;2\n3;4\n", Target.JSON))
        assertEquals("[\n{\"n\":\"a \\\"b\\\"; c\\nd\",\"n_2\":true,\"column3\":null}\n]\n", text("b.csv", "n;n;\n\"a \"\"b\"\"; c\nd\";true;\n", Target.JSON))
    }

    @Test fun jsonBecomesColumns() {
        assertEquals("id;who.name;tags;who.age\r\n1;Ada;\"[\"\"x\"\",\"\"y\"\"]\";\r\n2,5;Bo;;30\r\n",
            text("a.json", """[{"id":1,"who":{"name":"Ada"},"tags":["x","y"]},{"id":2.5,"who":{"name":"Bo","age":30},"tags":null}]""", Target.CSV))
        assertEquals("a;b\r\n1;\r\n;=2\r\n", text("b.jsonl", "{\"a\":1}\n\n{\"b\":\"=2\"}\n", Target.CSV))
        assertEquals("1;x\r\n2;\"y;z\"\r\n", text("c.json", "[[1,\"x\"],[2,\"y;z\"]]", Target.CSV))
        val many = convert(file("d.json", """{"users":[{"a":1}],"pets":[{"b":2}],"version":3}"""), Target.CSV)
        assertEquals(listOf("d.csv", "pets.csv", "users.csv"), many.map { it.name })
        assertEquals("[\n  255,\n  0.5,\n  {\n    \"k\": 1\n  }\n]\n", text("e.json5", "[0xFF, .5, {k: +1,}] // fine", Target.JSON))
    }

    @Test fun xmlKeepsAttributesAndLists() {
        val xml = "<shop xmlns=\"u\"><item id=\"7\"><name>Pane</name><price>1.50</price></item><item id=\"08\"><name>Latte</name></item></shop>"
        assertEquals("@id;name;price\r\n7;Pane;1,50\r\n08;Latte;\r\n", text("a.xml", xml, Target.CSV))
        assertTrue("\"@id\": \"08\"" in text("a.xml", xml, Target.JSON))
    }

    @Test fun workbooksGiveTheirValues() {
        val book = Xlsx().apply {
            styles = "<numFmts><numFmt numFmtId=\"170\" formatCode=\"00000\"/></numFmts><cellXfs><xf/><xf numFmtId=\"14\"/><xf numFmtId=\"170\"/><xf numFmtId=\"4\"/><xf numFmtId=\"20\"/></cellXfs>"
        }.sheet("Uno", "<sheetData><row r=\"1\"><c r=\"A1\" s=\"1\"><v>45351</v></c><c r=\"B1\" s=\"2\"><v>184</v></c><c r=\"C1\" s=\"3\"><v>1234.5</v></c><c r=\"D1\" s=\"4\"><v>0.5</v></c><c r=\"E1\"><f>1+1</f></c></row><row r=\"3\"><c r=\"A3\" t=\"b\"><v>1</v></c></row></sheetData>")
            .sheet("Due/x", "<sheetData><row r=\"1\"><c r=\"A1\"><v>9</v></c></row></sheetData>").save()
        val csv = convert(book, Target.CSV)
        assertEquals(listOf("Due_x.csv", "Uno.csv"), csv.map { it.name })
        assertEquals("2024-02-29;00184;1234,5;12:00:00;2\r\n;;;;\r\ntrue;;;;\r\n", csv[1].readText().removePrefix("\uFEFF"))
        val json = convert(book, Target.JSON).single().readText()
        assertTrue(json, json.startsWith("{\n\"Uno\": [\n[\"2024-02-29\",\"00184\",1234.5,\"12:00:00\",2]"))
    }

    @Test fun brokenAndEmptyFilesSayIt() {
        for ((name, text) in listOf("a.json" to "{\"a\":", "b.xml" to "<a><b></a>", "c.csv" to "", "d.json" to "[]", "e.xlsx" to "PK no", "f.jsonl" to "{\"a\":1}\n{oops")) {
            for (t in listOf(Target.XLSX, Target.CSV)) if (t.extension != name.substringAfter('.')) assertThrows(name, UnreadableException::class.java) { convert(file(name, text), t) }
        }
    }

    @Test fun largeFilesStreamAndCanBeCancelled() {
        val source = File(folder.newFolder(), "g.csv")
        source.bufferedWriter().use { w -> w.write("id;testo;valore\n"); repeat(600_000) { w.write("$it;riga numero $it;${it / 10},${it % 10}\n") } }
        val x = convert(source, Target.XLSX).single()
        assertTrue(x.length() > 1_000_000)
        val out = folder.newFolder()
        var steps = 0
        lateinit var p: Progress
        p = Progress { _, _, _ -> if (++steps == 50) p.cancel() }
        assertThrows(CancellationException::class.java) { DataConverter.convert(source, Target.JSON, out, p) }
    }

    /** Lascia i file per i programmi veri in build/convert-samples. */
    @Test fun samplesForOtherPrograms() {
        val out = File("build/convert-samples").apply { mkdirs() }
        val source = file("mix.csv", "cap;prezzo;formula;giorno;ora;strano\n00184;1.234,50;=1+1;2024-02-29;2024-02-29T10:30:15;_x0041_ <&> \u0001 è 😀\n1;-2,00;@x;1999-12-31;;\"due\nrighe\"\n")
        DataConverter.convert(source, Target.XLSX, out, Progress())
        DataConverter.convert(file("nidi.json", """{"utenti":[{"a":1,"b":{"c":"=x"}}],"altro":[{"z":true}],"v":3}"""), Target.XLSX, out, Progress())
        assertEquals(listOf(true, true), listOf("mix.xlsx", "nidi.xlsx").map { File(out, it).length() > 0 })
    }
}
