package net.maxeo.casadoc.files

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Before fun start() = WorkFiles.start(temp.root)

    // le altre prove nello stesso processo ne vogliono una che resta
    @After fun end() = WorkFiles.start(File(System.getProperty("java.io.tmpdir")!!, "casadoc"))

    private fun write(f: File) = f.also {
        it.parentFile!!.mkdirs()
        it.writeText("in chiaro")
    }

    private fun left() = temp.root.walk().filter { it.isFile }.toList()

    @Test fun startingLeavesTheDiskAlone() = assertEquals(emptyList<File>(), temp.root.listFiles()!!.toList())

    @Test fun copiesOfADeadProcessGoAndOursStay() {
        val dead = listOf(WorkFiles.file("signed", "tmp"), File(WorkFiles.fresh("print"), "photo.pdf"), File(WorkFiles.folder("retouch"), "a")).map(::write)
        // lo stesso telefono, un processo nuovo
        WorkFiles.start(temp.root)
        val ours = write(File(WorkFiles.fresh("print"), "photo.pdf"))
        assertTrue(dead.none { it.startsWith(WorkFiles.folder("print").parentFile!!) })
        WorkFiles.tidy()
        assertEquals(listOf(ours), left())
        WorkFiles.clear()
        assertEquals("anche quando qualcosa entra in cassaforte", listOf(ours), left())
    }

    /** Il PDF pronto mentre si sceglie dove metterlo: la scelta è un'altra schermata, e intanto Android può chiudere l'app. */
    @Test fun whatWaitsForAChoice() {
        val found = write(File(WorkFiles.waiting(), "Lettera.pdf"))
        val forgotten = write(File(WorkFiles.waiting(), "Altra.pdf"))
        val old = write(File(WorkFiles.waiting(), "Vecchia.pdf"))
        old.parentFile!!.setLastModified(System.currentTimeMillis() - 25 * 3_600_000L)
        WorkFiles.clear()
        assertEquals("in questo processo sono in uso", 3, left().size)
        WorkFiles.start(temp.root)
        WorkFiles.tidy()
        assertEquals(setOf(found, forgotten), left().toSet())
        WorkFiles.hold(found.parentFile!!)
        WorkFiles.clear()
        assertEquals("quella ritrovata resta", listOf(found), left())
    }

    @Test fun oldNames() {
        val old = listOf("livelli8123/p0", "disegno12.pdf", "signed99.tmp", "PDFBox5.tmp", "extract/x/a.apk", "pdf-edit/x/copy.pdf", "remote-work/x", "viewer-pdf/x/a.pdf").map { write(File(temp.root, it)) }
        val others = listOf("thumbnails/a", "ocr/a", "share/x/a.pdf", "camera/a.jpg", "audio/a.ogg", "vault-open/x/copy", "remote/a", "livelli.txt", "signed.pdf").map { write(File(temp.root, it)) }
        WorkFiles.tidy()
        assertTrue(old.none { it.exists() })
        assertEquals(others.toSet(), left().toSet())
    }

    /** Un elenco chiuso di chi usa la cache da sé: sono cose da ricordare, o tolte da qualcuno. Una copia di passaggio nuova va chiesta a [WorkFiles]. */
    @Test fun onlyTheseUseTheCache() {
        val root = File("src/main/java/net/maxeo/casadoc")
        val uses = Regex("File\\((app\\.|context\\.|model\\.app\\.)?cacheDir,|createTempFile\\(\"[^\"]*\", [^,)]*\\)|setTempDir\\((app\\.|context\\.)?cacheDir")
        val found = root.walk().filter { it.extension == "kt" && uses.containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(setOf(
            // quello che si ricorda: lo tolgono VaultTraces e CacheTraces
            "CacheTraces.kt", "AudioPlayer.kt", "FileAudioPlayer.kt", "BookSession.kt", "ShelfScan.kt", "Thumbnails.kt", "SoundMaps.kt", "VaultTraces.kt",
            // le miniature, il testo riconosciuto, i file dati ad altre app; le foto della fotocamera, che è un'altra app
            "CasadocApp.kt", "AppViewModel.kt", "CameraMaking.kt",
            // i file dei collegamenti; le impronte delle foto; le copie della cassaforte aperta
            "Remotes.kt", "SimilarScreen.kt", "Vault.kt",
        ), found)
        assertFalse(uses.containsMatchIn("WorkFiles.file(\"signed\", \"tmp\")"))
    }
}
