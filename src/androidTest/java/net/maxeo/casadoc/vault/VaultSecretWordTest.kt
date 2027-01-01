package net.maxeo.casadoc.vault

import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.vault.VaultItemsDialogs
import net.maxeo.casadoc.ui.vault.VaultItemsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Una parola inventata dentro documenti di ogni tipo: si aprono coi visori veri, si cercano, si modificano, prima in Documenti e poi in
 * cassaforte; chiusa la cassaforte, la parola non deve esserci più in nessun file dell'app né nel registro del telefono. Mette e toglie il
 * blocco schermo: solo sull'emulatore. Con l'argomento `shots` lascia le immagini in quella cartella.
 */
@RunWith(AndroidJUnit4::class)
class VaultSecretWordTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val shots = InstrumentationRegistry.getArguments().getString("shots")

    // ogni volta un'altra: nel registro può esserci ancora quella di prima. Qui non si scrive mai nei messaggi
    private val word = "zefir" + (1..7).map { ('a'..'z').random() }.joinToString("")
    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private fun until(what: String, seconds: Int = 60, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    private lateinit var model: AppViewModel
    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun shot(name: String) {
        if (shots != null) shell("screencap -p $shots/$name.png")
    }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        PDFBoxResourceLoader.init(context)
        app.settings.introSeen()
        shell("locksettings set-pin $PIN")
        assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        assertNull("la prova vuole l'app senza cassaforte", ask { app.vault.state })
        shell("logcat -G 16M")
        shell("logcat -c")
        shots?.let { shell("mkdir -p $it") }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity {
            model = ViewModelProvider(it)[AppViewModel::class.java]
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    @After fun clean() {
        if (Build.HARDWARE !in listOf("ranchu", "goldfish")) return
        if (::scenario.isInitialized) {
            ask { app.vault.close() }
            scenario.close()
        }
        shell("locksettings clear --old $PIN")
        app.library.list().forEach { app.library.delete(it.id) }
        File(context.filesDir, "vault").deleteRecursively()
        ask { app.vault.reload() }
        clearPhoneKeys()
    }

    /** Fa [block], che chiede di farsi riconoscere, e scrive il PIN finché non ha finito. */
    private fun recognized(what: String, block: suspend (MainActivity) -> Boolean) {
        var done: Result<Boolean>? = null
        scenario.onActivity { a -> app.scope.launch { done = runCatching { block(a) } } }
        for (i in 0 until 15) {
            Thread.sleep(2000)
            if (done != null) break
            shell("input text $PIN")
            shell("input keyevent 66")
        }
        assertTrue(what, done?.getOrThrow() == true)
    }

    private fun showVault() = scenario.onActivity { a ->
        a.setContent {
            CasadocTheme {
                Box(Modifier.fillMaxSize()) { Reserved(a).VaultItemsScreen(model, { }, { }, { }) }
                Reserved(a).VaultItemsDialogs(model)
            }
        }
    }

    private fun traces(): List<String> = SecretSamples.find(context.dataDir, word) + listOfNotNull(context.externalCacheDir, context.getExternalFilesDir(null)).flatMap { SecretSamples.find(it, word) }

    /** Quello che Android salva della schermata finisce sul disco. */
    private fun inSavedState(): Boolean {
        val state = Bundle()
        scenario.onActivity { instrumentation.callActivityOnSaveInstanceState(it, state) }
        val bytes = Parcel.obtain().run {
            writeBundle(state)
            marshall().also { recycle() }
        }
        return word in String(bytes, Charsets.UTF_16LE) || word in String(bytes, Charsets.UTF_8)
    }

    @Test fun nothingStays() {
        val folder = File(context.cacheDir, "secret-samples").apply { mkdirs() }
        val files = SecretSamples(folder, word).all()
        val library = app.library
        val plain = files.map { library.createFile(it.inputStream(), it.name, null) }
        val note = library.create("Quaderno $word")
        library.saveText(note, "# Titolo\n\nTesto di $word")
        library.addAudio(note, files.first { it.extension == "m4a" }, "a1", "Voce $word", "2026-12-21T10:00:00+01:00", 720.0)
        for (f in files.filter { it.extension in listOf("txt", "pdf", "jpg", "docx", "zip") }) library.addAttachment(note, f.inputStream(), f.name, null)
        folder.deleteRecursively()
        ask { app.changed() }

        // ---- in Documenti: qui la parola si deve trovare, se no la ricerca non prova niente
        until("l'elenco") { model.documents?.size == plain.size + 1 }
        Thread.sleep(3000)
        for (id in plain) {
            ask { model.openEntry(id, model.documents.orEmpty()) }
            Thread.sleep(2500)
            ask { model.inner.clear() }
            ask { app.books.close() }
        }
        ask { model.show(note) }
        Thread.sleep(2000)
        ask { model.closeDocument() }
        ask { model.search(word) }
        Thread.sleep(1500)
        ask { model.search("") }
        val m4a = library.file(plain[files.indexOfFirst { it.extension == "m4a" }])!!
        ask { app.positions.put(m4a, 100.0, 720.0) }
        val before = traces()
        Log.i(TAG, "in Documenti: ${before.size} file con la parola, in ${before.map { it.substringBeforeLast('/').replace(word, "*").take(40) }.distinct()}")
        assertTrue("la ricerca deve prima trovarla: ${before.size}", before.size > plain.size)

        // ---- in cassaforte: il registro si guarda da qui, perché un audio di Documenti il suo nome ad Android lo dice
        shell("logcat -c")
        recognized("creata") { a -> app.vault.create(a, "Prova", VaultLevel.RECOMMENDED, null, null) }
        ask { model.vaultItems.transfers.askMoveIn((plain + note).toSet(), emptyList()) }
        val asked = ask { model.vaultItems.ask as VaultAsk.MoveIn }
        ask {
            model.vaultItems.ask = null
            model.vaultItems.transfers.moveIn(asked)
        }
        until("lo spostamento", 180) { model.vaultItems.documents?.size == plain.size + 1 && model.work == null }
        assertEquals(0, library.list().size)
        assertEquals("spostati, fuori non resta niente", emptyList<String>(), traces())
        // questa si riconosce da un'impronta, non dalla parola
        assertEquals(emptyList<String>(), ask { app.positions.lines() })

        val items = model.vaultItems
        showVault()
        Thread.sleep(6000)
        shot("01-elenco")
        val rows = ask { items.documents!! }
        ask { items.search(word) }
        until("la ricerca") { items.found?.size == plain.size + 1 }
        Thread.sleep(800)
        shot("02-ricerca")
        assertFalse("la ricerca è nello stato salvato", inSavedState())
        ask { items.search("") }
        var opened = 0
        for (d in rows.filter { it.path != null }) {
            ask { items.open(d, rows) }
            until("aperto ${d.title.substringAfterLast('.')}") { items.views.isNotEmpty() || items.ask is VaultAsk.Password }
            ask {
                (items.ask as? VaultAsk.Password)?.let {
                    items.ask = null
                    it.then(SecretSamples.PASSWORD)
                }
            }
            until("il visore") { items.views.isNotEmpty() }
            Thread.sleep(3000)
            shot("03-visore-$opened-${d.title.substringAfterLast('.')}")
            assertFalse("nello stato salvato: ${d.title.substringAfterLast('.')}", inSavedState())
            val v = ask { items.views.first() }
            if (v.kind == FileKind.AUDIO) {
                ask {
                    app.fileAudio.seek(300.0)
                    app.fileAudio.toggle()
                }
                Thread.sleep(3000)
                assertTrue(ask { app.vault.listening() })
                assertFalse("nella notifica non c'è il nome", word in shell("dumpsys media_session") || word in shell("dumpsys notification --noredact"))
            }
            if (v.kind == FileKind.ARCHIVE) {
                ask {
                    items.openInner(v, "$word.txt") { target -> Archives.open(v.content, null).let { a -> a.extract(a.files().first { it.name.endsWith("txt") }, target); a.close() } }
                }
                until("il file dentro l'archivio") { items.views.size == 2 }
                Thread.sleep(2000)
                ask { items.close(items.views.last()) }
            }
            ask { items.views.toList().forEach(items::close) }
            opened++
        }
        assertEquals(plain.size, opened)

        // il casadoc, una sua registrazione e un suo allegato
        ask { items.open(rows.first { it.path == null }, rows) }
        until("il casadoc") { items.page != null }
        Thread.sleep(2000)
        shot("04-casadoc")
        ask { items.open(items.page!!, items.page!!.manifest.attachments.first()) }
        until("l'allegato") { items.views.isNotEmpty() }
        Thread.sleep(2000)
        ask { items.close(items.views.first()) }
        ask { items.closePage() }

        // si scrive: nel testo di prima e in un appunto nuovo
        val text = rows.first { it.title.endsWith(".txt") }
        ask { items.edit(text.id) }
        until("l'editor") { items.editor != null }
        Thread.sleep(3000)
        ask { items.editor!!.live.received("prima versione $word", 0, 0, 0) }
        Thread.sleep(2500)
        shot("05-editor")
        assertFalse("il testo è nello stato salvato", inSavedState())
        ask { assertEquals(net.maxeo.casadoc.VaultEditor.Saving.SAVED, items.editor!!.saving) }
        // «Fatto» chiede il testo alla pagina, che ha ancora il suo: conta quello che sta salvato adesso
        val open = traces().filterNot { "vault-open" in it }
        assertEquals("da aperta, in chiaro ci sono solo le copie dichiarate", emptyList<String>(), open)

        // ---- si chiude mentre si scrive, prima che si salvi da solo
        ask {
            items.editor!!.live.received("ultima versione $word", 0, 0, 0)
            app.vault.close()
        }
        until("chiusa") { items.documents == null && items.editor == null && app.vault.open == null }
        Thread.sleep(5000)
        assertEquals("chiusa, la parola non c'è da nessuna parte", emptyList<String>(), traces())
        val log = shell("logcat -d -b all")
        assertTrue("il registro si legge", log.length > 1000)
        assertFalse("la parola è nel registro", word in log)
        assertFalse(word in shell("dumpsys activity activities"))
        assertFalse(ask { app.fileAudio.state.value.content != null })
        assertTrue(File(context.cacheDir, "vault-open").listFiles().isNullOrEmpty())

        recognized("riaperta") { a -> app.vault.unlock(a, "Prova", null) }
        until("riletto") { items.documents?.size == plain.size + 1 }
        val x = ask { app.vault.open!! }
        val saved = VaultDocuments(x.store, library).run { String(read(text.id, textPath(text.id), 1000)) }
        assertTrue("l'ultima lettera scritta è salvata", saved == "ultima versione $word")
        assertEquals("il punto dell'audio sta dentro", true, x.store.items().any { "seconds" in net.maxeo.casadoc.format.Json.write(it.extra) })
        val summary = "aperti $opened, tracce dopo la chiusura 0"
        Log.i(TAG, summary)
        // e fuori torna intero
        ask { items.transfers.takeOut(VaultAsk.TakeOut(rows.map { it.id })) }
        until("tirati fuori", 180) { items.documents?.isEmpty() == true && model.work == null }
        assertEquals(plain.size + 1, library.list().size)
    }

    private companion object {
        const val TAG = "VaultSecretWord"
        const val PIN = "1379"
    }
}
