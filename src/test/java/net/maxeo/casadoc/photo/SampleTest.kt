package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photo.decode.Pixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs

/** Quanto è lontano il canale più diverso; dove tutto è trasparente il colore non conta. */
fun distance(a: Pixels, b: Pixels): Int {
    assertEquals("misure", "${b.width} × ${b.height}", "${a.width} × ${a.height}")
    return a.argb.indices.maxOf { i ->
        val (p, q) = a.argb[i] to b.argb[i]
        if (p ushr 24 == 0 && q ushr 24 == 0) 0 else (0..3).maxOf { abs((p ushr it * 8 and 255) - (q ushr it * 8 and 255)) }
    }
}

/**
 * I campioni di src/test/resources/photo, fatti con altri programmi (Pillow, ffmpeg, tifffile, OpenEXR, OpenJPEG): ognuno deve dare
 * gli stessi punti dell'immagine di partenza, scritta accanto al suo nome in samples.txt con lo scarto ammesso.
 * Lo scarto più alto (10, ff.hdr) è quello che perde già il formato, che tiene un esponente solo per i tre colori.
 */
class SampleTest {
    private val folder = File("src/test/resources/photo")

    private class Sample(val file: File, val page: Int, val reference: File, val tolerance: Int)

    private val samples = File(folder, "samples.txt").readLines().map { line ->
        val (name, reference, tolerance) = line.split(' ')
        Sample(File(folder, name.substringBefore('#')), name.substringAfter('#', "0").toInt(), File(folder, reference), tolerance.toInt())
    }

    private fun read(file: File, page: Int = 0, max: Int = 1_000_000): Pixels = Input(file).use { f ->
        Decoders.decode(Decoders.find(f, file.extension) ?: throw AssertionError("nessun decodificatore"), f, onPc, max, page)
    }

    @Test fun samePixels() {
        val wrong = samples.mapNotNull { s ->
            try {
                val p = read(s.file, s.page)
                val d = distance(p, PcImages.read(s.reference))
                if (p.partial) "interrotto" else if (d > s.tolerance) "scarto $d" else null
            } catch (e: Throwable) {
                "$e ${e.stackTrace.firstOrNull()}"
            }?.let { "${s.file.name}#${s.page}: $it" }
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun smaller() {
        for (s in samples.filter { it.page == 0 }) {
            val whole = read(s.file)
            val p = read(s.file, max = 200)
            assertTrue(s.file.name, p.width * p.height <= 200 && p.sourceWidth == whole.width && p.sourceHeight == whole.height)
        }
    }

    /** File tagliati e con byte cambiati a caso: un'immagine o un messaggio, mai un'altra eccezione né un ciclo infinito. */
    @Test fun damaged() {
        val random = Random(5)
        for (s in samples.filter { it.page == 0 }) {
            val bytes = s.file.readBytes()
            for (turn in 0 until 24) {
                val b = if (turn % 4 == 0) bytes.copyOf(bytes.size * (turn + 1) / 25) else bytes.copyOf().also { for (i in 0..turn / 3) it[random.nextInt(if (turn % 2 == 0) it.size else minOf(400, it.size))] = random.nextInt().toByte() }
                val from = System.nanoTime()
                try {
                    Input(b).use { f -> Decoders.find(f, s.file.extension)?.let { Decoders.decode(it, f, { x -> runCatching { onPc.read(x) }.getOrNull() }, 100_000) } }
                } catch (e: PhotoException) {
                    assertTrue(e.message!!.isNotEmpty())
                } catch (e: Throwable) {
                    throw AssertionError("${s.file.name}, prova $turn", e)
                }
                val took = (System.nanoTime() - from) / 1_000_000
                assertTrue("${s.file.name}, prova $turn: $took ms", took < 8000)
            }
        }
    }
}
