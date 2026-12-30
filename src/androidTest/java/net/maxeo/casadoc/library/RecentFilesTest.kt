package net.maxeo.casadoc.library

import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.RecentFile
import net.maxeo.casadoc.VaultTraces
import net.maxeo.casadoc.files.OpenedFile
import net.maxeo.casadoc.files.OpenedFiles
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.lock.LockScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.UUID

/** In «Aperti di recente» non c'è mai niente di protetto, né sullo schermo né sul disco. */
class RecentFilesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val recents get() = app.recents
    private val store = File(app.filesDir, "opened.json")
    private val made = ArrayList<String>()
    private val folders = ArrayList<String>()
    @Suppress("DEPRECATION")
    private val phone = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "recenti-${UUID.randomUUID().toString().take(6)}.txt")

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /** Quello che si vedrebbe ad app sbloccata. */
    private fun shown(): List<RecentFile> = recents.shown(app.library.list()) { !app.lock.isLocked(it) }
    private fun ids() = shown().mapNotNull { (it.opened as? OpenedFile.InLibrary)?.id }
    /** Quello che resta scritto, letto da capo. */
    private fun written() = OpenedFiles(store).all()

    private fun note(folder: String? = null) = app.library.create("Nota ${made.size}", folder).also(made::add)

    @Before fun prepare() {
        // prima di Android 11 l'accesso ai file non esiste, ed è il permesso di sempre
        if (Build.VERSION.SDK_INT < 30) for (p in listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, p)
        } else if (!Environment.isExternalStorageManager()) {
            instrumentation.uiAutomation.executeShellCommand("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
            val end = System.currentTimeMillis() + 20_000
            while (!Environment.isExternalStorageManager() && System.currentTimeMillis() < end) Thread.sleep(50)
        }
        main { app.settings.recentFiles(true) }
        recents.clear()
        phone.writeText("prova")
    }

    @After fun clean() {
        main {
            app.lock.choose(LockScope.OFF, emptySet())
            app.settings.recentFiles(true)
        }
        recents.clear()
        made.forEach { app.library.delete(it); app.library.deleteTrashed(it) }
        folders.forEach(app.library::deleteFolder)
        phone.delete()
    }

    @Test fun lastOpenedComesFirst() {
        val (a, b) = List(2) { note() }
        recents.opened(a)
        recents.opened(phone)
        recents.opened(b)
        recents.opened(a)
        assertEquals(listOf("Nota 0", "Nota 1", phone.name), shown().map { it.name })
    }

    @Test fun lockedAfterwards() {
        val folder = app.library.createFolder("Chiusa", null).also(folders::add)
        val (open, shut) = note() to note(folder)
        recents.opened(open)
        recents.opened(shut)
        assertEquals(listOf(shut, open), ids())
        main { app.lock.choose(LockScope.FOLDERS, setOf(folder)) }
        assertEquals("subito, anche ad app sbloccata", listOf(open), ids())
        recents.refresh()
        assertEquals("e sul disco", listOf(OpenedFile.InLibrary(open)), written())
        // aperto dopo, con l'impronta: non ci entra
        recents.opened(shut)
        assertEquals(listOf<OpenedFile>(OpenedFile.InLibrary(open)), written())
        // e togliendo il blocco non ricompare da solo
        main { app.lock.choose(LockScope.OFF, emptySet()) }
        recents.refresh()
        assertEquals(listOf(open), ids())
    }

    @Test fun wholeSectionsLocked() {
        val id = note()
        recents.opened(id)
        recents.opened(phone)
        main { app.lock.choose(LockScope.DOCUMENTS, emptySet()) }
        assertEquals(listOf(phone.name), shown().map { it.name })
        recents.refresh()
        assertEquals(listOf<OpenedFile>(OpenedFile.OnPhone(phone.path)), written())
        main { app.lock.choose(LockScope.APP, emptySet()) }
        assertTrue(shown().isEmpty())
        recents.refresh()
        assertFalse(store.exists())
        recents.opened(phone)
        assertFalse(store.exists())
    }

    @Test fun intoTheVault() {
        val file = app.library.createFile(byteArrayOf(1, 2).inputStream(), "a.pdf", null).also(made::add)
        val (note, other) = note() to note()
        for (id in listOf(file, note, other)) recents.opened(id)
        recents.opened(phone)
        val gone = listOf(file, note).flatMap { app.library.home(it).walkTopDown().filter(File::isFile).toList() } + phone
        VaultTraces(app).forget(gone)
        assertEquals(listOf<OpenedFile>(OpenedFile.InLibrary(other)), written())
        assertEquals(listOf(other), ids())
    }

    /** Copiato in Cassaforte da un'altra app: l'originale resta, ma di quel nome non si parla più. */
    @Test fun copiedIntoTheVault() {
        recents.opened(phone)
        recents.forget(Uri.parse("content://net.maxeo.example/uno"), "altro.txt")
        assertTrue(store.exists())
        recents.forget(Uri.parse("content://net.maxeo.example/due"), phone.name)
        assertFalse(store.exists())
    }

    @Test fun trashAndPassingCopies() {
        val id = note()
        recents.opened(id)
        app.library.trash(id)
        assertTrue(ids().isEmpty())
        recents.refresh()
        assertFalse("ripristinandolo non torna: dal cestino non entra niente", store.exists())
        recents.opened(id)
        recents.opened(File(app.library.trash, "$id/content/testo.md"))
        recents.opened(File(app.shareFolder(), "x/allegato.pdf"))
        recents.opened(File(phone.parentFile, "${Trash.FOLDER}/cestino/x/file/a.txt"))
        recents.opened(File(phone.parentFile, ".trashed-123-a.txt"))
        assertFalse(store.exists())
    }

    @Test fun goneFromThePhone() {
        recents.opened(phone)
        phone.delete()
        recents.refresh()
        assertTrue(shown().isEmpty())
        assertFalse(store.exists())
    }

    /** Senza un permesso che dura, un indirizzo di un'altra app domani non si riaprirebbe. */
    @Test fun addressesThatDoNotLast() {
        recents.opened(Uri.parse("content://net.maxeo.example/uno"), "uno.pdf")
        assertFalse(store.exists())
    }

    @Test fun switchedOff() {
        recents.opened(phone)
        assertTrue(store.exists())
        main { app.settings.recentFiles(false) }
        assertTrue(shown().isEmpty())
        recents.refresh()
        assertFalse(store.exists())
        recents.opened(phone)
        assertFalse(store.exists())
    }
}
