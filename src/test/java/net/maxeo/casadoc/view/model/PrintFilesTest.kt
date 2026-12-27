package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.view.model.ModelSamples.CORNERS
import net.maxeo.casadoc.view.model.ModelSamples.FACES
import net.maxeo.casadoc.view.model.ModelSamples.assertCube
import net.maxeo.casadoc.view.model.ModelSamples.assertUnreadable
import net.maxeo.casadoc.view.model.ModelSamples.file
import net.maxeo.casadoc.view.model.ModelSamples.little
import net.maxeo.casadoc.view.model.ModelSamples.mesh
import net.maxeo.casadoc.view.model.ModelSamples.zip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/** I file che escono dai programmi di stampa: 3MF e G-code, di testo e binario. */
class PrintFilesTest {
    private fun facts(m: Model) = m.facts.associate { it.label to it.value }

    @Test fun placedObjects() {
        val m = ThreeMfReader.read(file("a.3mf", threeMf()))
        val g = mesh(m)
        // due cubi da un pollice, uno col colore del suo materiale e uno, specchiato e spostato, con un triangolo colorato a parte
        assertEquals(24L, g.measures.triangles)
        assertEquals(true, g.measures.closed)
        assertEquals(2 * 25.4 * 25.4 * 25.4, g.measures.volume, 0.01)
        assertEquals(-25.4, g.measures.min[0], 1e-4)
        // il terzo oggetto, segnato come da non stampare, non c'è
        assertEquals(25.4, g.measures.max[0], 1e-3)
        assertEquals(listOf("Rosso", "Dipinto"), g.groups.map { it.name })
        assertEquals(Rgba.of(255, 0, 0), g.groups[0].color)
        assertTrue(Rgba.of(0, 255, 0) in g.colors!!)
        assertEquals("Prova", facts(m)["Titolo"])
    }

    @Test fun bambuColors() {
        val model = MODEL.replace("pid=\"1\" pindex=\"0\"", "").replace("<triangle v1=\"0\" v2=\"2\" v3=\"1\" pid=\"1\" p1=\"1\"/>", "<triangle v1=\"0\" v2=\"2\" v3=\"1\" paint_color=\"0C\"/>")
        val m = mesh(ThreeMfReader.read(file("a.3mf", zip(CONTENT, RELS, "3D/3dmodel.model" to model,
            "Metadata/project_settings.config" to "{\"filament_colour\":[\"#112233\",\"#445566\",\"#778899\"]}",
            "Metadata/model_settings.config" to "<config><object id=\"2\"><metadata key=\"name\" value=\"Base\"/><metadata key=\"extruder\" value=\"2\"/></object></config>"))))
        assertEquals("Base", m.groups[0].name)
        assertEquals(Rgba.parse("#445566"), m.groups[0].color)
        assertEquals(Rgba.parse("#112233"), m.groups[1].color)
        assertTrue(Rgba.parse("#778899") in m.colors!!)
    }

    @Test fun nestedThreeMf() {
        // un oggetto che contiene sé stesso non finisce mai
        val loop = MODEL.replace("</resources>", "<object id=\"9\"><components><component objectid=\"9\"/><component objectid=\"9\"/></components></object></resources>").replace("<item objectid=\"2\"/>", "<item objectid=\"9\"/>")
        assertUnreadable("troppi pezzi") { ThreeMfReader.read(file("a.3mf", zip(CONTENT, RELS, "3D/3dmodel.model" to loop))) }
        val parts = MODEL.replace("</resources>", "<object id=\"9\" name=\"Insieme\"><components><component objectid=\"2\" transform=\"1 0 0 0 1 0 0 0 1 5 0 0\"/></components></object></resources>")
            .replace("<build>.*</build>".toRegex(), "<build><item objectid=\"9\"/></build>").replace("inch", "millimeter")
        assertCube(mesh(ThreeMfReader.read(file("a.3mf", zip(CONTENT, RELS, "3D/3dmodel.model" to parts)))), 1.0, listOf(5.0, 0.0, 0.0))
        assertUnreadable { ThreeMfReader.read(file("a.3mf", zip(CONTENT))) }
    }

    @Test fun prusa() {
        val m = GcodeReader.read(file("a.gcode", PRUSA))
        checkPrusa(m)
        assertEquals("image/png", m.thumbnail!!.type)
    }

