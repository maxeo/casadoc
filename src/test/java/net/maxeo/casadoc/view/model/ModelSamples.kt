package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Pezzi comuni alle prove dei modelli: un cubo da scrivere in ogni formato, e file temporanei. */
internal object ModelSamples {
    val CORNERS = listOf(0 to (0 to 0), 1 to (0 to 0), 1 to (1 to 0), 0 to (1 to 0), 0 to (0 to 1), 1 to (0 to 1), 1 to (1 to 1), 0 to (1 to 1)).map { (x, yz) -> doubleArrayOf(x.toDouble(), yz.first.toDouble(), yz.second.toDouble()) }
    val FACES = listOf(0, 2, 1, 0, 3, 2, 4, 5, 6, 4, 6, 7, 0, 1, 5, 0, 5, 4, 1, 2, 6, 1, 6, 5, 2, 3, 7, 2, 7, 6, 3, 0, 4, 3, 4, 7)

    fun file(name: String, bytes: ByteArray): File = File.createTempFile("model", "-$name").apply {
        deleteOnExit()
        writeBytes(bytes)
    }

    fun file(name: String, text: String) = file(name, text.toByteArray())

    fun little(size: Int, put: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(put).array()

    fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, text) in entries) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()) } }
    }.toByteArray()

    /** I triangoli del cubo di lato [side] come STL binario. */
    fun binaryStl(side: Double = 10.0, header: ByteArray = ByteArray(80), declared: Int = 12, color: (Int) -> Int = { 0 }) = little(84 + 12 * 50) {
        put(header.copyOf(80))
        putInt(declared)
        for (t in 0 until 12) {
            repeat(3) { putFloat(0f) }
            for (k in 0..2) for (v in CORNERS[FACES[3 * t + k]]) putFloat((v * side).toFloat())
            putShort(color(t).toShort())
        }
    }

    fun mesh(m: Model) = m.geometry as Mesh

    /** Un cubo chiuso di lato [side], nel punto [at]. */
    fun assertCube(m: Mesh, side: Double = 10.0, at: List<Double> = listOf(0.0, 0.0, 0.0)) {
        for (i in 0..2) {
            assertEquals(at[i], m.measures.min[i], side * 1e-5)
            assertEquals(at[i] + side, m.measures.max[i], side * 1e-5)
        }
        assertEquals(side * side * side, m.measures.volume, side * side * side * 1e-4)
        assertEquals(6 * side * side, m.measures.area, side * side * 1e-3)
        assertEquals(12L, m.measures.triangles)
        assertEquals(true, m.measures.closed)
        assertEquals(12 * 3, m.indices.size)
        assertEquals("gli spigoli di un cubo sono dodici", 24, m.edges.size)
        assertTrue(m.indices.all { it in 0 until m.positions.size / 3 })
    }

    fun assertUnreadable(part: String = "", block: () -> Unit) = try {
        block()
        fail("doveva essere illeggibile")
    } catch (e: UnreadableException) {
        assertTrue(e.message, part in e.message!!)
    }
}
