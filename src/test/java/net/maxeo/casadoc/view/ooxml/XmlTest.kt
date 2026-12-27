package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Il DOCTYPE: quello dei file veri si legge, quello che farebbe crescere il testo senza misura no. */
class XmlTest {
    private fun text(xml: String) = Xml.parse(xml.byteInputStream()).text

    private fun refused(xml: String) {
        assertThrows(xml.take(80), UnreadableException::class.java) { Xml.parse(xml.byteInputStream()) }
        assertThrows(xml.take(80), UnreadableException::class.java) { Xml.parse(xml) }
        assertThrows(xml.take(80), UnreadableException::class.java) { Xml.parse(("\ufeff" + xml).toByteArray(Charsets.UTF_16LE).inputStream()) }
    }

    @Test fun ordinaryDoctypes() {
        assertEquals("ciao", text("<!DOCTYPE html><html>ciao</html>"))
        assertEquals("ciao", text("<?xml version=\"1.0\"?>\n<!-- <!DOCTYPE x [ -->\n<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">\n<html>ciao</html>"))
        // le scorciatoie che scrivono i programmi di disegno e gli editor di libri
        val short = "<!DOCTYPE svg PUBLIC \"-//W3C//DTD SVG 1.1//EN\" \"http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd\" [\n<!-- ] > ' -->\n<!ENTITY ns_svg \"http://www.w3.org/2000/svg\">\n" +
            "<!ENTITY nbsp '&#160;'><!ENTITY amp \"&#38;#38;\"><!ENTITY % m 'INCLUDE'><!ELEMENT svg (#PCDATA)><!ATTLIST svg id CDATA \"a>b\">\n]>\n"
        assertEquals("uno\u00a0due & http://www.w3.org/2000/svg", text("$short<svg>uno&nbsp;due &amp; &ns_svg;</svg>"))
        assertEquals("a>b", Xml.parse("$short<svg/>")["id"])
        assertEquals("ciao", Xml.parse("\ufeff<!DOCTYPE a [<!ENTITY e \"ciao\">]><a>&e;</a>".toByteArray(Charsets.UTF_16BE).inputStream()).text)
        // un commento lungo in testa, e un DOCTYPE che è solo testo
        assertEquals("<!DOCTYPE a [<!ENTITY", text("<!--${"x".repeat(100_000)}--><a><![CDATA[<!DOCTYPE a [<!ENTITY]]></a>"))
    }

    @Test fun entitiesDoNotMultiplyTheText() {
        refused("<!DOCTYPE a [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;&a;&a;\">]><a>&b;</a>")
        refused("<?xml version=\"1.0\"?><!-- x --><!DOCTYPE a [<!-- \" --><!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&#38;a;&#x26;a;&#038;a;\">]><a>&b;</a>")
        refused("<!DOCTYPE a [<!ENTITY a \"${"a".repeat(5000)}\">]><a>&a;&a;&a;</a>")
        refused("<!DOCTYPE a [<!ENTITY % p \"<!ENTITY a 'aaaa'>\"> %p; <!ENTITY b \"b\">]><a>&b;</a>")
        refused("<!DOCTYPE a [<!ELEMENT a ANY><!ATTLIST a b CDATA \"${"a".repeat(5000)}\">]><a/>")
    }

    @Test fun nothingComesFromOutside() {
        val file = java.io.File.createTempFile("prova", ".txt").apply { writeText("ALTROVE") }
        try {
            for (xml in listOf("<!DOCTYPE a [<!ENTITY e SYSTEM \"${file.toURI()}\">]><a>x&e;</a>", "<!DOCTYPE a [<!ENTITY % p SYSTEM \"${file.toURI()}\"> %p;]><a>x</a>", "<!DOCTYPE a SYSTEM \"${file.toURI()}\"><a>x</a>"))
                assertEquals("x", text(xml))
        } finally {
            file.delete()
        }
    }
}
