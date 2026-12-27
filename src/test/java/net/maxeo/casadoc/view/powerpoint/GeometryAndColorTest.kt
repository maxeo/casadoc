package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.NS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryAndColorTest {
    private fun colors(map: String? = null) = SlideColors(Xml.parse(PptxSample.THEME).path("themeElements", "clrScheme"), map?.let { Xml.parse("<p:clrMap $NS $it/>") })

    private fun SlideColors.of(color: String) = first(Xml.parse("<a:solidFill $NS>$color</a:solidFill>"))

    @Test fun `colori diretti, del tema e della mappa`() {
        val c = colors()
        assertEquals("#12ab34", c.of("<a:srgbClr val=\"12AB34\"/>"))
        assertEquals("#ff0000", c.of("<a:schemeClr val=\"accent1\"/>"))
        assertEquals("#000000", c.of("<a:schemeClr val=\"tx1\"/>"))
        val dark = colors("bg1=\"dk1\" tx1=\"lt1\"")
        assertEquals("#000000", dark.of("<a:schemeClr val=\"bg1\"/>"))
        assertEquals("#ffffff", dark.of("<a:schemeClr val=\"tx1\"/>"))
    }

    @Test fun `luminosità, trasparenza, schiariture e ombre`() {
        val c = colors()
        assertEquals("#800000", c.of("<a:schemeClr val=\"accent1\"><a:lumMod val=\"50000\"/></a:schemeClr>"))
        assertEquals("rgba(0,0,0,0.5)", c.of("<a:srgbClr val=\"000000\"><a:alpha val=\"50000\"/></a:srgbClr>"))
        // sulla luce, come Office: i valori veri di una tabella e di un bordo di PowerPoint
        assertEquals("#ccd2d8", c.of("<a:srgbClr val=\"156082\"><a:tint val=\"40000\"/></a:srgbClr>"))
        assertEquals("#042433", c.of("<a:srgbClr val=\"156082\"><a:shade val=\"15000\"/></a:srgbClr>"))
        assertEquals("#bcbcbc", c.of("<a:srgbClr val=\"000000\"><a:tint val=\"50000\"/></a:srgbClr>"))
        assertEquals("#bcbcbc", c.of("<a:srgbClr val=\"FFFFFF\"><a:shade val=\"50000\"/></a:srgbClr>"))
    }

    @Test fun `un colore che non è un colore non passa`() {
        assertNull(colors().of("<a:srgbClr val=\"red;}x\"/>"))
        assertNull(SlideColors(Xml.parse("<a:clrScheme $NS><a:accent1><a:srgbClr val=\"&quot;&gt;abc\"/></a:accent1></a:clrScheme>"), null).scheme("accent1"))
    }

    private fun geometry(paths: String) = Xml.parse("<a:custGeom $NS><a:pathLst>$paths</a:pathLst></a:custGeom>")

    @Test fun `la geometria del file diventa tracciati in pixel`() {
        val paths = Geometries.custom(geometry("<a:path w=\"952500\" h=\"952500\"><a:moveTo><a:pt x=\"0\" y=\"0\"/></a:moveTo><a:lnTo><a:pt x=\"952500\" y=\"0\"/></a:lnTo>" +
            "<a:cubicBezTo><a:pt x=\"952500\" y=\"476250\"/><a:pt x=\"476250\" y=\"952500\"/><a:pt x=\"0\" y=\"952500\"/></a:cubicBezTo><a:lnTo><a:pt x=\"r\" y=\"0\"/></a:lnTo><a:close/></a:path>" +
            "<a:path w=\"100\" h=\"100\" fill=\"none\" stroke=\"0\"><a:moveTo><a:pt x=\"0\" y=\"0\"/></a:moveTo></a:path>"), 100.0, 100.0)
        assertEquals("M0,0L100,0C100,50 50,100 0,100Z", paths[0].data)
        assertEquals(100.0, paths[0].width, 0.0)
        assertFalse(paths[1].filled || paths[1].stroked)
    }

    @Test fun `un arco finisce nel punto giusto`() {
        fun arc(sweep: Long) = Geometries.custom(geometry("<a:path w=\"1905000\" h=\"1905000\"><a:moveTo><a:pt x=\"0\" y=\"952500\"/></a:moveTo><a:arcTo wR=\"952500\" hR=\"952500\" stAng=\"10800000\" swAng=\"$sweep\"/></a:path>"), 200.0, 200.0)[0].data
        assertEquals("M0,100A100,100 0 0 1 100,0", arc(5_400_000))
        assertEquals("M0,100A100,100 0 0 1 200,100A100,100 0 0 1 0,100", arc(21_600_000))
    }

    @Test fun `troppi punti si tagliano`() {
        var cut = false
        val paths = Geometries.custom(geometry("<a:path><a:moveTo><a:pt x=\"0\" y=\"0\"/></a:moveTo>${"<a:close/>".repeat(200_001)}</a:path>"), 10.0, 10.0) { cut = true }
        assertTrue(cut)
        assertEquals(1, paths.size)
    }

    @Test fun `le forme predefinite e i connettori a gomito`() {
        assertTrue(Geometries.preset("triangle")!![0].data.startsWith("M50,0L100,100"))
        assertEquals(43200.0, Geometries.preset("cloud")!![0].width, 0.0)
        assertNull(Geometries.preset("rect"))
        val bent = Xml.parse("<a:prstGeom $NS prst=\"bentConnector3\"><a:avLst><a:gd name=\"adj1\" fmla=\"val 25000\"/></a:avLst></a:prstGeom>")
        assertEquals("M0,0L50,0L50,100L200,100", Geometries.connector("bentConnector3", bent, 200.0, 100.0)!![0].data)
    }

    @Test fun `un pezzo di anello segue i suoi angoli`() {
        assertEquals("M0,100A100,100 0 0 1 200,100L150,100A50,50 0 0 0 50,100Z", Geometries.blockArc(null, 200.0, 200.0)[0].data)
    }
}