    private fun checkPrusa(m: Model) {
        val p = m.geometry as ToolPath
        assertEquals(2, p.layers.size)
        assertEquals(listOf(0.2f, 0.4f), p.heights.toList())
        assertEquals(setOf(Feature.OUTER, Feature.INFILL, Feature.SKIRT), p.used)
        // il bordo di adesione, largo 40, non fa parte dell'ingombro
        assertEquals(10.0, p.measures.min[0], 1e-6)
        assertEquals(30.0, p.measures.max[0], 1e-6)
        assertEquals(0.4, p.measures.max[2], 1e-6)
        val f = facts(m)
        assertEquals("1 h 2 min", f["Tempo"])
        assertEquals("1,23 m, 3,68 g", f["Filamento"])
        assertEquals("PETG", f["Materiale"])
        assertEquals("2 da 0,20 mm", f["Strati"])
        assertEquals("PrusaSlicer 2.7.1", f["Programma"])
    }

    @Test fun bambuPrint() {
        val code = "; BambuStudio 01.09.05.51\n; model printing time: 54m 10s; total estimated time: 1h 1m 2s\n; total filament length [mm] : 1000.00,500.00\n; total filament weight [g] : 3.00,1.50\n; filament_type = PLA;PLA\n" +
            "G90\nM83\n; CHANGE_LAYER\n; FEATURE: Outer wall\n; LINE_WIDTH: 0.42\nG1 X0 Y0 Z.2 F600\nG2 X20 Y0 I10 J0 E1\n; CHANGE_LAYER\nG1 Z.4\n; FEATURE: Sparse infill\nG3 X0 Y0 R10 E1\n"
        val m = GcodeReader.read(file("a.gcode", code))
        val p = m.geometry as ToolPath
        assertEquals(2, p.layers.size)
        assertEquals(setOf(Feature.OUTER, Feature.INFILL), p.used)
        // G2 da sinistra a destra passa sopra; G3 torna indietro dalla stessa parte
        assertEquals(10.0, p.measures.max[1], 0.03)
        assertEquals(0.0, p.measures.min[1], 1e-6)
        assertEquals("1 h 1 min", facts(m)["Tempo"])
        assertEquals("1,50 m, 4,50 g", facts(m)["Filamento"])
        assertEquals("PLA", facts(m)["Materiale"])
        // lo stesso dentro un .gcode.3mf
        val packed = ThreeMfReader.read(file("a.gcode.3mf", zip(CONTENT, RELS, "3D/3dmodel.model" to MODEL, "Metadata/plate_1.gcode" to code, "Metadata/plate_2.gcode" to "G1 X1")))
        assertEquals(2, (packed.geometry as ToolPath).layers.size)
        assertTrue(packed.warnings.any { "2 piatti" in it })
    }

    @Test fun cura() {
        val m = GcodeReader.read(file("a.gcode", ";FLAVOR:Marlin\n;TIME:5400\n;Filament used: 2.5m\n;Layer height: 0.2\n;Generated with Cura_SteamEngine 5.4.0\nM82\nG92 E0\nG1 X5 Y0 E3\n;LAYER_COUNT:2\n;LAYER:0\n;TYPE:WALL-OUTER\nG0 X0 Y0 Z0.2\nG1 X10 Y0 E4\n;TYPE:SKIN\nG1 X10 Y10 E5\n;LAYER:1\nG0 Z0.4\nG1 X0 Y0 E6\n"))
        val p = m.geometry as ToolPath
        assertEquals(setOf(Feature.OTHER, Feature.OUTER, Feature.SOLID), p.used)
        assertEquals(3, p.layers.size)
        assertEquals("1 h 30 min", facts(m)["Tempo"])
        assertTrue(facts(m)["Filamento"]!!.startsWith("2,50 m, circa"))
        assertEquals("3 da 0,20 mm", facts(m)["Strati"])
        assertEquals("Cura SteamEngine 5.4.0", facts(m)["Programma"])
    }

    @Test fun withoutNotes() {
        val p = GcodeReader.read(file("a.gcode", "G91\nN10 G1 X10 Y0 E1*55\ng1 z0.3\nG1 X-10 E1 (torna)\nG20\nG1 Y1 E.1\n")).geometry as ToolPath
        assertEquals(2, p.layers.size)
        assertEquals(25.4, p.measures.max[1], 1e-4)
        assertUnreadable("percorso") { GcodeReader.read(file("a.gcode", "G28\nG1 X10\nM104 S200\n")) }
        assertUnreadable("percorso") { GcodeReader.read(file("a.gcode", "ciao")) }
    }

