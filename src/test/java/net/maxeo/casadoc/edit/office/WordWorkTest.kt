package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.view.word.DocxBuilder
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.LETTER
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.cell
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.field
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.paragraph
import net.maxeo.casadoc.view.word.WordReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WordWorkTest {
    private val part = "word/document.xml"

    /** I nomi dei paragrafi come li dà la pagina. */
    private fun ids(e: Edited): List<String> {
        val copy = java.io.File.createTempFile("pagina", ".docx").apply { deleteOnExit() }
        e.work.build(copy, checked = false)
        return WordReader.open(copy, copy.name, marked = true).use { p -> Regex("data-p=\"(-?\\d+)\"").findAll(p.html(0)).map { it.groupValues[1] }.toList() }
    }

    /** Il corpo dopo aver scritto [text] nel paragrafo [at]. */
    private fun changed(body: String, text: String, at: Int = 0): String = Edited(DocxBuilder(body).save()).use { e ->
        val id = ids(e)[at]
        assertNull("${e.work.choose(id).problem}", e.work.choose(id).problem)
        e.work.type(id, text)
        assertEquals(text, e.work.choose(id).text)
        e.text(part).substringAfter("<w:body>").substringBefore(LETTER)
    }

    private fun run(text: String, format: String = "") = "<w:r>${if (format.isEmpty()) "" else "<w:rPr>$format</w:rPr>"}<w:t>$text</w:t></w:r>"

    @Test fun oneWord() {
        val body = paragraph("Il gatto dorme.") + paragraph("Il cane abbaia.")
        assertEquals(body.replace("gatto", "topo"), changed(body, "Il topo dorme."))
    }

    @Test fun splitRunsKeepTheirFormat() {
        val body = "<w:p>${run("Buon", "<w:b/>")}<w:proofErr w:type=\"spellStart\"/>${run("giorno a", "<w:i/>")}${run("tutti", "<w:u/>")}</w:p>"
        assertEquals(body.replace(">tutti<", ">voi<"), changed(body, "Buongiorno avoi"))
        // quello che si aggiunge sta con la lettera prima
        assertEquals(body.replace(">Buon<", ">Buono<"), changed(body, "Buonogiorno atutti"))
        // un tratto di cui non resta niente se ne va
        assertEquals("<w:p>${run("Buon", "<w:b/>")}<w:proofErr w:type=\"spellStart\"/>${run("tutti", "<w:u/>")}</w:p>", changed(body, "Buontutti"))
    }

    @Test fun spacesTabsAndBreaks() {
        assertEquals("<w:p><w:r><w:t xml:space=\"preserve\">a </w:t></w:r></w:p>", changed("<w:p>${run("a")}</w:p>", "a "))
        assertEquals("<w:p><w:r><w:t>a</w:t><w:tab/><w:t>b</w:t><w:br/><w:t>c</w:t></w:r></w:p>", changed("<w:p>${run("a")}</w:p>", "a\tb\nc"))
        val body = "<w:p><w:r><w:t>uno</w:t><w:tab/><w:t>due</w:t><w:br/><w:t>tre</w:t></w:r></w:p>"
        assertEquals(body.replace("due", "2"), changed(body, "uno\t2\ntre"))
        assertEquals("<w:p><w:r><w:t>uno</w:t><w:t>due</w:t><w:br/><w:t>tre</w:t></w:r></w:p>", changed(body, "unodue\ntre"))
    }

    @Test fun emojiAsianTextAndEntities() {
        val body = paragraph("Ciao 👩‍👩‍👧 日本語のテキスト &amp; altro")
        assertEquals(body.replace("👩‍👩‍👧", "👨‍🚀").replace("日本語", "中文"), changed(body, "Ciao 👨‍🚀 中文のテキスト & altro"))
        assertEquals(body.replace("altro", "a &lt; b"), changed(body, "Ciao 👩‍👩‍👧 日本語のテキスト & a < b"))
    }

    @Test fun emptyParagraphs() {
        assertEquals("<w:p><w:r><w:t>ora sì</w:t></w:r></w:p>", changed("<w:p/>", "ora sì"))
        assertEquals("<w:p><w:pPr><w:rPr><w:b/></w:rPr></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>x</w:t></w:r></w:p>", changed("<w:p><w:pPr><w:rPr><w:b/></w:rPr></w:pPr></w:p>", "x"))
        // svuotato e riscritto, il formato resta
        Edited(DocxBuilder("<w:p>${run("via", "<w:b/>")}</w:p>").save()).use { e ->
            val id = ids(e)[0]
            e.work.type(id, "")
            e.work.settle()
            e.work.type(id, "nuovo")
            assertTrue(e.text(part).contains(run("nuovo", "<w:b/>")))
        }
    }

    @Test fun tablesListsAndHeadings() {
        val table = "<w:tbl><w:tr>${cell("a")}${cell("b")}</w:tr></w:tbl>"
        val body = paragraph("Titolo", "<w:pStyle w:val=\"Heading1\"/>") + table + paragraph("voce", "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>")
        assertEquals(body.replace(">b<", ">B!<"), changed(body, "B!", at = 2))
        assertEquals(body.replace("Titolo", "Titolone"), changed(body, "Titolone"))
        assertEquals(body.replace("voce", "voci"), changed(body, "voci", at = 3))
    }

    @Test fun linksAreNotStretched() {
        val link = "<w:hyperlink r:id=\"l\">${run("qui")}</w:hyperlink>"
        Edited(DocxBuilder("<w:p><w:r><w:t xml:space=\"preserve\">Vai </w:t></w:r>$link</w:p>").link("l", "https://example.com").save()).use { e ->
            val id = ids(e)[0]
            e.work.type(id, "Vai qui ora")
            assertTrue(e.text(part).contains("$link<w:r><w:t xml:space=\"preserve\"> ora</w:t></w:r>"))
            e.work.type(id, "Vai qua")
            assertTrue(e.text(part).contains(link.replace("qui", "qua")))
        }
    }

    @Test fun fixedPiecesStay() {
        val picture = "<w:r><w:drawing><x/></w:drawing></w:r>"
        val body = "<w:p>${run("Prima")}$picture${run("dopo")}<w:r><w:footnoteReference w:id=\"2\"/></w:r></w:p>"
        assertEquals(body.replace("dopo", "poi"), changed(body, "Prima${RunText.FIXED}poi${RunText.FIXED}"))
        val date = "<w:p>${run("Oggi")}${field("DATE", "ieri")}${run("fine")}</w:p>"
        assertEquals(date.replace("fine", "stop"), changed(date, "Oggi${RunText.FIXED}stop"))
        val math = "<w:p>${run("Vale")}<m:oMath><m:r><m:t>x</m:t></m:r></m:oMath></w:p>"
        assertEquals(math.replace("Vale", "Fa"), changed(math, "Fa${RunText.FIXED}"))
        assertEquals("<w:p>${run("Vale")}<m:oMath><m:r><m:t>x</m:t></m:r></m:oMath>${run("ok")}</w:p>", changed(math, "Vale${RunText.FIXED}ok"))
    }

    @Test fun protectedParagraphs() {
        val body = "<w:p><w:ins w:id=\"1\">${run("nuovo")}</w:ins></w:p>" + "<w:sdt><w:sdtContent>${paragraph("campo")}</w:sdtContent></w:sdt>" +
            "<w:p><w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText>TOC</w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>${run("Indice")}</w:p>" +
            paragraph("ancora indice") + "<w:p><w:r><w:fldChar w:fldCharType=\"end\"/></w:r></w:p>"
        Edited(DocxBuilder(body).save()).use { e ->
            val problems = ids(e).map { e.work.choose(it).problem?.let { p -> listOf(R.string.officeedit_revisions, R.string.officeedit_control, R.string.officeedit_field).first { id -> net.maxeo.casadoc.l10n.UiText(id) == p } } }
            assertEquals(listOf(R.string.officeedit_revisions, R.string.officeedit_control, R.string.officeedit_field, R.string.officeedit_field, R.string.officeedit_field), problems)
        }
    }

    @Test fun addAndDelete() {
        val body = paragraph("uno", "<w:jc w:val=\"center\"/>") + paragraph("due")
        Edited(DocxBuilder(body).save()).use { e ->
            val work = e.work as WordWork
            val added = work.addAfter(ids(e)[0])
            assertEquals(ids(e)[1], added)
            work.type(added, "mezzo")
            assertTrue(e.text(part).contains(paragraph("uno", "<w:jc w:val=\"center\"/>") + "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:t>mezzo</w:t></w:r></w:p>"))
            work.delete(ids(e)[2])
            assertFalse("due" in e.text(part))
            repeat(3) { assertNotNull(work.move(back = true)) }
            assertNull(work.move(back = true))
            Edited.same(e.file, e.saved())
            repeat(3) { work.move(back = false) }
            assertTrue("mezzo" in e.text(part) && "due" !in e.text(part))
        }
        // l'ultimo di una cella, e quello che chiude una sezione, servono
        Edited(DocxBuilder("<w:tbl><w:tr>${cell("a")}</w:tr></w:tbl>" + DocxBuilder.section().replace("</w:p>", "${run("sezione")}</w:p>") + paragraph("fine") + paragraph("fine")).save()).use { e ->
            assertEquals(listOf(false, false, true, true), ids(e).map { e.work.choose(it).canDelete })
            (e.work as WordWork).addAfter(ids(e)[1])
            assertEquals(1, Regex("<w:sectPr>").findAll(e.text(part).substringBefore("fine")).count())
        }
    }

    @Test fun aHeadingIsFollowedByText() {
        val file = DocxBuilder(paragraph("Titolo", "<w:pStyle w:val=\"H\"/>")).part("styles", "<w:style w:type=\"paragraph\" w:styleId=\"H\"><w:next w:val=\"N\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"N\"/>").save()
        Edited(file).use { e ->
            (e.work as WordWork).addAfter(ids(e)[0])
            assertTrue(e.text(part).contains("<w:p><w:pPr><w:pStyle w:val=\"N\"/></w:pPr></w:p>"))
        }
    }

    @Test fun refusedFiles() {
        val file = DocxBuilder(paragraph("x")).save()
        Edited.refused(R.string.officeedit_macros) { OfficeWork.open(file, "prova.docm") }
        Edited.refused(R.string.officeedit_macros) { OfficeWork.open(Edited.with(file, "word/vbaProject.bin" to "x"), "a.docx") }
        Edited.refused(R.string.officeedit_signed) { OfficeWork.open(Edited.with(file, "_xmlsignatures/sig1.xml" to "<x/>"), "a.docx") }
        Edited.refused(R.string.officeedit_protected) { OfficeWork.open(DocxBuilder(paragraph("x")).part("settings", "<w:documentProtection w:edit=\"readOnly\" w:enforcement=\"1\"/>").save(), "a.docx") }
        Edited.refused(R.string.officeedit_unusual) { OfficeWork.open(Edited.with(file, part to String(Edited.entries(file).getValue(part)).let { "<!DOCTYPE x>$it" }), "a.docx").use { it.choose("2") } }
        OfficeWork.open(DocxBuilder(paragraph("x")).part("settings", "<w:trackRevisions/>").save(), "a.docx").use { assertNotNull(it.note) }
    }

    @Test fun headersCannotBeTouched() {
        Edited(DocxBuilder(paragraph("corpo"), LETTER.replace("<w:sectPr>", "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"h\"/>")).part("header", paragraph("testata"), "h").save()).use { e ->
            assertTrue("-1" in ids(e))
            assertNotNull(e.work.choose("-1").problem)
        }
    }

    /** Tanti cambi a caso: il testo è quello scritto, i pezzi fissi restano, e annullando tutto si torna agli stessi byte. */
    @Test fun randomEdits() {
        val random = Random(7)
        val alphabet = listOf("a", "b", " ", "è", "👍", "漢", "\t", "\n", "<", "&")
        fun words(n: Int) = (0 until random.nextInt(n)).joinToString("") { alphabet.random(random) }
        fun piece(): String = when (random.nextInt(8)) {
            0 -> "<w:r><w:tab/></w:r>"
            1 -> "<w:r><w:drawing/></w:r>"
            2 -> field("PAGE", "3")
            3 -> "<w:hyperlink w:anchor=\"a\">${run("link", "<w:u/>")}${run("due")}</w:hyperlink>"
            4 -> "<w:bookmarkStart w:id=\"1\" w:name=\"a\"/><w:bookmarkEnd w:id=\"1\"/>"
            else -> "<w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">${XmlText.encode(words(8).replace("\t", "").replace("\n", ""))}</w:t></w:r>"
        }
        repeat(300) {
            Edited(DocxBuilder("<w:p>${(0..random.nextInt(6)).joinToString("") { piece() }}</w:p>").save()).use { e ->
                val id = ids(e)[0]
                repeat(4) {
                    val old = e.work.choose(id).text
                    val new = old.split(RunText.FIXED).joinToString("${RunText.FIXED}") { s ->
                        val from = random.nextInt(s.length + 1).let { if (it > 0 && it < s.length && s[it].isLowSurrogate()) it - 1 else it }
                        val to = (from + random.nextInt(4)).coerceAtMost(s.length).let { if (it > 0 && it < s.length && s[it].isLowSurrogate()) it - 1 else it }.coerceAtLeast(from)
                        s.substring(0, from) + words(4) + s.substring(to)
                    }
                    e.work.type(id, new)
                    e.work.settle()
                    assertEquals(new, e.work.choose(id).text)
                }
                e.work.build(java.io.File.createTempFile("caso", ".docx").apply { deleteOnExit() }, checked = true)
                while (e.work.move(back = true) != null) Unit
                assertArrayEquals(Edited.entries(e.file).getValue(part), Edited.entries(e.saved()).getValue(part))
            }
        }
    }

    @Test fun aLongDocument() {
        val body = (1..20_000).joinToString("") { paragraph("Paragrafo numero $it con un po' di testo") }
        Edited(DocxBuilder(body).save()).use { e ->
            val started = System.nanoTime()
            val id = ids(e)[9_999]
            e.work.type(id, "Cambiato")
            val out = e.saved(part)
            assertEquals(1, Regex("Cambiato").findAll(e.text(part, out)).count())
            assertTrue("troppo lento", System.nanoTime() - started < 20e9)
        }
    }

    @Test fun theDraftRestoresEverything() {
        Edited(DocxBuilder(paragraph("uno") + paragraph("due")).save()).use { e ->
            val work = e.work as WordWork
            val id = ids(e)[0]
            work.type(id, "UNO 👍")
            work.addAfter(id)
            work.type(ids(e)[2], "DUE")
            work.move(back = true)
            val file = java.io.File.createTempFile("bozza", ".json").apply { deleteOnExit() }
            OfficeDraft(Edited.TARGET, "a.docx", "impronta", work.steps, work.position, 1, id).write(file)
            val d = OfficeDraft.read(file)!!
            assertEquals(listOf(3, 2, 1), listOf(d.steps.size, d.position, d.saved))
            Edited(e.file).use { again ->
                again.work.restore(d.steps, d.position)
                Edited.same(e.saved(part), again.saved(part))
                assertNotNull(again.work.move(back = false))
                assertTrue("DUE" in again.text(part))
            }
        }
    }

    /** Le lettere scritte di fila si annullano insieme; tornando al testo di prima non resta nessun cambio. */
    @Test fun typingIsOneStep() {
        Edited(DocxBuilder(paragraph("uno")).save()).use { e ->
            val id = ids(e)[0]
            for (t in listOf("uno d", "uno du", "uno due")) e.work.type(id, t)
            assertEquals(1, e.work.position)
            e.work.type(id, "uno")
            assertEquals(0, e.work.position)
            Edited.same(e.file, e.saved())
        }
    }
}
