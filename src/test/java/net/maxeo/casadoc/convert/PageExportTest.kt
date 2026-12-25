package net.maxeo.casadoc.convert

import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.pdf.Line
import net.maxeo.casadoc.convert.pdf.Markdown
import net.maxeo.casadoc.convert.pdf.Run
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class PageExportTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun htmlStandsAlone() {
        val file = folder.newFile("a.html")
        val asked = ArrayList<String>()
        val html = "<img src=\"res/a%20b.png\" loading=\"lazy\"><div style=\"background:url(&quot;res/bg.png&quot;)\"></div><img src=\"res/gone.png\"><p>res/ e basta</p>"
        HtmlExport(PageInfo(Layout.PAPER, "word", listOf("Uno", "Due"), 600.0, 800.0, emptyList()), "p{color:red}") { name ->
            asked += name
            if (name == "gone.png") null else PageResource("image/png", byteArrayOf(1, 2, 3))
        }.write(file, "A & <b>", "it") { html }
        val s = file.readText()
        assertTrue(s, "<title>A &amp; &lt;b&gt;</title>" in s)
        assertEquals(2, Regex("<img src=\"data:image/png;base64,AQID\"").findAll(s).count())
        // il fondo si scrive una volta sola
        assertEquals(1, Regex("url\\(data:").findAll(s).count())
        assertEquals(2, Regex("background:var\\(--r\\d+\\)").findAll(s).count())
        assertFalse("<script" in s)
        assertTrue("a b.png" in asked)
        assertTrue("<p>res/ e basta</p>" in s)
    }

    private fun line(text: String, top: Float, size: Float = 11f, bold: Boolean = false, left: Float = 50f) = Line(listOf(Run(text, bold, false)), size, left, top, top + size)

    @Test
    fun markdownFindsTitlesListsAndParagraphs() {
        val page = listOf(
            line("Titolo grande", 50f, 22f),
            line("Un capoverso che va avanti per una riga intera di testo, fino in", 100f),
            line("fondo alla pagina.", 113f),
            line("• primo", 150f),
            line("• secondo", 163f),
            line("Dopo l'elenco *vero*.", 200f),
        )
        val made = Markdown.of(listOf(page))
        assertTrue(made, made.startsWith("# Titolo grande\n\n"))
        assertTrue(made, "Un capoverso che va avanti per una riga intera di testo, fino in fondo alla pagina.\n\n" in made)
        assertTrue(made, "- primo\n- secondo\n\nDopo l'elenco \\*vero\\*." in made)
    }

    @Test
    fun linesJoinWithASpaceWhereTheLanguageWantsIt() {
        fun joined(a: String, b: String) = Markdown.of(listOf(listOf(line(a, 100f), line(b, 113f)))).trim()
        assertEquals("会議は来週の月曜日に開きます。", joined("会議は来週の", "月曜日に開きます。"))
        assertEquals("会议将在下周一举行。", joined("会议将在", "下周一举行。"))
        assertEquals("회의는 다음 주 월요일에 열립니다.", joined("회의는 다음 주", "월요일에 열립니다."))
        assertEquals("資料は PDF です", joined("資料は", "PDF です"))
    }

    private fun operations(free: Long = Long.MAX_VALUE) = FileOperations({ folder.root }, { a, b -> a.renameTo(b) }, { free })

    private fun left() = folder.root.walk().filter { it.isFile }.map { it.name }.toList()

    @Test
    fun resultsTakeAFreeName() {
        val to = folder.newFolder("foto")
        File(to, "a.jpg").writeText("originale")
        val one = operations().createAll(to, "a") { File(it, "a.jpg").writeText("nuova") }
        assertEquals("nuova", one.single().readText())
        assertEquals("originale", File(to, "a.jpg").readText())
        assertTrue(one.single().parentFile == to && one.single().name != "a.jpg")
        val many = operations().createAll(to, "a") { d -> for (i in 1..3) File(d, "a-$i.png").writeText("$i") }
        assertEquals(listOf("1", "2", "3"), many.map { it.readText() })
        assertEquals("a", many[0].parentFile!!.name)
    }

    @Test
    fun nothingIsLeftOfAConversionThatStops() {
        val to = folder.newFolder("foto")
        try {
            operations().createAll(to, "a") {
                File(it, "a.jpg").writeText("mezza")
                throw CancellationException()
            }
            fail()
        } catch (_: CancellationException) {
        }
        try {
            operations(free = 1000).createAll(to, "a") {
                File(it, "a.jpg").writeText("mezza")
                throw IOException("write")
            }
            fail()
        } catch (e: FileProblem) {
            assertEquals(FileOperations.NO_SPACE, e.text)
        }
        assertEquals(emptyList<String>(), left())
    }

    @Test
    fun lossesAreToldBefore() {
        assertEquals(listOf(R.string.convert_loss_values), Losses.of("xlsx", Target.CSV))
        assertEquals(listOf(R.string.convert_loss_formulas), Losses.of("ods", Target.PDF))
        assertEquals(emptyList<Int>(), Losses.of("csv", Target.XLSX))
        assertEquals(listOf(R.string.convert_loss_moving), Losses.of("gif", Target.PNG))
        assertEquals(listOf(R.string.convert_loss_flow), Losses.of("epub", Target.PDF))
        assertEquals(listOf(R.string.convert_loss_password), Losses.of("rar", Target.ZIP))
    }
}
