package net.maxeo.casadoc.apps

import net.maxeo.casadoc.files.Progress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class AppExtractorTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun namesTheFileAfterTheApp() {
        assertEquals("WhatsApp 2.26.1.apk", AppExtractor.nameOf("WhatsApp", "2.26.1", 1))
        assertEquals("A B C 1 2.apks", AppExtractor.nameOf("A/B: C", "1/2", 3))
        assertEquals("app.apk", AppExtractor.nameOf("??", " ", 1))
    }

    @Test fun copiesOneApkAsItIsAndPutsMoreInAnArchive() {
        val parts = listOf("base.apk", "split_config.it.apk").mapIndexed { i, n -> File(temp.root, n).apply { writeBytes(ByteArray(300_000 + i) { (it * 7 + i).toByte() }) } }
        val one = File(temp.root, "uno.apk").also { AppExtractor.write(parts.take(1), it, Progress()) }
        assertArrayEquals(parts[0].readBytes(), one.readBytes())
        var last = 0L to 0L
        val all = File(temp.root, "tutto.apks").also { AppExtractor.write(parts, it, Progress { done, total, _ -> last = done to total }) }
        assertEquals(600_001L to 600_001L, last)
        ZipFile(all).use { zip ->
            assertEquals(parts.map { it.name }, zip.entries().asSequence().map { it.name }.toList())
            for (p in parts) assertArrayEquals(p.readBytes(), zip.getInputStream(zip.getEntry(p.name)).readBytes())
        }
    }
}
