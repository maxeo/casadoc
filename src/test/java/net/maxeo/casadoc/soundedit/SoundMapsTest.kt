package net.maxeo.casadoc.soundedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** L'onda di un audio se ne va con lui: in cassaforte, eliminato, o in una cartella col lucchetto che si chiude. */
class SoundMapsTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder by lazy { File(temp.root, "sound-maps") }
    private val shut = HashSet<File>()
    private var scans = 0
    private var during: () -> Unit = {}
    private lateinit var maps: SoundMaps

    /** Come dopo aver riaperto l'app. */
    @Before fun reopen() {
        maps = SoundMaps(folder, { f -> shut.any(f::startsWith) }) { _, _ ->
            scans++
            during()
            SoundMap(8000, 1, 8000, ByteArray(100), emptyList())
        }
    }

    private fun home(i: Int) = File(temp.root, "library/documents/0000000$i-0000-0000-0000-000000000000")
    private fun sound(i: Int, name: String = "voce.ogg") = File(home(i), "file/$name").also { it.parentFile!!.mkdirs() }.also { it.writeText("suono $i") }
    private fun kept() = folder.list().orEmpty().toSet()
    private fun read(f: File) = maps.of(f) {}

    @Test fun staysOnDisk() {
        val f = sound(1)
        read(f)
        assertNotNull(maps.known(f))
        reopen()
        assertNull(maps.known(f))
        read(f)
        assertEquals(1, scans)
        maps.tidy()
        assertNotNull("il file c'è ancora", maps.known(f))
        assertEquals(1, kept().size)
    }

    @Test fun goesIntoTheVault() {
        val (other, f) = sound(1) to sound(2)
        read(other)
        val before = kept()
        read(f)
        // quella di prima, fatta col nome che aveva
        val new = File(f.parentFile, "altro nome.ogg")
        assertEquals(true, f.renameTo(new))
        read(new)
        assertEquals(3, kept().size)
        home(2).deleteRecursively()
        maps.forget(new)
        assertEquals(before, kept())
        assertNotNull(maps.known(other))
        assertNull(maps.known(new))
    }

    /** Chi sposta dimentica prima e dopo: fra le due volte l'originale c'è ancora, e la lettura può finire proprio lì. */
    @Test fun goesWhileItIsRead() {
        val f = sound(1)
        during = { maps.forget(f) }
        read(f)
        assertEquals(emptySet<String>(), kept())
        assertNull(maps.known(f))
        during = {}
        read(f)
        assertEquals("la prossima si tiene", 1, kept().size)
    }

    @Test fun deleted() {
        val (other, f, late) = List(3, ::sound)
        read(other)
        val before = kept()
        read(f)
        home(1).deleteRecursively()
        maps.tidy()
        assertEquals(before, kept())
        assertNull(maps.known(f))
        during = { home(2).renameTo(File(temp.root, "cestino")) }
        read(late)
        assertEquals(before, kept())
        // senza il nome del file non si sa di chi è
        File(folder, "vecchia").writeBytes(byteArrayOf(0, 0, 0, 1, 2, 3))
        File(folder, "a metà.part").writeText("")
        reopen()
        maps.tidy()
        assertEquals(before, kept())
    }

    @Test fun lockedFolder() {
        val (open, f) = sound(1) to sound(2)
        read(open)
        val before = kept()
        read(f)
        shut += home(2)
        maps.tidy()
        assertEquals(before, kept())
        assertNull(maps.known(f))
        read(f)
        assertEquals("chiusa non se ne tiene", before, kept())
        // si chiude e si riapre prima che la lettura finisca
        shut.clear()
        during = {
            shut += home(2)
            maps.tidy()
            shut.clear()
        }
        read(f)
        assertEquals(before, kept())
        assertNull(maps.known(f))
    }
}
