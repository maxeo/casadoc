package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.view.model.ModelSamples.assertUnreadable
import net.maxeo.casadoc.view.model.ModelSamples.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** Disegni DXF e schede STEP. */
class DrawingFilesTest {
    private fun dxf(entities: String, before: String = "") = DxfReader.read(file("a.dxf", pairs("0 SECTION|2 HEADER|9 \$INSUNITS|70 4|0 ENDSEC|$before|0 SECTION|2 ENTITIES|$entities|0 ENDSEC|0 EOF")))

    /** Tutti i punti dei tracciati, riportati in millimetri dall'angolo in basso a sinistra. */
    private fun points(d: Drawing) = Regex("[ML](\\S+) ([^MLZ\"]+)").findAll(Regex(" d=\"([^\"]*)\"").findAll(d.svg).joinToString("") { it.groupValues[1] })
        .map { it.groupValues[1].toDouble() * d.scale to d.height - it.groupValues[2].toDouble() * d.scale }.toList()

    @Test fun drawing() {
        val d = DxfReader.read(file("a.dxf", DXF))
        assertEquals(100.0, d.width, 1e-6)
        assertEquals("mm", d.unit)
        // il livello spento non si vede; quello col nome cattivo non diventa codice
        assertEquals(listOf("<b>Quote", "Muri"), d.layers.map { it.first })
        assertTrue("<b>" !in d.svg && "Ø 12 ±0,1° è" in d.svg)
        assertTrue("stroke=\"#ff5c5c\"" in d.svg)
        assertTrue("<tspan" in d.svg && "seconda riga" in d.svg && "Arial" !in d.svg)
        assertTrue(d.warnings.isEmpty())
    }

    @Test fun windowsLines() {
        assertEquals(DxfReader.read(file("a.dxf", DXF)).svg, DxfReader.read(file("a.dxf", DXF.replace("\n", "\r\n"))).svg)
    }

    @Test fun curves() {
        val circle = dxf("0 CIRCLE|8 0|10 1000000|20 5000000|40 10")
        assertEquals(20.0, circle.width, 1e-6)
        for ((x, y) in points(circle)) assertEquals(10.0, hypot(x - 10, y - 10), 0.01)
        // un mezzo cerchio fatto con la piega di una polilinea, verso il basso
        val bulge = dxf("0 LWPOLYLINE|8 0|90 2|70 0|10 0|20 0|42 1|10 20|20 0")
        assertEquals(20.0, bulge.width, 0.01)
        assertEquals(10.0, bulge.height, 0.02)
        val arc = dxf("0 ARC|8 0|10 0|20 0|40 10|50 270|51 90")
        assertEquals(10.0, arc.width, 0.01)
        assertEquals(20.0, arc.height, 0.01)
        val ellipse = dxf("0 ELLIPSE|8 0|10 0|20 0|11 0|21 20|40 0.5|41 0|42 ${2 * PI}")
        assertEquals(20.0, ellipse.width, 0.05)
        assertEquals(40.0, ellipse.height, 0.05)
        // un quarto di cerchio esatto, come NURBS
        val spline = dxf("0 SPLINE|8 0|71 2|40 0|40 0|40 0|40 1|40 1|40 1|41 1|41 0.70710678|41 1|10 10|20 0|10 10|20 10|10 0|20 10")
        for ((x, y) in points(spline)) assertEquals(10.0, hypot(x, y), 0.01)
        val old = dxf("0 POLYLINE|8 0|70 1|0 VERTEX|8 0|10 0|20 0|0 VERTEX|8 0|10 30|20 0|0 VERTEX|8 0|10 30|20 10|0 SEQEND")
        assertEquals(4, points(old).size)
    }

    @Test fun blocks() {
        val block = "0 SECTION|2 BLOCKS|0 BLOCK|2 A|10 1|20 0|0 LINE|8 0|62 0|10 1|20 0|11 2|21 0|0 ENDBLK|0 BLOCK|2 LOOP|10 0|20 0|0 LINE|8 0|10 0|20 0|11 1|21 1|0 INSERT|8 0|2 LOOP|10 0|20 0|0 ENDBLK|0 ENDSEC"
        val d = dxf("0 INSERT|8 X|62 1|2 A|10 10|20 10|41 5|42 5|50 90|0 LINE|8 X|10 0|20 0|11 1|21 0", block)
        // il blocco parte dal suo punto base, ingrandito cinque volte e girato in su
        assertTrue(points(d).any { (x, y) -> abs(x - 10) < 0.01 && abs(y - 15) < 0.01 })
        assertTrue("#ff5c5c" in d.svg)
        dxf("0 INSERT|8 0|2 LOOP|10 0|20 0", block) // finisce
        assertUnreadable("vuoto") { dxf("0 INSERT|8 0|2 MANCA|10 0|20 0", block) }
        // specchiato dalla direzione di estrusione
        val m = dxf("0 LWPOLYLINE|8 0|230 -1|10 0|20 0|10 10|20 0|0 LINE|8 0|10 0|20 0|11 5|21 1")
        assertEquals(15.0, m.width, 1e-6)
    }

