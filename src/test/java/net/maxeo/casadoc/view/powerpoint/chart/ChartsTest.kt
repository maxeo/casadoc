package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.GRID
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.axis
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.chart
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.fill
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.grouping
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.labels
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.plot
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.points
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.series
import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples.svg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartsTest {
    private fun read(xml: String) = ChartReader(ChartSamples.colors).read(Xml.parse(xml))!!

    private fun count(text: String, svg: String) = svg.split(text).size - 1

    /** I testi scritti nel grafico. */
    private fun texts(svg: String) = Xml.parse(svg).descendants().filter { it.name == "tspan" }.map { it.text }.toList()

    private fun rects(svg: String, color: String) = Xml.parse(svg).descendants().filter { it.name == "rect" && it["fill"] == color }.toList()

    @Test fun readsDataAndTitle() {
        val c = read(chart(plot("areaChart", "", series(0, "Calls", 2487.0, 2155.0, null)) + plot("lineChart", "", series(1, "Calls", 1.0)), title = "Nel tempo"))
        assertEquals(listOf(ChartKind.AREA, ChartKind.LINE), c.plots.map { it.kind })
        assertEquals(listOf(2487.0, 2155.0, null), c.plots[0].series[0].values)
        assertEquals(listOf("Gen", "Feb", "Mar"), c.plots[0].series[0].categories)
        assertEquals("Nel tempo", c.title?.text)
    }

    @Test fun everySampleIsAWellFormedImage() {
        for ((name, xml) in ChartSamples.all) {
            val image = svg(xml)
            assertNotNull(name, image)
            assertEquals(name, "svg", Xml.parse(image!!).name)
            assertTrue(name, name in texts(image))
            assertFalse(name, "NaN" in image || "Infinity" in image)
        }
    }

    @Test fun clusteredBarsDrawOneRectanglePerValue() {
        val image = svg(chart(plot("barChart", "", series(0, "A", 10.0, 20.0, 30.0, 40.0), series(1, "B", 5.0, 15.0, 25.0, 35.0)), title = "Vendite"))!!
        assertTrue("Vendite" in texts(image))
        // quattro barre e la voce della legenda
        assertEquals(5, rects(image, "#4472c4").size)
        assertEquals(5, rects(image, "#ed7d31").size)
        assertEquals(11, count("<rect", image))
        val heights = rects(image, "#4472c4").take(4).map { it.double("height")!! }
        assertEquals(heights[0] * 4, heights[3], 0.01)
    }

    @Test fun percentStackFillsTheWholeHeight() {
        val image = svg(chart(plot("barChart", grouping("percentStacked"), series(0, "A", 30.0, 1.0), series(1, "B", 10.0, 3.0)), legend = null))!!
        val totals = rects(image, "#4472c4").zip(rects(image, "#ed7d31")) { a, b -> a.double("height")!! + b.double("height")!! }
        assertEquals(totals[0], totals[1], 0.01)
        assertTrue("100%" in texts(image))
        assertEquals(0.75, rects(image, "#4472c4")[0].double("height")!! / totals[0], 0.001)
    }

    @Test fun textFromTheFileIsNotMarkup() {
        val bad = "&lt;script&gt;alert(1)&lt;/script&gt;"
        val image = svg(chart(plot("barChart", "", series(0, bad, 1.0, 2.0, categories = listOf("a&quot;onload=&quot;x", "b"))), title = "&lt;b&gt;t&lt;/b&gt;"))!!
        assertFalse("<script" in image)
        assertFalse("<b>" in image)
        assertTrue(bad in image)
    }

    @Test fun strangeColorsAndFontsAreIgnored() {
        val image = svg(chart(plot("barChart", "", series(0, "A", 1.0, extra = "<c:spPr>${fill("red&quot; onload=&quot;x")}</c:spPr>")), axis("catAx", 1, "b", """<c:txPr><a:p><a:pPr><a:defRPr><a:latin typeface="x';color:url(y)&quot;&gt;"/></a:defRPr></a:pPr></a:p></c:txPr>""")))!!
        assertFalse("onload" in image)
        assertFalse("url(" in image)
    }

    @Test fun aSingleSliceIsAFullCircle() {
        val image = svg(chart(plot("pieChart", "", series(0, "A", 100.0)), "", legend = null))!!
        assertEquals(1, count("<path", image))
        assertEquals(2, count(" A", image))
    }

    @Test fun firstDoughnutSeriesIsTheInnerRing() {
        val image = svg(chart(plot("doughnutChart", """<c:varyColors val="0"/>""", series(0, "A", 1.0, 1.0), series(1, "B", 1.0, 1.0)), "", legend = null))!!
        val radius = Xml.parse(image).children("path").groupBy({ it["fill"] }) { it["d"]!!.substringAfter(" A").substringBefore(',').toDouble() }
        assertTrue(radius["#4472c4"]!!.max() < radius["#ed7d31"]!!.max())
    }

    @Test fun emptyNegativeAndMissingDataDoNotFail() {
        assertNotNull(svg(chart(plot("lineChart", grouping("stacked"), series(0, "A", -5.0, null, 5.0), "<c:ser/>"))))
        for (type in listOf("barChart", "lineChart", "areaChart", "pieChart", "doughnutChart", "scatterChart", "bubbleChart", "radarChart")) {
            assertNotNull(type, svg(chart(plot(type, "", "<c:ser/>", axes = ""), "")))
            assertNotNull(type, svg(chart(plot(type, grouping("percentStacked"), series(0, "A", 0.0, 0.0), points(1, "B", 0.0 to 0.0)))))
        }
    }

    @Test fun absurdNumbersDoNotFail() {
        val huge = axis("catAx", 1, "b") + axis("valAx", 2, "l", """$GRID<c:majorUnit val="1E-300"/>""", scaling = """<c:min val="1E90"/><c:max val="-1E90"/>""")
        val image = svg(chart(plot("lineChart", "", series(0, "A", 1e99, -1e99, 1e300, 1e-300)), huge))!!
        assertFalse("NaN" in image)
        assertNotNull(svg(chart(plot("scatterChart", "", points(0, "A", 1e17 to 1e17, 1e17 + 16 to 1e17 + 16))), 0.0, Double.NaN))
    }

    @Test fun tooManyPointsAreCutAndSaid() {
        val cache = """<c:ser><c:val><c:numRef><c:numCache><c:ptCount val="2000000000"/><c:pt idx="0"><c:v>1</c:v></c:pt></c:numCache></c:numRef></c:val></c:ser>"""
        val image = svg(chart(plot("lineChart", "", cache)))!!
        assertTrue(texts(image).any { "troppi dati" in it })
        assertTrue(image.length < 200_000)
    }

    @Test fun unknownKindsGiveNothing() {
        assertNull(svg(chart(plot("surfaceChart", "", series(0, "A", 1.0)))))
        assertNull(svg("""<cx:chartSpace xmlns:cx="x"><cx:chart><cx:plotArea><cx:plotAreaRegion><cx:series layoutId="waterfall"/></cx:plotAreaRegion></cx:plotArea></cx:chart></cx:chartSpace>"""))
        assertNull(svg("<a/>"))
    }

    @Test fun secondaryAxisHasItsOwnScaleOnTheRight() {
        val image = svg(ChartSamples.all.getValue("Asse secondario"))!!
        val percents = Xml.parse(image).descendants().filter { n -> n.name == "text" && n.children.any { it.text.endsWith("%") } }.toList()
        assertTrue(percents.size > 2)
        assertTrue(percents.all { it["text-anchor"] == "start" && it.double("x")!! > 400 })
    }

    @Test fun linesFarFromZeroDoNotStartFromZero() {
        assertFalse("0" in texts(svg(chart(plot("lineChart", "", series(0, "A", 95.0, 97.0, 100.0))))!!))
        assertTrue("0" in texts(svg(chart(plot("barChart", "", series(0, "A", 95.0, 97.0, 100.0))))!!))
    }

    @Test fun barsStopAtTheFixedMaximum() {
        val axes = axis("catAx", 1, "b") + axis("valAx", 2, "l", GRID, scaling = """<c:min val="0"/><c:max val="10"/>""")
        val bars = rects(svg(chart(plot("barChart", "", series(0, "A", 10.0, 50.0)), axes, legend = null))!!, "#4472c4")
        assertEquals(bars[0].double("height")!!, bars[1].double("height")!!, 0.001)
    }

    @Test fun trendLineIsTheLeastSquaresOne() {
        val fit = LinearFit.of(listOf(Point(1.0, 3.0), Point(2.0, 5.0), Point(3.0, 7.0)), null)!!
        assertEquals(2.0, fit.slope, 1e-9)
        assertEquals(1.0, fit.intercept, 1e-9)
        assertEquals(1.0, fit.rSquared, 1e-9)
        assertNull(LinearFit.of(listOf(Point(1.0, 3.0), Point(1.0, 5.0)), null))
        assertTrue("Lineare (2025)" in texts(svg(ChartSamples.all.getValue("Linee e tendenza"))!!))
    }

    @Test fun labelsOfSinglePoints() {
        val own = """<c:dLbl><c:idx val="0"/><c:delete val="1"/></c:dLbl><c:dLbl><c:idx val="1"/><c:tx><c:rich><a:p><a:r><a:t>Picco: </a:t></a:r><a:fld type="VALUE"><a:t>[VALORE]</a:t></a:fld></a:p></c:rich></c:tx></c:dLbl>"""
        val image = svg(chart(plot("barChart", "", series(0, "A", 11.0, 77.0, 33.0, extra = labels("showVal", extra = own))), legend = null))!!
        assertTrue("Picco: 77" in texts(image))
        assertTrue("33" in texts(image))
        assertFalse("11" in texts(image))
        // solo un punto ha l'etichetta
        val last = """<c:dLbl><c:idx val="2"/><c:showVal val="1"/><c:showSerName val="1"/></c:dLbl><c:showVal val="0"/>"""
        assertTrue("A, 33" in texts(svg(chart(plot("lineChart", "", series(0, "A", 11.0, 77.0, 33.0, extra = "<c:dLbls>$last</c:dLbls>"))))!!))
    }

    @Test fun hiddenLegendEntriesAreNotDrawn() {
        val xml = chart(plot("barChart", "", series(0, "Prima", 1.0), series(1, "Seconda", 2.0))).replace("<c:legendPos", """<c:legendEntry><c:idx val="0"/><c:delete val="1"/></c:legendEntry><c:legendPos""")
        assertFalse("Prima" in texts(svg(xml)!!))
        assertTrue("Seconda" in texts(svg(xml)!!))
    }
}
