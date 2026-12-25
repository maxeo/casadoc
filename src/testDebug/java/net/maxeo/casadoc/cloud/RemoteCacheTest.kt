package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.files.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemoteCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val server by lazy { temp.newFolder("server") }
    private val home by lazy { temp.newFolder("cache") }
    private var trouble = FolderStore.Trouble()
    private val store by lazy { FolderStore(server, emptySet()) { trouble } }
    private var open = emptySet<File>()
    private fun cache(limit: Long = 1000) = RemoteCache(home, limit) { open }
    private fun fetch(name: String, c: RemoteCache = cache()) = c.fetch("a", store, store.entry("/$name"), Progress()).file

    @Test fun downloadedOnce() {
        val there = File(server, "a.txt").apply { writeText("uno") }
        val first = fetch("a.txt")
        assertEquals("uno", first.readText())
        assertEquals("a.txt", first.name)
        assertEquals(first, fetch("a.txt"))
        assertEquals(1, store.calls.count { it.startsWith("read") })
        there.writeText("due!")
        val second = fetch("a.txt")
        assertEquals("due!", second.readText())
        assertNotEquals(first, second)
        // quello che si stava guardando resta com'era
        assertEquals("uno", first.readText())
    }

    @Test fun halfFileIsNeverShown() {
        File(server, "a.txt").writeText("x".repeat(300_000))
        trouble = FolderStore.Trouble(drop = 100_000)
        assertThrows(RemoteException::class.java) { fetch("a.txt") }
        assertEquals(emptyList<File>(), home.walk().filter { it.isFile }.toList())
    }

    @Test fun editedCopyIsDownloadedAgain() {
        File(server, "a.txt").writeText("uno")
        val f = fetch("a.txt")
        f.writeText("modificato qui")
        cache().edited(f)
        assertEquals("uno", fetch("a.txt").readText())
    }

    @Test fun oldestGoFirstButNotTheOnesOnScreen() {
        for (n in 1..4) File(server, "$n.bin").writeBytes(ByteArray(400))
        val files = (1..3).map { n -> fetch("$n.bin", cache(10_000)).also { it.parentFile!!.setLastModified(n * 1_000_000L) } }
        open = setOf(files[0])
        val last = fetch("4.bin")
        assertTrue(files[0].exists() && last.exists())
        assertFalse(files[1].exists() || files[2].exists())
    }

    @Test fun forgottenWithItsConnection() {
        File(server, "a.txt").writeText("uno")
        val f = fetch("a.txt")
        cache().forget("a")
        assertFalse(f.exists())
    }
}
