package net.maxeo.casadoc.cases

import java.io.File
import java.io.RandomAccessFile
import java.io.Writer
import java.util.Base64
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Un file difficile, inventato e sempre uguale. [broken]: rovinato apposta, basta che si apra a metà o lo dica. [outOfMemory]: oggi sul
 * dispositivo finisce la memoria, ed è atteso finché qualcuno non lo sistema.
 */
class HardCase(val name: String, val broken: Boolean = false, val outOfMemory: Boolean = false, private val write: (File) -> Unit) {
    fun file(folder: File): File = File(folder, name).also { if (!it.exists()) write(it) }
}

/**
 * I file difficili per le misure sul PC (HardCasesTest) e sul dispositivo (HardCasesDeviceTest). Si scrivono quando servono, i grandi man mano,
 * così nel repository non c'è nessun file. Quelli di Office vero li fa tools/hard-cases/office.ps1.
 */
object HardCases {
    private const val WORDS = "Parole inventate che servono soltanto a riempire la riga e ad andare a capo, senza dire niente di importante"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    val all: List<HardCase> by lazy {
        val whole = listOf(
            HardCase("word-long.docx") { word(it, 15_000) },
            HardCase("word-endless.docx") { word(it, 60_000) },
            HardCase("word-nested.docx") { nested(it) },
            HardCase("excel-large.xlsx") { excel(it, 250_000) },
            HardCase("excel-endless.xlsx") { excel(it, 450_000) },
            HardCase("calc-large.ods") { calc(it, 250_000) },
            HardCase("table-large.csv") { f -> text(f) { w -> for (r in 1..300_000) w.write("$r;Articolo $r;${r * 0.25};\"testo; con separatore\";2026-12-${10 + r % 20}\n") } },
            HardCase("writer-long.odt") { writer(it, 15_000) },
            HardCase("slides-many.pptx") { slides(it, 400) },
            HardCase("impress-many.odp") { impress(it, 400) },
            HardCase("book-many.epub") { book(it, 800, 60) },
            HardCase("book-one-chapter.epub") { book(it, 1, 45_000) },
            HardCase("mail-large.eml") { mail(it, 40, 1 shl 20) },
            HardCase("mail-charsets.eml") { mail(it, 1, 2000) },
            HardCase("pdf-form.pdf") { HardPdf.form(it) },
            HardCase("pdf-layers.pdf") { HardPdf.layers(it) },
            HardCase("pdf-fonts.pdf") { HardPdf.fonts(it) },
            HardCase("pdf-turned.pdf") { HardPdf.turned(it) },
            HardCase("pdf-pages.pdf") { HardPdf.pages(it, 5000) },
        )
        // tagliati a metà e, a parte, con un pezzo di dati a caso nel mezzo
        val small = listOf<Pair<String, (File) -> Unit>>(
            "docx" to { f -> word(f, 300) }, "xlsx" to { f -> excel(f, 500) }, "ods" to { f -> calc(f, 500) }, "odt" to { f -> writer(f, 300) }, "pptx" to { f -> slides(f, 5) },
            "odp" to { f -> impress(f, 5) }, "epub" to { f -> book(f, 5, 20) }, "eml" to { f -> mail(f, 3, 5000) }, "pdf" to { f -> HardPdf.pages(f, 20) },
        )
        whole + small.flatMap { (type, write) ->
            listOf(
                HardCase("cut.$type", true) { f -> write(f); RandomAccessFile(f, "rw").use { it.setLength(it.length() / 2) } },
                HardCase("spoiled.$type", true) { f ->
                    write(f)
                    RandomAccessFile(f, "rw").use { it.seek(it.length() / 3); it.write(ByteArray(300).also(Random(7)::nextBytes)) }
                },
            )
        }
    }

    // ---------------------------------------------------------------- grandi

