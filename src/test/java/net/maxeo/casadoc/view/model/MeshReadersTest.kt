package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.model.ModelSamples.CORNERS
import net.maxeo.casadoc.view.model.ModelSamples.FACES
import net.maxeo.casadoc.view.model.ModelSamples.assertCube
import net.maxeo.casadoc.view.model.ModelSamples.assertUnreadable
import net.maxeo.casadoc.view.model.ModelSamples.binaryStl
import net.maxeo.casadoc.view.model.ModelSamples.file
import net.maxeo.casadoc.view.model.ModelSamples.mesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class MeshReadersTest {
    private val textStl = "solid cubo di prova\n" + FACES.chunked(3).joinToString("") { f ->
        "facet normal 0 0 0\n outer loop\n${f.joinToString("") { i -> "  vertex ${CORNERS[i].joinToString(" ") { "%e".format(java.util.Locale.ROOT, it * 10) }}\n" }} endloop\nendfacet\n"
    } + "endsolid\n"

    @Test fun textCube() {
        val m = mesh(StlReader.read(file("a.stl", textStl)))
        assertCube(m)
        assertEquals("cubo di prova", m.groups.single().name)
        // ogni angolo del cubo ha tre normali nette
        assertEquals(24, m.positions.size / 3)
    }

    @Test fun binaryCube() {
        assertCube(mesh(StlReader.read(file("a.stl", binaryStl()))))
        // «solid» in testa a un binario, come fanno molti programmi
        assertCube(mesh(StlReader.read(file("a.stl", binaryStl(header = "solid facet".toByteArray())))))
    }

    @Test fun stlColors() {
        val own = mesh(StlReader.read(file("a.stl", binaryStl { 0x8000 or (31 shl 10) })))
        assertCube(own)
        assertTrue(own.colors!!.all { it == Rgba.of(255, 0, 0) })
        val header = "COLOR=".toByteArray() + byteArrayOf(0, 0, 255.toByte(), 255.toByte())
        val magics = mesh(StlReader.read(file("a.stl", binaryStl(header = header) { if (it < 6) 31 else 0x8000 })))
        assertEquals(Rgba.of(0, 0, 255), magics.groups.single().color)
        assertEquals(setOf(0, Rgba.of(255, 0, 0)), magics.colors!!.toSet())
        assertCube(magics)
    }

    @Test fun brokenStl() {
        val short = StlReader.read(file("a.stl", binaryStl(declared = Int.MAX_VALUE)))
        assertEquals(12L, mesh(short).measures.triangles)
        assertTrue(short.warnings.single().contains("incompleto"))
        val half = mesh(StlReader.read(file("a.stl", binaryStl().copyOf(84 + 50 * 5 + 20))))
        assertEquals(5L, half.measures.triangles)
        assertEquals(false, half.measures.closed)
        assertTrue(half.measures.open > 0 && !half.measures.nearlyClosed)
        assertUnreadable { StlReader.read(file("a.stl", "non sono un modello")) }
        assertUnreadable { StlReader.read(file("a.stl", "solid vuoto\nendsolid\n")) }
        val nan = binaryStl().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putFloat(84 + 12, Float.NaN) }
        assertEquals(11L, mesh(StlReader.read(file("a.stl", nan))).measures.triangles)
        assertTrue(StlReader.read(file("a.stl", nan)).warnings.isNotEmpty())
    }

    @Test fun insideOut() {
        val b = MeshBuilder()
        val v = DoubleArray(9)
        for (f in FACES.chunked(3)) {
            for (k in 0..2) CORNERS[f[2 - k]].map { it * 10 }.toDoubleArray().copyInto(v, 3 * k)
            b.triangle(v)
        }
        val m = b.build()
        assertCube(m)
        // girata: la normale della faccia sotto guarda in basso
        val i = (0 until m.positions.size / 3).first { m.positions[3 * it + 2] == 0f && m.normals[it] ushr 20 and 0x3ff == (-511 and 0x3ff) }
        assertNotNull(i)
    }

    @Test fun flippedFace() {
        val b = MeshBuilder()
        val v = DoubleArray(9)
        FACES.chunked(3).forEachIndexed { t, f ->
            for (k in 0..2) CORNERS[f[if (t == 0) 2 - k else k]].copyInto(v, 3 * k)
            b.triangle(v)
        }
        val s = b.build().measures
        assertEquals(true, s.closed)
        assertTrue(s.flipped)
    }

    private val objCube = CORNERS.joinToString("") { "v ${it.joinToString(" ") { c -> "${c * 10}" }}\n" } + "o Cubo\nf 1/1/1 4/2/1 3/3/1 2/4/1\nf 5 6 7 8\nf -8 -7 -3 -4\nf 2 3 7 6\nf 3 4 8 7\nf 4 1 5 8\n"

    @Test fun obj() {
        val m = mesh(ObjReader.read(file("a.obj", objCube)))
        assertCube(m)
        assertEquals("Cubo", m.groups.single().name)
    }

    @Test fun objGroupsAndColors() {
        val m = ObjReader.read(file("a.obj", objCube.replace("f 5 6", "usemtl Rosso\nf 5 6").replace("f 2 3 7", "usemtl altro\nf 2 3 7")))
        assertCube(mesh(m))
        assertEquals(3, mesh(m).groups.size)
        assertEquals(Palette.named("rosso"), mesh(m).groups[1].color)
        assertTrue(m.warnings.any { ".mtl" in it })
        val tinted = mesh(ObjReader.read(file("a.obj", "v 0 0 0 1 0 0\nv 1 0 0 0 1 0\nv 0 1 0 0 0 1\nf 1 2 3\n")))
        assertEquals(setOf(Rgba.of(255, 0, 0), Rgba.of(0, 255, 0), Rgba.of(0, 0, 255)), tinted.colors!!.toSet())
    }

    @Test fun brokenObj() {
        val m = ObjReader.read(file("a.obj", objCube + "f 1 2 999999999\nf 0 1 2\nf\nf 1\n"))
        assertCube(mesh(m))
        assertTrue(m.warnings.any { "rovinati" in it })
        assertUnreadable { ObjReader.read(file("a.obj", "niente")) }
        assertUnreadable { ObjReader.read(file("a.obj", "v 0 0 0\nv 1 1 1\n")) }
    }

    private fun plyHeader(format: String, vertices: Any = 8, faces: Any = 12) = "ply\nformat $format 1.0\ncomment prova\nelement vertex $vertices\nproperty float x\nproperty float y\nproperty float z\n" +
        "property uchar red\nproperty uchar green\nproperty uchar blue\nelement face $faces\nproperty list uchar int vertex_indices\nend_header\n"

    private fun plyBody(order: ByteOrder) = ByteBuffer.allocate(8 * 15 + 12 * 13).order(order).apply {
        for (c in CORNERS) {
            for (x in c) putFloat((x * 10).toFloat())
            put(byteArrayOf(10, 20, 200.toByte()))
        }
        for (f in FACES.chunked(3)) {
            put(3)
            f.forEach(::putInt)
        }
    }.array()

    @Test fun ply() {
        val text = plyHeader("ascii") + CORNERS.joinToString("") { "${it[0] * 10} ${it[1] * 10} ${it[2] * 10} 10 20 200\n" } + FACES.chunked(3).joinToString("") { "3 ${it.joinToString(" ")}\n" }
        for (f in listOf(file("a.ply", text), file("a.ply", plyHeader("binary_little_endian").toByteArray() + plyBody(ByteOrder.LITTLE_ENDIAN)), file("a.ply", plyHeader("binary_big_endian").toByteArray() + plyBody(ByteOrder.BIG_ENDIAN)))) {
            val m = mesh(PlyReader.read(f))
            assertCube(m)
            assertTrue(m.colors!!.all { it == Rgba.of(10, 20, 200) })
        }
    }

    @Test fun brokenPly() {
        val body = plyBody(ByteOrder.LITTLE_ENDIAN)
        val cut = PlyReader.read(file("a.ply", plyHeader("binary_little_endian", faces = Long.MAX_VALUE).toByteArray() + body))
        assertCube(mesh(cut))
        assertTrue(cut.warnings.any { "incompleto" in it })
        assertUnreadable("incompleto") { PlyReader.read(file("a.ply", plyHeader("binary_little_endian", vertices = 2_000_000_000).toByteArray() + body)) }
        assertUnreadable("punti sparsi") { PlyReader.read(file("a.ply", plyHeader("binary_little_endian", faces = 0).toByteArray() + body)) }
        assertUnreadable { PlyReader.read(file("a.ply", "ply\nformat ascii 1.0\nelement vertex 99999999999999\nend_header\n")) }
        assertUnreadable { PlyReader.read(file("a.ply", "ply\nformat")) }
        assertUnreadable { PlyReader.read(file("a.ply", "altro")) }
    }

    /** Una sfera di raggio 50 a [n] spicchi, che ha circa 2n² triangoli. */
    private fun sphere(n: Int, limit: Int): MeshBuilder {
        val b = MeshBuilder(limit)
        fun at(i: Int, j: Int) = (PI * i / n to 2 * PI * (j % (2 * n)) / (2 * n)).let { (a, c) -> if (i == 0 || i == n) listOf(0.0, 0.0, if (i == 0) 50.0 else -50.0) else listOf(50 * sin(a) * cos(c), 50 * sin(a) * sin(c), 50 * cos(a)) }
        for (i in 0 until n) for (j in 0 until 2 * n) {
            val q = listOf(at(i, j), at(i + 1, j), at(i + 1, j + 1), at(i, j + 1))
            if (i < n - 1) b.triangle((q[0] + q[1] + q[2]).toDoubleArray())
            if (i > 0) b.triangle((q[0] + q[2] + q[3]).toDoubleArray())
        }
        return b
    }

    @Test fun smooth() {
        val m = sphere(60, MeshBuilder.LIMIT).build()
        assertEquals(true, m.measures.closed)
        // liscia: nessuno spigolo e un vertice solo per punto, con la normale che esce dal centro
        assertEquals(0, m.edges.size)
        assertEquals(59 * 120 + 2, m.positions.size / 3)
        for (i in m.normals.indices) {
            val n = List(3) { k -> (m.normals[i] shl (22 - 10 * k) shr 22) / 511.0 }
            val p = List(3) { m.positions[3 * i + it] / 50.0 }
            assertTrue(n[0] * p[0] + n[1] * p[1] + n[2] * p[2] > 0.995)
        }
    }

    @Test fun almostEqual() {
        val b = MeshBuilder()
        val v = DoubleArray(9)
        FACES.chunked(3).forEachIndexed { t, f ->
            for (k in 0..2) CORNERS[f[k]].map { it * 10 + if (t % 2 == 0) 1e-12 else -1e-12 }.toDoubleArray().copyInto(v, 3 * k)
            b.triangle(v)
        }
        assertCube(b.build())
    }

    @Test fun nearlyClosed() {
        val b = sphere(60, MeshBuilder.LIMIT)
        b.triangle(doubleArrayOf(0.0, 0.0, 50.0, 1.0, 0.0, 60.0, 0.0, 1.0, 60.0))
        val s = b.build().measures
        assertEquals(3, s.open)
        assertTrue(s.nearlyClosed)
    }

    @Test fun simplified() {
        val whole = sphere(150, MeshBuilder.LIMIT).build()
        val b = sphere(150, 20_000)
        val m = b.build()
        assertTrue("${m.indices.size / 3}", m.indices.size / 3 in 3_000..20_000)
        // le misure sono quelle del modello intero
        assertEquals(whole.measures.volume, m.measures.volume, 1e-6)
        assertEquals(whole.measures.triangles, m.measures.triangles)
        assertNull(m.measures.closed)
        assertTrue(b.warnings().any { "alleggerita" in it })
        for (i in 0 until m.positions.size / 3) assertEquals(50.0, sqrt(List(3) { m.positions[3 * i + it].toDouble() }.sumOf { it * it }), 1.5)
    }

    @Test fun tables() {
        val m = mesh(StlReader.read(file("a.stl", binaryStl())))
        val bytes = m.resource("mesh/positions/0")!!.bytes
        assertEquals(m.positions.size * 4, bytes.size)
        assertEquals(m.positions[5], ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getFloat(20))
        for (bad in listOf("mesh/positions/1", "mesh/positions/-1", "mesh/positions/99999999", "mesh/altro/0", "mesh/colors/0", "mesh", "mesh/positions/a")) assertNull(bad, m.resource(bad))
    }

    @Test fun page() {
        val evil = objCube.replace("Cubo", "<script>alert(1)</script>\"'") + "o Altro\nf 1 2 3\n"
        ModelReader.open(file("a.obj", evil), "a.obj").use { s ->
            val html = s.html(0)
            assertTrue("<script>" !in html)
            assertTrue("&lt;script&gt;" in html)
            assertTrue("10,0 × 10,0 × 10,0 mm" in html)
            assertNotNull(s.resource("mesh/indices/0"))
            assertNull(s.resource("thumbnail"))
        }
        assertUnreadable("vuoto") { ModelReader.open(file("a.stl", ""), "a.stl") }
    }

    /** I file mandati senza estensione si riconoscono da come cominciano. */
    @Test fun withoutExtension() {
        for (bytes in listOf(binaryStl(), textStl.toByteArray(), objCube.toByteArray(), GltfReaderTest.cube(), PrintFilesTest.threeMf(), PrintFilesTest.binaryGcode(), PrintFilesTest.PRUSA.toByteArray(), DrawingFilesTest.DXF.toByteArray(), DrawingFilesTest.STEP.toByteArray(),
            plyHeader("binary_little_endian").toByteArray() + plyBody(ByteOrder.LITTLE_ENDIAN))) ModelReader.open(file("allegato", bytes), "allegato").use { assertTrue(it.html(0).isNotEmpty()) }
    }

    /** Nessun file tagliato o con byte cambiati può far cadere il lettore. */
    @Test fun damaged() {
        val random = java.util.Random(7)
        val good = listOf("a.stl" to binaryStl(), "a.stl" to textStl.toByteArray(), "a.obj" to objCube.toByteArray(), "a.ply" to plyHeader("binary_little_endian").toByteArray() + plyBody(ByteOrder.LITTLE_ENDIAN),
            "a.glb" to GltfReaderTest.cube(), "a.bgcode" to PrintFilesTest.binaryGcode(), "a.dxf" to DrawingFilesTest.DXF.toByteArray(), "a.step" to DrawingFilesTest.STEP.toByteArray(), "a.3mf" to PrintFilesTest.threeMf(), "a.gcode" to PrintFilesTest.PRUSA.toByteArray())
        for ((name, bytes) in good) repeat(60) { n ->
            val b = if (n % 3 == 0) bytes.copyOf(random.nextInt(bytes.size)) else bytes.copyOf()
            if (n % 3 != 0 && b.isNotEmpty()) repeat(1 + n / 6) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
            val f = file(name, b)
            try {
                ModelReader.open(f, name).use { it.html(0) }
            } catch (_: UnreadableException) {
            } catch (_: java.io.IOException) { // PageServer lo dice già in italiano
            }
            f.delete()
        }
    }

    @Test fun numbers() {
        fun n(s: String, exponent: Boolean = true) = LineScanner(s.byteInputStream()).let { it.next(); it.number(exponent) }
        assertEquals(-1.25e-3, n(" -1.25e-3 "), 1e-18)
        assertEquals(0.1f, n("0.1").toFloat())
        assertEquals(12.0, n("12E4", false), 0.0)
        assertEquals(1e30, n("1e30"), 1e16)
        assertTrue(n("abc").isNaN())
        assertTrue(n("nan").isNaN())
        assertEquals("1.234.567", quantity(1234567))
        assertEquals("12,3", Formats.measure(12.34))
        assertEquals("0", Formats.measure(-0.2, 0))
    }

    @Test(timeout = 20_000) fun brokenTrianglesCountToo() = assertUnreadable {
        val broken = DoubleArray(9) { Double.NaN }
        MeshBuilder().run { repeat(60_000_001) { triangle(broken) } }
    }
}
