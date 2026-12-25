package net.maxeo.casadoc.view.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeTest {
    private fun tree(name: String, text: String, use: (String) -> Unit) = withText(name, text) {
        assertTrue(it.info.warnings.toString(), it.info.warnings.isEmpty())
        use(it.html(0))
    }

    @Test fun jsonAsTree() = tree("a.json", """{"nome":"Uno","n":-1.5e3,"si":true,"vuoto":[],"dentro":{"a":[1,2,{"x":null}]}}""") { html ->
        assertTrue(html.contains("<b>nome</b>: <i class=\"s\">\"Uno\"</i>"))
        assertTrue(html.contains("<i class=\"n\">-1.5e3</i>") && html.contains("<i class=\"k\">true</i>") && html.contains("5 campi") && html.contains("0 elementi"))
        // due livelli aperti, il terzo no
        assertEquals(2, Regex("<details open>").findAll(html).count())
        assertTrue(html.contains("<details><summary>"))
        assertTrue(html.contains("data-view=\"tree\""))
    }

    @Test fun looseJson() {
        val json5 = "// nota\n{chiave: 'uno', b: +0x1F, c: [1, 2,], /* x */ d: .5,}"
        tree("a.json5", json5) { assertFalse(it.contains("rigoroso")) }
        tree("a.json", json5) { assertTrue(it.contains("Non è JSON rigoroso: un commento alla riga 1")) }
    }

    @Test fun wrongJsonShowsTextAndLine() = withText("a.json", "{\n \"a\": 1\n \"b\": 2\n}") {
        assertTrue(it.info.warnings.single().contains("riga 3"))
        assertFalse(it.html(0).contains("class=\"tree\""))
        assertTrue(plain(it.html(0)).contains("\"b\": 2"))
    }

    @Test fun jsonLines() = tree("a.jsonl", "{\"a\":1}\n\nsbagliata\n[2]\n") {
        assertTrue(it.contains("3 elementi") && it.contains("Riga 3 non valida"))
    }

    @Test fun deepAndHostileData() {
        withText("a.json", "[".repeat(100_000)) { assertTrue(it.info.warnings.single().contains("troppi livelli")) }
        withText("a.xml", "<a>".repeat(5000) + "</a>".repeat(5000)) { assertTrue(it.info.warnings.single().contains("complicato")) }
        tree("a.json", """{"</script><script>x":"<b onclick='x'>"}""") { assertFalse(it.contains("<script") || it.contains("<b onclick")) }
        tree("a.json", """{"a":"javascript:alert(1)","b":"https://x.it/\"onmouseover=\"y"}""") { assertFalse(it.contains("href=\"javascript") || it.contains("it/\"onmouseover=\"y\">")) }
        val bomb = "<!DOCTYPE a [<!ENTITY a \"${"x".repeat(1000)}\">" + ('b'..'h').joinToString("") { c -> "<!ENTITY $c \"${"&${c - 1};".repeat(10)}\">" } + "]><a>&h;</a>"
        withText("a.xml", bomb) { assertEquals(1, it.info.warnings.size) }
        withText("a.xml", "<!DOCTYPE a [<!ENTITY f SYSTEM \"file:///etc/passwd\">]><a>&f;</a>") { assertFalse(it.all().contains("root:")) }
    }

    @Test fun manyChildrenComeInBlocks() = withText("a.json", (1..60_000).joinToString(",", "[", "]") { "{\"n\":$it}" }) { s ->
        val html = s.html(0)
        assertTrue(html.contains("60.000 elementi") && html.contains("0 … 499") && html.contains("59.500 … 59.999"))
        assertTrue("l'inizio resta leggero", html.length < 600_000)
        // tutti i rami, caricati uno dopo l'altro, danno tutto il file
        var all = 0
        val waiting = ArrayDeque(listOf(html))
        while (waiting.isNotEmpty()) {
            val h = waiting.removeFirst()
            all += Regex("<b>n</b>").findAll(h).count()
            for (m in Regex("data-load=\"(node/\\d+)\"").findAll(h)) waiting += String(s.resource(m.groupValues[1])!!.bytes)
        }
        assertEquals(60_000, all)
        assertNull(s.resource("node/999999"))
        assertNull(s.resource("node/-1"))
    }

    @Test fun xmlAsTree() = tree("a.xml", "<?xml version=\"1.0\"?><r xmlns:k=\"urn:k\" a=\"1 &amp; 2\"><k:v>testo</k:v>misto<w/></r>") {
        assertTrue(it.contains("<b class=\"g\">k:v</b> <span>testo</span>"))
        assertTrue(it.contains("<b>a</b>=<i class=\"s\">1 &amp; 2</i>") && it.contains("xmlns:k") && it.contains("<span>misto</span>"))
    }

    @Test fun wrongXmlShowsTextAndLine() = withText("a.xml", "<a>\n<b>\n</a>") { assertTrue(it.info.warnings.single().contains("riga 3")) }
}
