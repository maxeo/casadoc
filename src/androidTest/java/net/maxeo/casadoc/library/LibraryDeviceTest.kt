package net.maxeo.casadoc.library

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.files.Progress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.system.measureTimeMillis

/** Quello che della libreria si prova solo su Android: gli zip con la password, che li scrive libarchive, e i tempi con tanti file. */
@RunWith(AndroidJUnit4::class)
class LibraryDeviceTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "library-test").also {
        it.deleteRecursively()
        it.mkdirs()
    }
    private val library = Library(File(folder, "library"))

    @After fun clean() {
        folder.deleteRecursively()
    }

    @Test fun zipWithPassword() {
        val inside = library.createFolder("Conti", null)
        library.createFile("segreto".byteInputStream(), "Nota.md", inside)
        val id = library.compress(emptyList(), listOf(inside), "Conti", null, ArchiveFormat.ZIP, CompressionLevel.NORMAL, "giusta", Progress())
        val zip = library.file(id)!!
        assertEquals("Conti.zip", zip.name)
        fun extract(password: String?, name: String) = Archives.open(zip, password).use { it.extractAll("", File(folder, name), Progress()) }
        assertTrue(assertThrows(PasswordException::class.java) { extract("sbagliata", "no") }.wrong)
        assertThrows(PasswordException::class.java) { extract(null, "senza") }
        extract("giusta", "si")
        assertEquals("segreto", File(folder, "si/Conti/Nota.md").readText())
    }

    @Test fun manyFiles() {
        val from = File(folder, "tanti").also { it.mkdirs() }
        for (i in 1..COUNT) File(from, "Nota $i.md").writeText("# Nota $i\n\nTesto di prova numero $i.\n")
        var target: String? = null
        val arriving = measureTimeMillis { target = library.adopt(from, "Tanti", null) }
        var all = emptyList<DocumentSummary>()
        val listing = measureTimeMillis { all = library.list() }
        assertEquals(COUNT, all.count { it.folder == target })
        val one = all.first { it.title == "Nota 1234.md" }
        val opening = measureTimeMillis { assertTrue(library.file(one.id)!!.readText().startsWith("# Nota 1234")) }
        val creating = measureTimeMillis { library.createFile("altra".byteInputStream(), "Nota 1.md", target) }
        assertTrue(library.list().any { it.title == "Nota 1 (2).md" })
        Log.i("LibraryDeviceTest", "$COUNT file: arrivo $arriving ms, elenco $listing ms, apertura $opening ms, uno nuovo $creating ms")
    }

    private companion object {
        const val COUNT = 2_000
    }
}