    /**
     * I file molto grandi: sul PC durerebbero troppo, quindi HardCasesTest non li scrive e HardCasesDeviceTest li apre solo con `-e large 1`.
     * Testi, tabelle e documenti sono fatti come quelli di tools/large-files/gen.py; l'ultima riga (o pagina) contiene «zafferano».
     */
    val large: List<HardCase> by lazy {
        listOf(
            HardCase("pdf-pages-long.pdf") { HardPdf.pages(it, 20_000, long = true) },
            HardCase("text-long.txt") { longText(it, 60) },
            HardCase("text-one-line.txt") { oneLine(it, 20) },
            HardCase("table-wide.csv") { wideTable(it, 20_000, 300) },
            HardCase("excel-many.xlsx") { manyCells(it, 1_000_000) },
            // Blocco 7 del piano sui file grandi: l'albero di tutto il documento non sta in memoria
            HardCase("word-huge.docx", outOfMemory = true) { hugeDocument(it, 400_000) },
            HardCase("notes-long.md") { longNotes(it, 20) },
            HardCase("zip-many.zip") { manyEntries(it, 60_000) },
        )
    }

    private val SOME = "casa documento bolletta ricevuta contratto garanzia scadenza pagamento fattura numero importo totale cliente indirizzo telefono nota allegato pagina archivio lettera".split(' ')

    private fun sentence(i: Int, count: Int = 12) = (0 until count).joinToString(" ") { SOME[(i * 7 + it * 3) % SOME.size] }

    /** Scrive le righe date da [line] finché il file non arriva a [megabytes] MB, poi [last]. */
    private fun upTo(file: File, megabytes: Int, last: String, line: (Int) -> String) = text(file) { w ->
        var written = 0L
        var i = 0
        while (written < megabytes.toLong() shl 20) {
            val next = line(i++)
            w.write(next)
            written += next.toByteArray().size
        }
        w.write(last)
    }

    private fun longText(file: File, megabytes: Int) = upTo(file, megabytes, "ultima riga con zafferano\n") { "${it.toString().padStart(9, '0')} ${sentence(it)} è già così\n" }

    private fun oneLine(file: File, megabytes: Int) = text(file) { w ->
        val chunk = (sentence(3, 2000) + " ").repeat(8)
        repeat((megabytes shl 20) / chunk.length) { w.write(chunk) }
        w.write("zafferano")
    }

    private fun longNotes(file: File, megabytes: Int) = upTo(file, megabytes, "Fine con zafferano.\n") {
        "## Capitolo $it\n\n${sentence(it, 60)}.\n\n- ${sentence(it + 1, 6)}\n- **${sentence(it + 2, 4)}**\n\n| a | b |\n|---|---|\n| $it | ${it * 2} |\n\n"
    }

    private fun wideTable(file: File, rows: Int, columns: Int) = text(file) { w ->
        w.write((listOf("Numero", "Voce", "Importo", "Data") + (5..columns).map { "Colonna $it" }).joinToString(";", postfix = "\n"))
        for (r in 1..rows) {
            w.write("$r;${SOME[r % 20]} $r;${"%.2f".format(java.util.Locale.ROOT, r * 0.25)};2026-${(1 + r % 12).toString().padStart(2, '0')}-${(1 + r % 28).toString().padStart(2, '0')}")
            for (c in 5..columns) w.write(";${SOME[(r + c) % 20]}")
            w.write("\n")
        }
        w.write("0;zafferano;0;2026-01-01\n")
    }

