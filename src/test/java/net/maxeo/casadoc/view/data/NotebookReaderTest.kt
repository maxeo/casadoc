package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.text.all
import net.maxeo.casadoc.view.text.withFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NotebookReaderTest {
    private val book = """{"nbformat":4,"metadata":{"language_info":{"name":"python"}},"cells":[
        {"cell_type":"markdown","source":["# Titolo\n","testo"]},
        {"cell_type":"code","execution_count":7,"source":"def f():\n  pass","outputs":[
          {"output_type":"stream","name":"stdout","text":["uno\n","<script>x</script>"]},
          {"output_type":"display_data","data":{"image/png":"AQID","text/plain":"<Figure>"}},
          {"output_type":"execute_result","data":{"text/html":["<table><tr><td>1</td></tr></table>"],"text/plain":"1"}},
          {"output_type":"error","ename":"E","evalue":"v","traceback":["\u001b[0;31mErrore\u001b[0m"]}]}]}"""

    @Test fun cellsAndOutputs() = withFile("a.ipynb", book.toByteArray()) { f ->
        val s = NotebookReader.open(f, f.name)
        val html = s.all()
        assertTrue(html, html.contains("Titolo</h1>") && html.contains("[7]") && html.contains("<i class=\"k\">def</i>") && html.contains("<pre class=\"out err\">Errore</pre>"))
        assertTrue(html.contains("src=\"res/1-1.img\"") && html.contains("sandbox=") && html.contains("src=\"res/1-2.html\""))
        assertFalse(html.contains("<script"))
        assertEquals(listOf<Byte>(1, 2, 3), s.resource("1-1.img")!!.bytes.toList())
        assertTrue(String(s.resource("1-2.html")!!.bytes).contains("<table><tr>"))
        for (bad in listOf("", "x", "1", "9-9.img", "0-0.img", "1-0.img", "1-1.html", "-1-0.img")) assertNull(bad, s.resource(bad))
    }

    @Test fun brokenNotebooks() {
        for (s in listOf("", "{", "[]", "{\"cells\":3}", "[".repeat(100_000))) withFile("a.ipynb", s.toByteArray()) { f -> assertThrows(UnreadableException::class.java) { NotebookReader.open(f, f.name) } }
        withFile("a.ipynb", "{\"cells\":[{},{\"cell_type\":\"code\",\"outputs\":[3,{}]}]}".toByteArray()) { f -> NotebookReader.open(f, f.name).all() }
    }
}
