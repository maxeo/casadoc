package net.maxeo.casadoc.vault

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.ParcelFileDescriptor
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.content.BytesContent
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.vault.Discreet
import net.maxeo.casadoc.ui.vault.VaultItemsDialogs
import net.maxeo.casadoc.ui.vault.VaultItemsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Il livello Massima e quello che esce verso le altre app, con la cassaforte vera. Con `shots` lascia le immagini delle schermate. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class VaultScreensTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val shots = InstrumentationRegistry.getArguments().getString("shots")
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel
    private val items get() = model.vaultItems

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    private fun shot(name: String) {
        if (shots == null) return
        Thread.sleep(1200)
        shell("screencap -p $shots-$name.png")
    }

    private fun recognized(block: suspend (MainActivity) -> Boolean) {
        var done: Result<Boolean>? = null
        scenario.onActivity { a -> app.scope.launch { done = runCatching { block(a) } } }
        for (i in 0 until 15) {
            Thread.sleep(2000)
            if (done != null) break
            shell("input text $PIN")
            shell("input keyevent 66")
        }
        assertTrue(done?.getOrThrow() == true)
    }

    private fun show() = scenario.onActivity { a ->
        a.setContent {
            CasadocTheme {
                Box(Modifier.fillMaxSize()) { Reserved(a).VaultItemsScreen(model, { }, { }, { }) }
                Reserved(a).VaultItemsDialogs(model)
            }
        }
    }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        app.settings.introSeen()
        shell("locksettings set-pin $PIN")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
    }

    @After fun clean() {
        if (Build.HARDWARE !in listOf("ranchu", "goldfish")) return
        if (::scenario.isInitialized) {
            ask { app.vault.close() }
            // uscita col tasto Home e rientrata, lo scenario può non ritrovarla
            runCatching { scenario.close() }
        }
        shell("locksettings clear --old $PIN")
        app.library.list().forEach { app.library.delete(it.id) }
        File(context.filesDir, "vault").deleteRecursively()
        ask { app.vault.reload() }
        clearPhoneKeys()
    }

    /** Un'altra app legge solo il file che le si dà, e solo finché glielo si dà: qui è la shell, che ha un altro utente. */
    @Test fun givenToAnotherApp() {
        val bytes = "contenuto da dare, riga per riga".repeat(20_000).toByteArray()
        val uri = VaultShares.add(context, BytesContent("nota.txt", bytes), "text/plain")
        val other = VaultShares.add(context, BytesContent("altra.txt", bytes), "text/plain")
        fun read(u: Any) = shell("content read --uri $u")
        assertFalse("senza permesso no", "contenuto" in read(uri))
        context.grantUriPermission("com.android.shell", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(String(bytes), read(uri))
        assertTrue("nota.txt" in shell("content query --uri $uri"))
        assertFalse("l'altro no", "contenuto" in read(other))
        assertFalse("nell'indirizzo non c'è il nome", "nota" in uri.toString())
        assertThrows("CasaDoc non riprende un suo file", Exception::class.java) { context.contentResolver.openInputStream(uri)!!.read() }
        VaultShares.end(context, uri)
        VaultShares.end(context, other)
        assertFalse("contenuto" in read(uri))
    }

    /** Quello che Android salva di una schermata finisce sul disco: i nomi scritti in una finestra della cassaforte lì non ci sono. */
    @Test fun namesStayOutOfTheSavedState() {
        val word = "nomeSegreto"
        fun saved(): Boolean {
            val state = Bundle()
            scenario.onActivity { instrumentation.callActivityOnSaveInstanceState(it, state) }
            return Parcel.obtain().run {
                writeBundle(state)
                String(marshall(), Charsets.UTF_16LE).contains(word).also { recycle() }
            }
        }
        val dialog = @Composable { NameDialog("Rinomina", "Nome", word, "Rinomina", { }) { } }
        scenario.onActivity { a -> a.setContent { CasadocTheme { dialog() } } }
        Thread.sleep(1500)
        assertTrue("in Documenti c'è: se no questa prova non prova niente", saved())
        scenario.onActivity { a -> a.setContent { CasadocTheme { Reserved(a).Discreet { dialog() } } } }
        Thread.sleep(1500)
        assertFalse(saved())
    }

    @Test fun maximumAndScreens() {
        recognized { a -> app.vault.create(a, "Prova", VaultLevel.MAXIMUM, "una lunga password", null) }
        val x = ask { app.vault.open!! }
        val d = VaultDocuments(x.store, app.library)
        val folder = d.createFolder("Salute", null)
        d.createFolder("Vecchie analisi con un nome lungo che va a capo", folder)
        val note = d.createNote("Appunti della visita", null).also { d.saveText(it, "## Domande\n\n- [ ] chiedere degli esami\n- [x] portare la tessera\n\nUn testo **inventato** per la prova.".toByteArray()) }
        val sheet = d.createFile("spese.csv", null, { SealedSource(it, "voce;costo\npane;3".toByteArray(), 0) })
        val zip = d.createFile("lettere.docx", null, { SealedSource(it, "PK".toByteArray(), 0) })
        d.trash(d.createNote("Da buttare", null))
        ask { app.vault.changed() }
        show()
        until("l'elenco") { items.documents?.size == 4 }
        shot("1-elenco")

        // in Massima una copia, e un file che esce, si chiedono sempre
        val row = { id: String -> items.documents!!.first { it.id == id } }
        ask { items.give(row(sheet), open = false) }
        assertTrue((ask { items.ask } as VaultAsk.Share).run { warn && !whole })
        shot("2-esce")
        ask { items.ask = null }
        ask { items.give(row(note), open = false) }
        assertTrue((ask { items.ask } as VaultAsk.Share).run { warn && whole })
        ask { items.ask = null }
        ask { items.open(row(sheet), items.documents!!) }
        until("la tabella") { items.views.size == 1 }
        ask { items.openInner(items.views[0], "dentro.txt") { it.writeText("copia") } }
        assertTrue(ask { items.ask } is VaultAsk.Copy)
        shot("3-copia")
        val copies = File(context.cacheDir, "vault-open")
        assertTrue("prima del sì non c'è niente", copies.walk().none { it.isFile })
        val then = (ask { items.ask } as VaultAsk.Copy).then
        ask {
            items.ask = null
            then()
        }
        until("la copia") { items.views.size == 2 }
        assertEquals(1, copies.walk().count { it.isFile })
        ask { items.close(items.views[1]) }
        assertTrue("chiuso il visore la copia non c'è più", copies.walk().none { it.isFile })
        ask { items.close(items.views[0]) }

        // di quello che si modifica solo fuori lo si dice
        ask { items.edit(zip) }
        until("si modifica fuori") { items.ask is VaultAsk.Outside }
        shot("4-fuori")
        ask { items.ask = VaultAsk.TakeOut(listOf(note, sheet)) }
        shot("5-togli")
        ask { items.ask = VaultAsk.MoveIn(listOf("a", "b"), emptyList()) }
        shot("6-sposta")
        ask { items.ask = null }

        // quello che si copia è segnato come delicato
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        ask { clipboard.setPrimaryClip(ClipData.newPlainText("", "copiato")) }
        until("gli Appunti") { clipboard.primaryClipDescription?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true }

        ask { items.open(row(note), items.documents!!) }
        until("l'appunto") { items.page != null }
        shot("7-appunto")
        ask { items.edit(note) }
        until("l'editor") { items.editor != null }
        Thread.sleep(4000)
        // lettere vere, dalla tastiera
        shell("input text fine")
        until("scritto e salvato", 15) { items.editor!!.live.text.contains("fine") && items.editor!!.saving == net.maxeo.casadoc.VaultEditor.Saving.SAVED }
        shot("8-editor")
        ask { items.finishEditing() }
        until("finito") { items.editor == null && items.page?.text?.contains("fine") == true }
        ask { items.closePage() }
        ask { items.trashOpen = true }
        shot("9-cestino")
        ask { items.trashOpen = false }
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        Thread.sleep(2500)
        show()
        shot("10-traverso")
        scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        Thread.sleep(2500)
        show()

        // uscendo si chiude subito, e quello che si stava scrivendo è salvo
        ask { items.edit(note) }
        until("l'editor di nuovo") { items.editor != null }
        ask { items.editor!!.live.received("scritto uscendo", 0, 0, 0) }
        shell("input keyevent 3")
        until("chiusa uscendo") { app.vault.open == null && items.editor == null }
        shell("am start -n net.maxeo.casadoc/.MainActivity")
        Thread.sleep(2000)

        // alla porta: uscendo, o spegnendo lo schermo, quello che si stava scrivendo non resta in memoria
        val door = model.vault
        for (key in listOf(3, 223)) {
            ask {
                door.enter()
                door.typePassword("una lunga pass")
                door.typeCode("ABCD-EFGH")
            }
            shell("input keyevent $key")
            until("dimenticati, tasto $key") { door.password.isEmpty() && door.code.isEmpty() }
            shell("input keyevent 224")
            shell("wm dismiss-keyguard")
            Thread.sleep(1500)
            shell("input text $PIN")
            shell("input keyevent 66")
            shell("am start -n net.maxeo.casadoc/.MainActivity")
            Thread.sleep(2000)
        }
        ask { door.leave() }

        recognized { a -> app.vault.unlock(a, "Prova", "una lunga password") }

        // il file delle chiavi non si legge più: da aperta il livello resta quello che si sa, da chiusa vale il più severo
        val files = listOf("keys", "keys.copy").map { File(ask { app.vault.open!! }.folder.root, it) }.map { it to it.readBytes() }
        files.forEach { (f, _) -> f.writeText("rovinato") }
        ask { app.vault.reload() }
        assertEquals(VaultLevel.MAXIMUM to null, ask { app.vault.state!!.run { level to problem } })
        files.forEach { (f, b) -> f.writeBytes(b) }
        val again = ask { app.vault.open!! }
        assertEquals("scritto uscendo", VaultDocuments(again.store, app.library).run { String(read(note, textPath(note), 1000)) })
        assertTrue("in Massima nessuna miniatura sul disco", again.store.items().none { i -> i.entries.any { it.derived } })
    }

    private companion object {
        const val PIN = "1379"
    }
}