    @Test fun thinned() {
        val code = StringBuilder("M83\n")
        for (l in 1..20) {
            code.append(";LAYER_CHANGE\n;TYPE:Perimeter\nG1 X70 Y50 Z${l * 0.2}\n")
            for (i in 0..1000) code.append("G1 X${"%.3f".format(java.util.Locale.ROOT, 50 + 20 * Math.cos(i * Math.PI / 500))} Y${"%.3f".format(java.util.Locale.ROOT, 50 + 20 * Math.sin(i * Math.PI / 500))} E.01\n")
        }
        val m = GcodeReader.read(file("a.gcode", code.toString()), 5_000)
        val p = m.geometry as ToolPath
        assertTrue("${p.count}", p.count in 500..5_000)
        assertEquals(20, p.layers.size)
        assertTrue(p.layers.toList().zipWithNext().all { (a, b) -> a < b } && p.layers.last() < p.count)
        assertTrue(m.warnings.any { "alleggerita" in it })
        assertEquals(40.0, p.measures.max[0] - p.measures.min[0], 0.01)
    }

    @Test fun binary() {
        for (compression in 0..3) for (packed in listOf(false, true)) {
            val m = GcodeReader.read(file("a.bgcode", binaryGcode(compression, packed)))
            checkPrusa(m)
            assertEquals("image/png", m.thumbnail!!.type)
        }
        val broken = binaryGcode(3, true)
        assertUnreadable { GcodeReader.read(file("a.bgcode", broken.copyOf(60))) }
    }

    @Test fun meatPack() {
        val text = "G1 X12.5 Y-3\nM104 S200\nG1 X1 E.5\n"
        assertEquals(text, String(MeatPack.unpack(meat(text))))
        assertArrayEquals("aaaaaaaaab".toByteArray(), Heatshrink.unpack(shrink("aaaaaaaaab".toByteArray(), 12), 10, 12, 4))
    }

    /** Tanti blocchi vuoti che dicono di contenere 32 MB: la memoria si prenota per quello che c'è. */
    @Test(timeout = 10_000) fun emptyBlocksOfBinaryGcode() {
        val block = little(14) { putShort(2); putShort(2); putInt(32 shl 20); putInt(0) }
        val file = little(10) { put("GCDE".toByteArray()); putInt(1); putShort(0) } + (1..20_000).fold(ByteArrayOutputStream()) { out, _ -> out.also { it.write(block) } }.toByteArray()
        assertUnreadable { GcodeReader.read(file("a.bgcode", file)) }
    }

    companion object {
        private val PNG = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 0)

        private const val MOVES = "G90\nM83\nG1 X0 Y0 Z0.2 F3000\n;LAYER_CHANGE\n;Z:0.2\n;HEIGHT:0.2\n;TYPE:Skirt/Brim\n;WIDTH:0.5\nG1 X40 Y0 E1\nG1 X10 Y10\n;TYPE:External perimeter\nG1 X30 Y10 E1\nG1 X30 Y30 E1\n" +
            "G1 E-2\n;LAYER_CHANGE\nG1 Z0.4\nG1 X10 Y10\nG1 E2\n;TYPE:Internal infill\nG1 X30 Y30 E1.5\n"

        val PRUSA = "; generated by PrusaSlicer 2.7.1 on 2024-01-01\n; thumbnail begin 16x16 16\n; ${java.util.Base64.getEncoder().encodeToString(PNG)}\n; thumbnail end\n$MOVES" +
            "; filament used [mm] = 1234.50\n; filament used [g] = 3.68\n; estimated printing time (normal mode) = 1h 2m 3s\n; filament_type = PETG\n; layer_height = 0.2\n"

        private val CONTENT = "[Content_Types].xml" to "<Types xmlns=\"x\"><Default Extension=\"model\" ContentType=\"application/vnd.ms-package.3dmanufacturing-3dmodel+xml\"/></Types>"
        private val RELS = "_rels/.rels" to "<Relationships xmlns=\"x\"><Relationship Id=\"r\" Type=\"http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel\" Target=\"/3D/3dmodel.model\"/></Relationships>"