    @Test fun hatches() {
        val d = dxf("0 HATCH|8 0|70 1|91 2|92 2|72 0|73 1|93 3|10 0|20 0|10 10|20 0|10 10|20 10|97 0|92 1|93 2|72 1|10 0|20 0|11 20|21 0|72 2|10 0|20 0|40 20|50 0|51 90|73 1|97 0|75 0")
        assertTrue("class=\"solid\"" in d.svg)
        assertEquals(20.0, d.width, 0.01)
    }

    @Test fun brokenDxf() {
        val cut = DxfReader.read(file("a.dxf", pairs("0 SECTION|2 ENTITIES|0 LINE|8 0|10 0|20 0|11 5|21 5|0 LINE|8 0|10 3")))
        assertTrue(cut.warnings.any { "incompleto" in it })
        assertEquals("unità", cut.unit)
        assertUnreadable { DxfReader.read(file("a.dxf", "ciao\nmondo\n")) }
        assertUnreadable("binaria") { DxfReader.read(file("a.dxf", "AutoCAD Binary DXF\r\n\u001a\u0000")) }
        assertUnreadable("3D") { dxf("0 3DSOLID|8 0|1 dati") }
        assertUnreadable("vuoto") { dxf("0 CIRCLE|8 0|10 NaN|20 1e999|40 1e300") }
    }

    @Test fun step() {
        val c = StepReader.read(file("a.step", STEP))
        val f = c.facts.associate { it.label to it.value }
        assertEquals("staffa.step", f["Nome"])
        assertEquals("01/03/2024 10:20", f["Data"])
        assertEquals("Nicolò; D'Angelo", f["Autore"])
        assertEquals("CAD prova", f["Programma"])
        assertEquals("millimetri", f["Unità"])
        assertEquals("2", f["Solidi"])
        assertEquals(listOf("Staffa", "Perno"), c.products)
        val html = ModelPage.card(c)
        assertTrue("La forma non si può disegnare qui: aprilo con un'app CAD" in html)
        assertUnreadable { StepReader.read(file("a.step", "niente;")) }
        assertUnreadable("vuoto") { StepReader.read(file("a.step", "  ")) }
    }

    @Test(timeout = 10_000) fun blockThatContainsItself() {
        val grid = "0 INSERT|8 0|2 B|70 500|71 500|44 1|45 1"
        assertUnreadable { dxf(grid, "0 SECTION|2 BLOCKS|0 BLOCK|2 B|10 0|20 0|$grid|0 ENDBLK|0 ENDSEC|") }
        assertUnreadable { dxf(grid, "0 SECTION|2 BLOCKS|0 BLOCK|2 B|10 0|20 0|${"0 LINE|60 1|".repeat(200)}0 ENDBLK|0 ENDSEC|") }
    }

    companion object {
        private fun pairs(s: String) = s.split('|').filter { it.isNotEmpty() }.joinToString("") { it.substringBefore(' ') + "\n" + it.substringAfter(' ') + "\n" }

        val DXF = pairs("0 SECTION|2 HEADER|9 \$ACADVER|1 AC1027|9 \$INSUNITS|70 4|0 ENDSEC|0 SECTION|2 TABLES|0 TABLE|2 LAYER|0 LAYER|2 Muri|70 0|62 1|0 LAYER|2 Spento|70 0|62 -3|0 ENDTAB|0 ENDSEC|" +
            "0 SECTION|2 ENTITIES|0 LINE|8 Muri|10 0|20 0|11 100|21 50|0 LINE|8 Spento|10 0|20 0|11 900|21 900|0 LINE|8 Muri|67 1|10 0|20 0|11 900|21 900|0 TEXT|8 <b>Quote|10 10|20 10|40 2|1 %%c 12 %%p0,1%%d \\U+00E8|" +
            "0 MTEXT|8 <b>Quote|10 10|20 30|40 2|71 1|1 {\\fArial~b0~i0;prima riga}\\Pseconda riga|0 ENDSEC|0 EOF").replace('~', '|')

        const val STEP = "ISO-10303-21;\nHEADER;\n/* un commento; con punto e virgola */\nFILE_DESCRIPTION(('prova'),'2;1');\nFILE_NAME('staffa.step','2024-03-01T10:20:30',('Nicol\\X2\\00F2\\X0\\; D''Angelo'),('Ditta'),'pre','CAD prova','');\nFILE_SCHEMA(('AP214 { 1 0 }'));\nENDSEC;\nDATA;\n" +
            "#1=PRODUCT('Staffa','Staffa','',(#9));\n#2 = PRODUCT('','Perno','',(#9));\n#3=MANIFOLD_SOLID_BREP('',#4);\n#5=BREP_WITH_VOIDS('',#4,(#6));\n#7=(LENGTH_UNIT()NAMED_UNIT(*)SI_UNIT(.MILLI.,.METRE.));\nENDSEC;\nEND-ISO-10303-21;\n"
    }
}