    /** Dieci colonne: le prime due con testi condivisi tutti diversi, le altre numeri. */
    private fun manyCells(file: File, rows: Int) = zip(file) {
        val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$R\""
        put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            listOf("workbook" to "sheet.main", "sheet" to "worksheet", "styles" to "styles", "strings" to "sharedStrings").joinToString("") { (n, t) -> "<Override PartName=\"/xl/$n.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.$t+xml\"/>" } + "</Types>")
        put("_rels/.rels", relationships(Triple("r1", "officeDocument", "xl/workbook.xml")))
        put("xl/_rels/workbook.xml.rels", relationships(Triple("r1", "worksheet", "sheet.xml"), Triple("r2", "styles", "styles.xml"), Triple("r3", "sharedStrings", "strings.xml")))
        put("xl/workbook.xml", "<workbook $ns><sheets><sheet name=\"Dati\" sheetId=\"1\" r:id=\"r1\"/></sheets></workbook>")
        put("xl/styles.xml", "<styleSheet $ns><fonts><font/></fonts><fills><fill/></fills><borders><border/></borders><cellStyleXfs><xf/></cellStyleXfs><cellXfs><xf/></cellXfs></styleSheet>")
        put("xl/strings.xml") { w ->
            w.write("<sst $ns>")
            for (i in 0 until rows * 2) w.write("<si><t>${SOME[i % 20]} $i</t></si>")
            w.write("</sst>")
        }
        put("xl/sheet.xml") { w ->
            w.write("<worksheet $ns><sheetData>")
            for (r in 1..rows) {
                w.write("<row r=\"$r\"><c r=\"A$r\" t=\"s\"><v>${r * 2 - 2}</v></c><c r=\"B$r\" t=\"s\"><v>${r * 2 - 1}</v></c>")
                for (c in 'C'..'J') w.write("<c r=\"$c$r\"><v>${r.toLong() * (c - 'A' + 1) * 0.5}</v></c>")
                w.write("</row>")
            }
            w.write("</sheetData></worksheet>")
        }
    }

    private fun hugeDocument(file: File, paragraphs: Int) = docx(file) { w ->
        for (i in 0 until paragraphs) w.write("<w:p><w:r><w:t>$i ${sentence(i, 40)}.</w:t></w:r></w:p>")
        w.write("<w:p><w:r><w:t>zafferano</w:t></w:r></w:p>")
    }

    private fun manyEntries(file: File, entries: Int) = zip(file) {
        for (i in 0 until entries) {
            put("cartella${(i / 1000).toString().padStart(4, '0')}/sotto${i % 1000 / 100}/file${i.toString().padStart(7, '0')}.txt", "file $i\n")
        }
        put("zafferano.txt", "ultimo\n")
    }

    // ---------------------------------------------------------------- file

    private fun text(file: File, write: (Writer) -> Unit) = file.outputStream().bufferedWriter().use(write)

    private class Zip(private val out: ZipOutputStream) {
        fun put(name: String, bytes: ByteArray) {
            out.putNextEntry(ZipEntry(name))
            out.write(bytes)
        }

        fun put(name: String, write: (Writer) -> Unit) {
            out.putNextEntry(ZipEntry(name))
            out.bufferedWriter().let { write(it); it.flush() }
        }

        fun put(name: String, text: String) = put(name, text.toByteArray())
    }

    private fun zip(file: File, write: Zip.() -> Unit) = ZipOutputStream(file.outputStream().buffered()).use { Zip(it).write() }

    /** Un PNG di [width]×[height] punti, a fasce colorate. */
    private fun picture(width: Int, height: Int, seed: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val data = java.io.DataOutputStream(out)
        fun chunk(type: String, bytes: ByteArray) {
            data.writeInt(bytes.size)
            val all = type.toByteArray() + bytes
            data.write(all)
            data.writeInt(CRC32().apply { update(all) }.value.toInt())
        }
        data.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk("IHDR", java.nio.ByteBuffer.allocate(13).putInt(width).putInt(height).put(8).put(2).array())
        val rows = ByteArray(height * (1 + width * 3))
        for (y in 0 until height) for (x in 0 until width * 3) rows[y * (1 + width * 3) + 1 + x] = ((x / 3 / 40 * 30 + y / 30 * 20 + seed * 37 * (x % 3 + 1)) and 255).toByte()
        val packed = ByteArray(rows.size + 1000)
        val size = Deflater().run { setInput(rows); finish(); deflate(packed).also { end() } }
        chunk("IDAT", packed.copyOf(size))
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun relationships(vararg all: Triple<String, String, String>) = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        all.joinToString("") { (id, type, target) -> "<Relationship Id=\"$id\" Type=\"$R/$type\" Target=\"$target\"/>" } + "</Relationships>"

    // ---------------------------------------------------------------- Office

    private const val W = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"$R\""

    private fun docx(file: File, more: Zip.() -> Unit = {}, relations: Array<Triple<String, String, String>> = emptyArray(), body: (Writer) -> Unit) = zip(file) {
        put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/footnotes.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footnotes+xml\"/></Types>")
        put("_rels/.rels", relationships(Triple("r1", "officeDocument", "word/document.xml")))
        put("word/_rels/document.xml.rels", relationships(*relations))
        put("word/document.xml") { w ->
            w.write("<w:document $W><w:body>")
            body(w)
            w.write("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr></w:body></w:document>")
        }
        more()
    }

    private fun run(text: String, look: String = "") = "<w:r><w:rPr>$look</w:rPr><w:t xml:space=\"preserve\">$text</w:t></w:r>"

    /** Un documento lungo: titoli, parole in tanti pezzi, una nota ogni dieci paragrafi, una tabella ogni cento. */
    private fun word(file: File, paragraphs: Int) = docx(file, {
        put("word/footnotes.xml") { w ->
            w.write("<w:footnotes $W>")
            for (n in 1..paragraphs / 10) w.write("<w:footnote w:id=\"$n\"><w:p>${run("Nota $n. $WORDS")}</w:p></w:footnote>")
            w.write("</w:footnotes>")
        }
    }, arrayOf(Triple("r1", "footnotes", "footnotes.xml"))) { w ->
        for (n in 1..paragraphs) {
            if (n % 100 == 0) w.write("<w:tbl><w:tblPr/><w:tblGrid><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"3000\"/></w:tblGrid>" + "<w:tr><w:tc><w:p>${run("Voce")}</w:p></w:tc><w:tc><w:p>${run("$n")}</w:p></w:tc></w:tr>".repeat(5) + "</w:tbl>")
            w.write("<w:p><w:pPr>${if (n % 50 == 1) "<w:outlineLvl w:val=\"0\"/>" else ""}</w:pPr>${run("$n. ")}${run(WORDS, "<w:i/>")}${run(". ")}${run(WORDS, "<w:color w:val=\"335577\"/>")}")
            if (n % 10 == 0) w.write("<w:r><w:footnoteReference w:id=\"${n / 10}\"/></w:r>")
            w.write("</w:p>")
        }
    }

    /** Trenta tabelle una dentro l'altra. */
    private fun nested(file: File) = docx(file) { w ->
        w.write("<w:p>${run("Tabelle una dentro l'altra")}</w:p>")
        repeat(30) { w.write("<w:tbl><w:tblPr><w:tblBorders><w:top w:val=\"single\" w:sz=\"4\"/><w:left w:val=\"single\" w:sz=\"4\"/><w:bottom w:val=\"single\" w:sz=\"4\"/><w:right w:val=\"single\" w:sz=\"4\"/></w:tblBorders></w:tblPr><w:tblGrid><w:gridCol w:w=\"${9000 - it * 200}\"/></w:tblGrid><w:tr><w:tc><w:p>${run("Livello ${it + 1}")}</w:p>") }
        repeat(30) { w.write("<w:p/></w:tc></w:tr></w:tbl>") }
        w.write("<w:p>${run("Fine")}</w:p>")
    }

    /** Sei celle a riga: numero, testo sempre diverso, testo ripetuto, prezzo, formula, data. */
    private fun excel(file: File, rows: Int) = zip(file) {
        val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$R\""
        put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            listOf("workbook" to "sheet.main", "sheet" to "worksheet", "styles" to "styles", "strings" to "sharedStrings").joinToString("") { (n, t) -> "<Override PartName=\"/xl/$n.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.$t+xml\"/>" } + "</Types>")
        put("_rels/.rels", relationships(Triple("r1", "officeDocument", "xl/workbook.xml")))
        put("xl/_rels/workbook.xml.rels", relationships(Triple("r1", "worksheet", "sheet.xml"), Triple("r2", "styles", "styles.xml"), Triple("r3", "sharedStrings", "strings.xml")))
        put("xl/workbook.xml", "<workbook $ns><sheets><sheet name=\"Dati\" sheetId=\"1\" r:id=\"r1\"/></sheets></workbook>")
        put("xl/styles.xml", "<styleSheet $ns><fonts><font/></fonts><fills><fill/></fills><borders><border/></borders><cellStyleXfs><xf/></cellStyleXfs><cellXfs><xf/><xf numFmtId=\"4\" applyNumberFormat=\"1\"/><xf numFmtId=\"14\" applyNumberFormat=\"1\"/></cellXfs></styleSheet>")
        put("xl/strings.xml") { w ->
            w.write("<sst $ns>")
            for (s in 0 until 50) w.write("<si><t>Categoria $s</t></si>")
            for (r in 1..rows) w.write("<si><t>Articolo inventato numero $r</t></si>")
            w.write("</sst>")
        }
        put("xl/sheet.xml") { w ->
            w.write("<worksheet $ns><sheetData>")
            for (r in 1..rows) w.write("<row r=\"$r\"><c r=\"A$r\"><v>$r</v></c><c r=\"B$r\" t=\"s\"><v>${49 + r}</v></c><c r=\"C$r\" t=\"s\"><v>${r % 50}</v></c><c r=\"D$r\" s=\"1\"><v>${r * 0.25}</v></c><c r=\"E$r\" s=\"1\"><f>D$r*2</f><v>${r * 0.5}</v></c><c r=\"F$r\" s=\"2\"><v>${40000 + r % 7000}</v></c></row>")
            w.write("</sheetData></worksheet>")
        }
    }

    private const val A = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$R\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""

    /** Dodici forme e una fotografia per slide. */
    private fun slides(file: File, count: Int) = zip(file) {
        put("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"xml\" ContentType=\"application/xml\"/></Types>")
        put("_rels/.rels", relationships(Triple("r1", "officeDocument", "ppt/presentation.xml")))
        put("ppt/presentation.xml", "<p:presentation $A><p:sldIdLst>${(1..count).joinToString("") { "<p:sldId id=\"${255 + it}\" r:id=\"s$it\"/>" }}</p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/></p:presentation>")
        put("ppt/_rels/presentation.xml.rels", relationships(*Array(count) { Triple("s${it + 1}", "slide", "slides/slide${it + 1}.xml") }))
        for (n in 1..count) {
            fun place(x: Int, y: Int, w: Int, h: Int) = "<a:xfrm><a:off x=\"${x * 9525}\" y=\"${y * 9525}\"/><a:ext cx=\"${w * 9525}\" cy=\"${h * 9525}\"/></a:xfrm>"
            put("ppt/slides/slide$n.xml") { w ->
                w.write("<p:sld $A><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/></p:nvGrpSpPr><p:grpSpPr/>")
                repeat(12) { i -> w.write("<p:sp><p:nvSpPr><p:cNvPr id=\"${i + 2}\" name=\"s\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>${place(20 + i % 4 * 235, 20 + i / 4 * 130, 220, 110)}<a:prstGeom prst=\"roundRect\"/><a:solidFill><a:srgbClr val=\"%02X99CC\"/></a:solidFill></p:spPr><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr sz=\"1400\"/><a:t>Slide $n, forma ${i + 1}</a:t></a:r></a:p></p:txBody></p:sp>".format(java.util.Locale.ROOT, 40 + i * 15)) }
                w.write("<p:pic><p:nvPicPr><p:cNvPr id=\"30\" name=\"i\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"i\"/></p:blipFill><p:spPr>${place(300, 430, 360, 240)}</p:spPr></p:pic></p:spTree></p:cSld></p:sld>")
            }
            put("ppt/slides/_rels/slide$n.xml.rels", relationships(Triple("i", "image", "../media/$n.png")))
            put("ppt/media/$n.png", picture(600, 400, n))
        }
    }

    // ---------------------------------------------------------------- OpenDocument

    private val O = listOf("office", "style", "text", "table", "presentation").joinToString(" ") { "xmlns:$it=\"urn:oasis:names:tc:opendocument:xmlns:$it:1.0\"" } + " xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\"" +
        " xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\" xmlns:xlink=\"http://www.w3.org/1999/xlink\""

    private fun open(file: File, type: String, styles: String, more: Zip.() -> Unit = {}, body: (Writer) -> Unit) = zip(file) {
        put("mimetype", "application/vnd.oasis.opendocument.$type")
        put("styles.xml", "<office:document-styles $O>$styles</office:document-styles>")
        put("content.xml") { w ->
            w.write("<office:document-content $O><office:automatic-styles><style:style style:name=\"i\" style:family=\"text\"><style:text-properties fo:font-style=\"italic\"/></style:style></office:automatic-styles><office:body><office:$type>")
            body(w)
            w.write("</office:$type></office:body></office:document-content>")
        }
        more()
    }

    private fun writer(file: File, paragraphs: Int) = open(file, "text", "") { w ->
        for (n in 1..paragraphs) {
            if (n % 100 == 0) w.write("<table:table><table:table-column table:number-columns-repeated=\"2\"/>" + "<table:table-row><table:table-cell><text:p>Voce</text:p></table:table-cell><table:table-cell><text:p>$n</text:p></table:table-cell></table:table-row>".repeat(5) + "</table:table>")
            w.write("<text:p>$n. <text:span text:style-name=\"i\">$WORDS</text:span>. $WORDS")
            if (n % 10 == 0) w.write("<text:note text:note-class=\"footnote\"><text:note-citation>${n / 10}</text:note-citation><text:note-body><text:p>Nota ${n / 10}. $WORDS</text:p></text:note-body></text:note>")
            w.write("</text:p>")
        }
    }

    private fun calc(file: File, rows: Int) = open(file, "spreadsheet", "") { w ->
        w.write("<table:table table:name=\"Dati\">")
        for (r in 1..rows) w.write("<table:table-row><table:table-cell office:value-type=\"float\" office:value=\"$r\"><text:p>$r</text:p></table:table-cell><table:table-cell office:value-type=\"string\"><text:p>Articolo inventato numero $r</text:p></table:table-cell>" +
            "<table:table-cell office:value-type=\"string\"><text:p>Categoria ${r % 50}</text:p></table:table-cell><table:table-cell office:value-type=\"float\" office:value=\"${r * 0.25}\"><text:p>${r * 0.25}</text:p></table:table-cell><table:table-cell office:value-type=\"date\" office:date-value=\"2026-12-${10 + r % 20}\"><text:p>x</text:p></table:table-cell></table:table-row>")
        w.write("</table:table>")
    }

    private fun impress(file: File, count: Int) = open(file, "presentation", "<office:automatic-styles><style:page-layout style:name=\"PM\"><style:page-layout-properties fo:page-width=\"25.4cm\" fo:page-height=\"19.05cm\"/></style:page-layout></office:automatic-styles><office:master-styles><style:master-page style:name=\"Base\" style:page-layout-name=\"PM\"/></office:master-styles>",
        { for (n in 1..count) put("Pictures/$n.png", picture(600, 400, n)) }) { w ->
        for (n in 1..count) {
            w.write("<draw:page draw:name=\"p$n\" draw:master-page-name=\"Base\">")
            repeat(12) { i -> w.write("<draw:frame svg:x=\"${1 + i % 4 * 6}cm\" svg:y=\"${1 + i / 4 * 3}cm\" svg:width=\"5cm\" svg:height=\"2cm\"><draw:text-box><text:p>Slide $n, forma ${i + 1}</text:p></draw:text-box></draw:frame>") }
            w.write("<draw:frame svg:x=\"8cm\" svg:y=\"11cm\" svg:width=\"9cm\" svg:height=\"6cm\"><draw:image xlink:href=\"Pictures/$n.png\"/></draw:frame></draw:page>")
        }
    }

    // ---------------------------------------------------------------- libri ed email

    private fun book(file: File, chapters: Int, paragraphs: Int) = zip(file) {
        put("mimetype", "application/epub+zip")
        put("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"OPS/book.opf\"/></rootfiles></container>")
        put("OPS/book.opf", "<package unique-identifier=\"i\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><metadata><dc:identifier id=\"i\">urn:inventato</dc:identifier><dc:title>Libro inventato</dc:title><dc:language>it</dc:language></metadata><manifest>" +
            "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>${(1..chapters).joinToString("") { "<item id=\"c$it\" href=\"c$it.xhtml\" media-type=\"application/xhtml+xml\"/>" }}</manifest><spine>${(1..chapters).joinToString("") { "<itemref idref=\"c$it\"/>" }}</spine></package>")
        put("OPS/nav.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><body><nav epub:type=\"toc\"><ol>${(1..chapters).joinToString("") { "<li><a href=\"c$it.xhtml\">Capitolo $it</a></li>" }}</ol></nav></body></html>")
        put("OPS/s.css", "p{text-indent:1.5em;margin:0} .v{font-style:italic;margin-left:2em} ruby rt{font-size:50%}")
        put("OPS/f.png", picture(800, 500, 3))
        for (c in 1..chapters) put("OPS/c$c.xhtml") { w ->
            w.write("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>$c</title><link rel=\"stylesheet\" href=\"s.css\"/></head><body><h1>Capitolo $c</h1><p><img src=\"f.png\" alt=\"Fasce\"/></p>")
            for (p in 1..paragraphs) w.write("<p${if (p % 7 == 0) " class=\"v\"" else ""}>$WORDS, <b>grassetto</b> e <i>corsivo</i>; <ruby>日本<rt>にほん</rt></ruby> $p.</p>\n")
            w.write("<table border=\"1\"><tr><td>Uno</td><td rowspan=\"2\">Due</td></tr><tr><td>Tre</td></tr></table></body></html>")
        }
    }

    /** Testo e HTML, un'immagine nel corpo, un'email dentro l'email, nomi e testi in codifiche diverse, [count] allegati di [size] byte. */
    private fun mail(file: File, count: Int, size: Int) = file.outputStream().buffered().use { out ->
        fun put(text: String, charset: String = "UTF-8") = out.write(text.replace("\r\n", "\n").replace("\n", "\r\n").plus("\r\n").toByteArray(charset(charset)))
        val base64 = Base64.getMimeEncoder()
        put("""
            From: =?ISO-8859-1?Q?Persona_Inventata_=E8?= <uno@esempio.invalid>
            To: =?UTF-8?B?${Base64.getEncoder().encodeToString("日本語の人".toByteArray())}?= <due@esempio.invalid>
            Subject: =?koi8-r?B?${Base64.getEncoder().encodeToString("Привет".toByteArray(charset("KOI8-R")))}?= =?UTF-8?Q?_e_citt=C3=A0?=
            Date: Sun, 27 Dec 2026 10:00:00 +0100
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="fuori"

            --fuori
            Content-Type: multipart/related; boundary="dentro"

            --dentro
            Content-Type: text/html; charset=windows-1252
            Content-Transfer-Encoding: 8bit
        """.trimIndent())
        put("\r\n<html><body><h2>Prezzo: 10 € — “tra virgolette”</h2><table width=\"600\" bgcolor=\"#eeeeee\"><tr><td><img src=\"cid:figura\" width=\"200\"></td><td><table border=\"1\"><tr><td>Perché</td><td>così</td></tr></table></td></tr></table><blockquote>Testo citato</blockquote><script>male()</script></body></html>", "windows-1252")
        put("--dentro\r\nContent-Type: image/png\r\nContent-ID: <figura>\r\nContent-Transfer-Encoding: base64\r\n")
        put(base64.encodeToString(picture(400, 250, 5)))
        put("--dentro--\r\n--fuori\r\nContent-Type: message/rfc822\r\n\r\nFrom: tre@esempio.invalid\r\nSubject: Inoltrata\r\nContent-Type: text/plain; charset=iso-2022-jp\r\n")
        put("日本語のメール", "ISO-2022-JP")
        val bytes = ByteArray(size).also(Random(3)::nextBytes)
        val encoded = base64.encodeToString(bytes)
        for (n in 1..count) {
            put("--fuori\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename*=UTF-8''allegato%20${n}%20%C3%A8.bin\r\nContent-Transfer-Encoding: base64\r\n")
            put(encoded)
        }
        put("--fuori--")
    }
}