        private val CUBE = "<mesh><vertices>${CORNERS.joinToString("") { "<vertex x=\"${it[0]}\" y=\"${it[1]}\" z=\"${it[2]}\"/>" }}</vertices><triangles>${FACES.chunked(3).joinToString("") { "<triangle v1=\"${it[0]}\" v2=\"${it[1]}\" v3=\"${it[2]}\"/>" }}</triangles></mesh>"

        private val MODEL = "<model unit=\"inch\" xmlns=\"http://schemas.microsoft.com/3dmanufacturing/core/2015/02\"><metadata name=\"Title\">Prova</metadata><resources><basematerials id=\"1\"><base name=\"a\" displaycolor=\"#FF0000\"/><base name=\"b\" displaycolor=\"#00FF00FF\"/></basematerials>" +
            "<object id=\"2\" name=\"Rosso\" pid=\"1\" pindex=\"0\">$CUBE</object><object id=\"3\" name=\"Dipinto\">${CUBE.replaceFirst("v3=\"1\"/>", "v3=\"1\" pid=\"1\" p1=\"1\"/>")}</object></resources>" +
            "<build><item objectid=\"2\"/><item objectid=\"3\" transform=\"-1 0 0 0 1 0 0 0 1 0 2 0\"/><item objectid=\"2\" printable=\"0\" transform=\"1 0 0 0 1 0 0 0 1 90 0 0\"/></build></model>"

        fun threeMf() = zip(CONTENT, RELS, "3D/3dmodel.model" to MODEL)

        fun binaryGcode(compression: Int = 3, packed: Boolean = true): ByteArray = ByteArrayOutputStream().apply {
            write(little(10) { put("GCDE".toByteArray()); putInt(1); putShort(1) })
            fun block(type: Int, extra: ByteArray, bytes: ByteArray, how: Int) {
                val data = when (how) {
                    1 -> ByteArray(bytes.size + 100).let { out -> Deflater().run { setInput(bytes); finish(); out.copyOf(deflate(out)) } }
                    2 -> shrink(bytes, 11)
                    3 -> shrink(bytes, 12)
                    else -> bytes
                }
                write(little(8) { putShort(type.toShort()); putShort(how.toShort()); putInt(bytes.size) })
                if (how != 0) write(little(4) { putInt(data.size) })
                write(extra)
                write(data)
                write(ByteArray(4))
            }
            block(0, ByteArray(2), "Producer=PrusaSlicer 2.7.1\n".toByteArray(), 0)
            block(5, little(6) { putShort(2); putShort(500); putShort(500) }, "qoif".toByteArray(), 0)
            block(5, little(6) { putShort(0); putShort(16); putShort(16) }, PNG, 0)
            block(4, ByteArray(2), "filament used [mm]=1234.50\nfilament used [g]=3.68\nestimated printing time (normal mode)=1h 2m 3s\n".toByteArray(), 0)
            block(2, ByteArray(2), "filament_type=PETG\nlayer_height=0.2\n".toByteArray(), 1)
            val at = MOVES.indexOf("G1 E-2")
            for (piece in listOf(MOVES.take(at), MOVES.drop(at))) block(1, little(2) { putShort(if (packed) 2 else 0) }, if (packed) meat(piece) else piece.toByteArray(), compression)
        }.toByteArray()

        /** Un MeatPack fatto alla buona: comandi compressi, commenti così come sono. */
        private fun meat(text: String): ByteArray = ByteArrayOutputStream().apply {
            val common = "0123456789. \nGX"
            for (line in text.trimEnd('\n').split('\n').map { it + "\n" }) {
                if (line.startsWith(";")) {
                    write(byteArrayOf(-1, -1, 250.toByte()))
                    write(line.toByteArray())
                    continue
                }
                write(byteArrayOf(-1, -1, 251.toByte()))
                for (pair in line.chunked(2)) {
                    val a = common.indexOf(pair[0]).let { if (it < 0) 15 else it }
                    val b = if (pair.length < 2) 12 else common.indexOf(pair[1]).let { if (it < 0) 15 else it }
                    write(a or (b shl 4))
                    if (a == 15) write(pair[0].code)
                    if (b == 15) write(pair[1].code)
                }
            }
        }.toByteArray()

        /** Heatshrink: ripete il byte di prima quando può, altrimenti lo scrive com'è. */
        private fun shrink(b: ByteArray, window: Int): ByteArray {
            val bits = StringBuilder()
            fun put(v: Int, n: Int) = bits.append(v.toString(2).padStart(n, '0'))
            var i = 0
            while (i < b.size) {
                var best = 0
                var back = 0
                for (d in 1..minOf(i, 1 shl window)) {
                    var n = 0
                    while (n < 16 && i + n < b.size && b[i + n] == b[i + n - d]) n++
                    if (n > best) { best = n; back = d }
                }
                if (best > 2) {
                    put(0, 1); put(back - 1, window); put(best - 1, 4)
                    i += best
                } else {
                    put(1, 1); put(b[i++].toInt() and 255, 8)
                }
            }
            return bits.chunked(8).map { it.padEnd(8, '0').toInt(2).toByte() }.toByteArray()
        }
    }
}
