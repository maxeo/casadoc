package net.maxeo.casadoc.samplefiles

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SampleFilesTest {
    @get:Rule val temp = TemporaryFolder()

    private val data = ByteArray(300_000) { (it * 7 % 251).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val pack = SamplePack("it", "https://github.com/maxeo/casadoc/releases/download/samples-1/samples-it.zip", data.size.toLong(), sha(data))
    private val target by lazy { File(temp.root, "samples.zip") }

    private fun answer(code: Int, body: ByteArray = ByteArray(0), location: String? = null) =
        Response(code, { if (it.equals("Location", true)) location else null }, body.inputStream()) {}

    /** Un server finto: [routes] dice che cosa risponde a ogni indirizzo, [asked] si segna le richieste. */
    private class Server(val routes: Map<String, () -> Response>) {
        val asked = ArrayList<Request>()
        fun send(r: Request): Response {
            asked += r
            return routes[r.url]?.invoke() ?: throw AssertionError("chiesto ${r.url}")
        }
    }

    private fun fetch(server: Server, pack: SamplePack = this.pack, progress: Progress = Progress()) = SampleDownload(server::send).fetch(pack, target, progress)

    private fun problem(block: () -> Unit) = assertThrows(SampleException::class.java, block).problem

    @Test fun followsGitHubRedirectsAndChecksTheFile() {
        val asset = "https://release-assets.githubusercontent.com/github-production-release-asset/1?sig=x"
        val server = Server(mapOf(pack.url to { answer(302, location = asset) }, asset to { answer(200, data) }))
        fetch(server)
        assertTrue(target.readBytes().contentEquals(data))
        // niente che dica chi scarica: solo il nome dell'app
        for (r in server.asked) assertEquals(setOf("User-Agent", "Accept"), r.headers.keys)
        assertEquals("CasaDoc", server.asked[0].headers["User-Agent"])
    }

    @Test fun wrongSizeOrHashIsThrownAway() {
        for (body in listOf(data.copyOf(data.size - 1), data + 1, data.copyOf().also { it[5] = 0 })) {
            assertEquals(SampleProblem.MISMATCH, problem { fetch(Server(mapOf(pack.url to { answer(200, body) }))) })
            assertFalse(target.exists())
        }
    }

    @Test fun redirectsOnlyToGitHubOverHttps() {
        for (elsewhere in listOf("https://example.com/samples.zip", "http://objects.githubusercontent.com/x", "https://github.com.example.com/x",
            "https://user" + "@" + "github.com/x", "https://github.com:8443/x", "ftp://github.com/x")) {
            val server = Server(mapOf(pack.url to { answer(301, location = elsewhere) }))
            assertEquals(elsewhere, SampleProblem.BROKEN, problem { fetch(server) })
            assertEquals("non si va $elsewhere", 1, server.asked.size)
            assertFalse(target.exists())
        }
        assertTrue(SampleDownload.allowed("https://objects.githubusercontent.com/a"))
        assertTrue(SampleDownload.allowed(pack.url))
    }

    @Test fun endlessRedirectsStop() {
        val server = Server(mapOf(pack.url to { answer(302, location = pack.url) }))
        assertEquals(SampleProblem.BROKEN, problem { fetch(server) })
        assertTrue(server.asked.size <= 6)
    }

    @Test fun noNetworkSaysSoAndLeavesNothing() {
        val server = Server(mapOf(pack.url to { throw RemoteException(RemoteProblem.OFFLINE, "rete: UnknownHostException") }))
        assertEquals(SampleProblem.OFFLINE, problem { fetch(server) })
        assertFalse(target.exists())
        assertEquals(SampleProblem.BROKEN, problem { fetch(Server(mapOf(pack.url to { answer(404) }))) })
    }

    @Test fun cancellingHalfwayLeavesNothing() {
        lateinit var progress: Progress
        progress = Progress { done, _, _ -> if (done > 100_000) progress.cancel() }
        assertThrows(CancellationException::class.java) { fetch(Server(mapOf(pack.url to { answer(200, data) })), progress = progress) }
        assertFalse(target.exists())
    }

    @Test fun languageChoosesThePack() {
        assertEquals("it", SamplePacks.forLanguage(Locale.ITALIAN).language)
        assertEquals("it", SamplePacks.forLanguage(Locale.forLanguageTag("it-CH")).language)
        for (other in listOf(Locale.ENGLISH, Locale.GERMAN, Locale.JAPANESE, Locale.forLanguageTag("pt-BR"), Locale.SIMPLIFIED_CHINESE))
            assertEquals("en", SamplePacks.forLanguage(other).language)
        for (p in listOf(SamplePacks.ITALIAN, SamplePacks.ENGLISH)) {
            assertTrue(SampleDownload.allowed(p.url))
            assertTrue(p.size in 1..5L * 1024 * 1024)
            assertEquals(64, p.sha256.length)
        }
    }

    // ---------------------------------------------------------------- nella libreria

    private val library by lazy { Library(temp.newFolder("library")) }
    private val work by lazy { File(temp.root, "work") }

    private fun zip(vararg entries: Pair<String, ByteArray>) = File(temp.root, "pack.zip").also { f ->
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((name, bytes) in entries) z.putNextEntry(ZipEntry(name)).also { z.write(bytes) } }
        f.writeBytes(out.toByteArray())
    }

    @Test fun filesGoInTheirFolder() {
        val folder = SampleInstall.install(library, zip("Gita al faro.casadoc" to Samples.full(), "Spese.csv" to "a;b\n".toByteArray(), "Faro.3mf" to data),
            work, "Esempi", Progress())
        assertEquals("Esempi", library.folders()[folder]?.name)
        val inside = library.list().filter { it.folder == folder }
        assertEquals(3, inside.size)
        assertEquals(setOf("Spese.csv", "Faro.3mf"), inside.mapNotNull { it.file?.name }.toSet())
        assertEquals(1, inside.count { it.file == null })
        assertFalse(work.exists())
    }

    @Test fun maliciousPathsStayInside() {
        val outside = File(temp.root, "evil.txt")
        val folder = SampleInstall.install(library, zip("../evil.txt" to "x".toByteArray(), "../../../evil.txt" to "y".toByteArray(), "a/../../evil.txt" to "z".toByteArray(),
            "/abs.txt" to "w".toByteArray(), "Spese.csv" to "a;b\n".toByteArray()), work, "Esempi", Progress())
        assertFalse(outside.exists())
        assertFalse(File(temp.root.parentFile, "evil.txt").exists())
        assertTrue(library.list().filter { it.folder == folder }.all { it.file != null })
        assertFalse(work.exists())
    }

    @Test fun failingHalfwayLeavesNothingInTheLibrary() {
        assertThrows(Exception::class.java) {
            SampleInstall.install(library, zip("Faro.3mf" to data, "Rotto.casadoc" to "CASADOC\u0000\u0001 non è brotli".toByteArray()), work, "Esempi", Progress())
        }
        assertEquals(emptyList<Any>(), library.list())
        assertTrue(library.folders().all.isEmpty())
        assertFalse(work.exists())
        assertThrows(SampleException::class.java) { SampleInstall.install(library, File(temp.root, "pack.zip").also { it.writeText("non è uno zip") }, work, "Esempi", Progress()) }
    }

    @Test fun anExistingFolderIsOpenedNotDownloadedAgain() {
        val folder = SampleInstall.install(library, zip("Spese.csv" to "a;b\n".toByteArray()), work, "Esempi", Progress())
        assertEquals(SampleAction.OPEN, sampleAction(library.folders()[folder] != null, running = false))
        // eliminata, finisce nel cestino: si può riscaricare
        library.deleteFolder(folder)
        assertNull(library.folders()[folder])
        assertEquals(SampleAction.DOWNLOAD, sampleAction(library.folders()[folder] != null, running = false))
        assertEquals(SampleAction.WAIT, sampleAction(present = false, running = true))
    }
}
