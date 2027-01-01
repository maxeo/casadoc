package net.maxeo.casadoc.audio

import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.convert.media.MatroskaWriter
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** La copia in cui ci si può spostare se ne va col suo documento, comunque si chiamasse quando la si è fatta. */
class SeekableAudioTest {
    @get:Rule val temp = TemporaryFolder()
    private val library by lazy { Library(File(temp.root, "library")) }
    private val folder by lazy { File(temp.root, "audio") }

    private fun sound(name: String): String {
        val file = temp.newFile()
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 2, 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
        MatroskaWriter(file, true, listOf(MatroskaWriter.Track("A_OPUS", head, rate = 48_000, channels = 2, delay = 6_500_000))).use { w ->
            for (i in 0 until 50) w.write(0, byteArrayOf(-4, i.toByte()), 2, i * 20_000L, true)
            w.finish(1_000_000)
        }
        return library.createFile(file.inputStream(), name, null)
    }

    private fun listen(id: String) = runBlocking { assertNotNull(SeekableAudio.copy(library.file(id)!!, folder)) }
    private fun enters(id: String) = SeekableAudio.forget(library.file(id)!!, folder)
    private fun left() = folder.list().orEmpty().size

    @Test fun theCopyGoesWithItsDocument() {
        val (one, other) = List(2) { sound("voce$it.webm") }
        val stays = ArrayList<String>()
        fun check(what: String) {
            if (left() != 0) stays += what
            folder.deleteRecursively()
        }
        listen(one)
        enters(other)
        assertEquals("quella di un altro resta", 1, folder.list().orEmpty().count { it.endsWith(".ogg") })
        enters(one)
        check("com'era")
        listen(one)
        library.rename(one, "nuovo")
        enters(one)
        check("rinominato")
        listen(one)
        library.trash(one)
        SeekableAudio.forget(File(library.trash, "$one/file/nuovo.webm"), folder)
        check("dal cestino")
        assertEquals(emptyList<String>(), stays)
    }
}
