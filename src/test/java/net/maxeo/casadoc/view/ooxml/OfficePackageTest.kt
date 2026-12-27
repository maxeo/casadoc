package net.maxeo.casadoc.view.ooxml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Uno zip in cui l'indice dice, per la sua unica voce, [said] byte invece di quelli veri. */
internal fun mismatched(file: File, name: String, content: ByteArray, said: Int): File {
    ZipOutputStream(file.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }
    val b = file.readBytes()
    // nell'indice la misura sta a 24 byte dalla firma «PK\1\2»
    val at = (b.size - 4 downTo 0).first { b[it] == 'P'.code.toByte() && b[it + 1] == 'K'.code.toByte() && b[it + 2] == 1.toByte() && b[it + 3] == 2.toByte() }
    for (i in 0 until 4) b[at + 24 + i] = (said ushr (8 * i)).toByte()
    return file.apply { writeBytes(b) }
}

class OfficePackageTest {
    @get:Rule val temp = TemporaryFolder()

    /** I limiti valgono sui byte veri, non su quelli scritti nell'indice. */
    @Test fun sizesAreTheRealOnes() {
        OfficePackage.open(mismatched(temp.newFile(), "word/media/a.png", ByteArray(8 shl 20), 100)).use { p ->
            assertEquals(100L, p.size("word/media/a.png"))
            assertThrows(IOException::class.java) { p.bytes("word/media/a.png") }
            assertThrows(IOException::class.java) { PackageImages(p).resource("word/media/a.png") }
        }
    }

    // un programma distratto che sbaglia di poco non toglie il documento a nessuno
    @Test fun smallMistakesAreForgiven() = OfficePackage.open(mismatched(temp.newFile(), "word/document.xml", "<a>ciao</a>".toByteArray(), 0)).use { p ->
        assertEquals("ciao", p.xml("word/document.xml")!!.text)
        assertTrue(p.has("word/document.xml"))
    }
}
