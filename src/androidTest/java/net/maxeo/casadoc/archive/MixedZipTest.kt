package net.maxeo.casadoc.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Va fatta sul dispositivo: fino ad Android 12 il compressore di sistema rovinava la voce dopo un cambio di livello, su un PC no. */
@RunWith(AndroidJUnit4::class)
class MixedZipTest {
    @Test fun changingLevelKeepsEveryEntry() {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "mixed.zip")
        val noise = ByteArray(300_000).also(Random(7)::nextBytes)
        val text = "una riga che si ripete e si comprime\n".repeat(4000).toByteArray()
        val levels = listOf(Deflater.DEFAULT_COMPRESSION, 0, Deflater.DEFAULT_COMPRESSION, 0, 0, Deflater.BEST_SPEED, 0, Deflater.BEST_SPEED, Deflater.DEFAULT_COMPRESSION)
        fun data(i: Int) = if (levels[i] == 0) noise else text.copyOf(800 + i * 15_000)
        try {
            MixedZip(file.outputStream().buffered()).use { zip ->
                levels.forEachIndexed { i, level ->
                    zip.setLevel(level)
                    zip.putNextEntry(ZipEntry("$i"))
                    zip.write(data(i))
                    zip.closeEntry()
                }
            }
            ZipFile(file).use { zip -> for (i in levels.indices) assertArrayEquals("$i", data(i), zip.getInputStream(zip.getEntry("$i")).use { it.readBytes() }) }
        } finally {
            file.delete()
        }
    }
}
