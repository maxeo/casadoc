package net.maxeo.casadoc.vault

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.VaultFlow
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
 * Che cosa si vede della cassaforte negli screenshot e nelle registrazioni, coi comandi veri di Android e l'app intera: tutta nascosta, un
 * file solo, o niente. Mette e toglie il blocco schermo: solo sull'emulatore. Con l'argomento `shots` lascia le immagini in quella cartella.
 */
@RunWith(AndroidJUnit4::class)
class VaultShotsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val shots = InstrumentationRegistry.getArguments().getString("shots")
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel
    private val items get() = model.vaultItems
    private val flow get() = model.vault

    private fun bytes(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    private fun shell(command: String) = String(bytes(command))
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

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        PDFBoxResourceLoader.init(context)
        app.settings.introSeen()
        shell("locksettings set-pin $PIN")
        assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        assertNull("la prova vuole l'app senza cassaforte", ask { app.vault.state })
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
            runCatching { scenario.close() }
        }
        shell("locksettings clear --old $PIN")
        File(context.filesDir, "vault").deleteRecursively()
        ask { app.vault.reload() }
        clearPhoneKeys()
    }

    // ---------------------------------------------------------------- guardare

    /** Quanto è nero il mezzo dello schermo, senza le barre di Android. */
    private fun dark(b: Bitmap): Float {
        var black = 0
        var all = 0
        for (y in b.height / 10 until b.height * 9 / 10 step 7) for (x in 0 until b.width step 7) {
            all++
            if (b.getPixel(x, y) and 0xffffff == 0) black++
        }
        return black.toFloat() / all
    }

    private var number = 0
    private fun look(what: String): Bitmap {
        Thread.sleep(1500)
        val png = bytes("screencap -p")
        if (shots != null) {
            shell("screencap -p $shots/${"%02d".format(++number)}-${what.replace(' ', '-')}.png")
        }
        // Android 14, con una finestra protetta, non dà proprio nessuna immagine
        return BitmapFactory.decodeByteArray(png, 0, png.size) ?: Bitmap.createBitmap(100, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
    }

    /**
     * Lo screenshot coi tasti, quello di chi usa il telefono. Serve dove si è appena usciti: su Android 15, dopo una finestra con la tastiera,
     * `screencap` può dare tutto nero anche senza più nessuna finestra protetta, finché non ne compare un'altra.
     */
    private fun keys(what: String): Bitmap {
        val folder = "/sdcard/Pictures/Screenshots"
        fun last() = shell("ls $folder").trim().lines().last()
        Thread.sleep(1500)
        val before = last()
        shell("input keyevent 120")
        until("lo screenshot", 15) { last().let { it != before && it.endsWith(".png") } }
        // l'anteprima dello screenshot, in un angolo, se ne va da sola
        Thread.sleep(7000)
        val path = "$folder/${last()}"
        val png = bytes("cat $path")
        if (shots != null) shell("cp $path $shots/${"%02d".format(++number)}-tasti-${what.replace(' ', '-')}.png")
        return BitmapFactory.decodeByteArray(png, 0, png.size)
    }

    private fun check(what: String, hidden: Boolean, withKeys: Boolean = false) {
        val name = "$what-${if (hidden) "nero" else "visibile"}"
        val share = dark(if (withKeys) keys(name) else look(name))
        Log.i(TAG, "$what: nero $share, atteso ${if (hidden) "nero" else "visibile"}")
        if (hidden) assertTrue("$what si vede: nero $share", share > 0.999f) else assertTrue("$what non si vede: nero $share", share < 0.95f)
    }

    private fun pink(c: Int) = Color.red(c) > 200 && Color.green(c) < 90 && Color.blue(c) > 200

    /** Registra lo schermo mentre [block] va avanti e indietro, e conta i fotogrammi in cui c'è il rosa della foto. */
    private fun recorded(name: String, block: () -> Unit): Pair<Int, Int> {
        val path = "/data/local/tmp/$name.mp4"
        val recording = Thread { shell("screenrecord --size 540x1200 --bit-rate 8000000 --time-limit 14 $path") }.apply { start() }
        Thread.sleep(2500)
        block()
        recording.join()
        val film = File(context.cacheDir, "$name.mp4").apply { writeBytes(bytes("cat $path")) }
        if (shots != null) shell("cp $path $shots/$name.mp4")
        shell("rm $path")
        val reader = MediaMetadataRetriever().apply { setDataSource(film.path) }
        val total = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)!!.toInt()
        var seen = 0
        for (i in 0 until total) {
            val f = reader.getFrameAtIndex(i) ?: continue
            var n = 0
            for (y in 0 until f.height step 12) for (x in 0 until f.width step 12) if (pink(f.getPixel(x, y))) n++
            if (n > 8) seen++
            f.recycle()
        }
        reader.release()
        film.delete()
        Log.i(TAG, "$name: $seen fotogrammi col rosa su $total")
        assertTrue("registrazione vuota: $total", total > 5)
        return seen to total
    }

    private fun press(label: String) {
        val end = System.currentTimeMillis() + 15_000
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.text?.toString() == label || n.contentDescription?.toString() == label) return generateSequence(n) { it.parent }.firstOrNull { it.isClickable }
            for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
            return null
        }
        while (true) {
            val node = find(instrumentation.uiAutomation.rootInActiveWindow)
            if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            assertTrue("non c'è: $label", System.currentTimeMillis() < end)
            Thread.sleep(200)
        }
    }

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    // ---------------------------------------------------------------- che cosa c'è dentro

    private lateinit var note: String
    private lateinit var pdf: String
    private lateinit var photo: String
    private lateinit var other: String
    private lateinit var video: String
    private lateinit var sound: String

    private fun row(id: String) = items.documents!!.first { it.id == id }

    private fun make(level: VaultLevel) {
        recognized { a -> app.vault.create(a, "Prova", level, if (level == VaultLevel.MAXIMUM) PASSWORD else null, null) }
        val folder = File(context.cacheDir, "shots-samples").apply { mkdirs() }
        val made = SecretSamples(folder, "prova").all()
        val d = VaultDocuments(ask { app.vault.open!! }.store, app.library)
        fun put(name: String, data: ByteArray) = d.createFile(name, null, { SealedSource(it, data, 0) })
        val sheet = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(PINK) }
        val picture = java.io.ByteArrayOutputStream().also { sheet.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        note = d.createNote("Appunti", null).also { d.saveText(it, "## Domande\n\nUn testo inventato.".toByteArray()) }
        pdf = put("foglio.pdf", made.first { it.name == "prova.pdf" }.readBytes())
        photo = put("rosa.jpg", picture)
        other = put("altra.jpg", made.first { it.name == "prova.jpg" }.readBytes())
        video = put("filmato.mp4", made.first { it.extension == "mp4" }.readBytes())
        sound = put("voce.m4a", made.first { it.extension == "m4a" }.readBytes())
        folder.deleteRecursively()
        ask {
            app.vault.changed()
            flow.enter()
        }
        until("l'elenco") { items.documents?.size == 6 }
    }

    private fun opened(id: String, block: () -> Unit) {
        ask { items.open(row(id), items.documents!!) }
        until("aperto") { items.views.isNotEmpty() || items.page != null }
        Thread.sleep(1500)
        block()
        ask {
            items.views.toList().forEach(items::close)
            items.closePage()
        }
    }

    /** Elenco, menu, finestra, foglio e ogni file: tutti neri, o tutti visibili. */
    private fun everything(hidden: Boolean) {
        check("elenco", hidden)
        press(text(R.string.common_more_for, "Appunti"))
        check("menu", hidden)
        press(text(R.string.common_rename))
        check("finestra", hidden)
        press(text(R.string.common_cancel))
        press(text(R.string.library_new_document))
        check("foglio", hidden)
        shell("input keyevent 4")
        Thread.sleep(800)
        ask { items.ask = VaultAsk.TakeOut(listOf(note)) }
        check("domanda", hidden)
        ask { items.ask = null }
        ask { items.trashOpen = true }
        check("cestino", hidden)
        ask { items.trashOpen = false }
        opened(note) { check("nota", hidden) }
        ask { items.edit(note) }
        until("l'editor") { items.editor != null }
        Thread.sleep(3000)
        check("editor", hidden)
        ask { items.finishEditing() }
        until("finito") { items.editor == null }
        opened(pdf) { check("pdf", hidden) }
        opened(photo) { check("foto", hidden) }
        opened(video) { check("video", hidden) }
        opened(sound) { check("audio", hidden) }
    }

    @Test fun allOfIt() {
        make(VaultLevel.RECOMMENDED)
        assertFalse("parte spenta", ask { app.vault.covered })
        everything(hidden = false)

        // dalle impostazioni, coll'interruttore vero: vale subito, e si torna indietro
        ask { flow.openSettings() }
        check("impostazioni", hidden = false)
        press(text(R.string.vault_shots))
        until("accesa") { app.vault.covered && !flow.busy }
        check("impostazioni", hidden = true)
        ask { flow.back() }
        everything(hidden = true)
        press(text(R.string.common_more_for, "Appunti"))
        press(text(R.string.vault_shots_file_mark))
        Thread.sleep(1000)
        assertFalse("il file non cambia", ask { row(note).covered })
        ask { flow.leave() }
        check("Documenti", hidden = false, withKeys = true)
        ask { flow.enter() }
        check("rientrati", hidden = true, withKeys = true)

        // chiusa e riaperta è ancora accesa
        ask { app.vault.close() }
        check("porta", hidden = false, withKeys = true)
        recognized { a -> app.vault.unlock(a, "Prova", null) }
        until("riaperta") { items.documents?.size == 6 }
        check("riaperta", hidden = true)
        ask { flow.openSettings() }
        press(text(R.string.vault_shots))
        until("spenta") { !app.vault.covered && !flow.busy }
        check("spenta", hidden = false)
        // le pagine del codice no: quelle sempre
        ask { flow.openVerify() }
        check("codice", hidden = true)
        ask { flow.back() }
        assertEquals(VaultFlow.Page.SETTINGS, ask { flow.page })
        check("di nuovo impostazioni", hidden = false, withKeys = true)
    }

    @Test fun oneFile() {
        make(VaultLevel.RECOMMENDED)
        press(text(R.string.common_more_for, "rosa.jpg"))
        press(text(R.string.vault_shots_file_hide))
        until("nascosta") { row(photo).covered }
        ask {
            items.cover(row(video), true)
            items.cover(row(note), true)
        }
        until("nascosti") { row(video).covered && row(note).covered }
        Thread.sleep(5000)
        val list = look("elenco-con-tre-nascosti")
        assertTrue("l'elenco si vede", dark(list) < 0.95f)
        var pink = 0
        for (y in 0 until list.height step 5) for (x in 0 until list.width step 5) if (pink(list.getPixel(x, y))) pink++
        assertEquals("la miniatura no", 0, pink)
        assertEquals("", ask { row(note).preview })
        opened(photo) {
            check("foto nascosta", hidden = true)
            assertEquals("sfogliando non si va fuori da quelli nascosti", setOf(photo, video), ask { items.views.single().around.map { it.first.id }.toSet() })
        }
        check("elenco dopo", hidden = false)
        opened(video) { check("video nascosto", hidden = true) }
        opened(note) { check("nota nascosta", hidden = true) }
        ask { items.edit(note) }
        until("l'editor") { items.editor != null }
        Thread.sleep(2500)
        check("editor nascosto", hidden = true)
        ask { items.finishEditing() }
        until("finito") { items.editor == null }
        opened(other) {
            check("altra foto", hidden = false)
            assertEquals(setOf(other), ask { items.views.single().around.map { it.first.id }.toSet() })
        }
        opened(pdf) { check("pdf visibile", hidden = false) }
        ask { items.cover(row(photo), false) }
        until("di nuovo visibile") { !row(photo).covered }
        opened(photo) { check("foto visibile", hidden = false) }
    }

    /** Massima parte nera, com'è sempre stata, e si può spegnere; la porta con la password no. */
    @Test fun maximumCanBeTurnedOff() {
        make(VaultLevel.MAXIMUM)
        assertTrue(ask { app.vault.covered })
        check("massima", hidden = true)
        ask { flow.openSettings() }
        press(text(R.string.vault_shots))
        until("spenta") { !app.vault.covered && !flow.busy }
        check("massima spenta", hidden = false)
        ask { flow.back() }
        opened(photo) { check("foto in massima", hidden = false) }
        ask { app.vault.close() }
        check("porta con la password", hidden = true)
        recognized { a -> app.vault.unlock(a, "Prova", PASSWORD) }
        until("riaperta") { items.documents?.size == 6 }
        check("massima riaperta", hidden = false)
        ask { flow.leave() }
    }

    /** Nemmeno un fotogramma: entrando, uscendo, aprendo e chiudendo una foto tutta rosa. */
    @Test fun noFlash() {
        make(VaultLevel.RECOMMENDED)
        fun inAndOut() = repeat(6) {
            ask { flow.leave() }
            Thread.sleep(700)
            ask { flow.enter() }
            Thread.sleep(700)
        }
        fun openAndClose() = repeat(6) {
            ask { items.open(row(photo), items.documents!!) }
            until("aperta") { items.views.isNotEmpty() }
            Thread.sleep(700)
            ask { items.views.toList().forEach(items::close) }
            Thread.sleep(700)
        }
        assertTrue("se non la vede mai questa prova non prova niente", recorded("visibile") { openAndClose() }.first > 0)
        ask { items.cover(row(photo), true) }
        until("nascosta") { row(photo).covered }
        Thread.sleep(1000)
        assertEquals("aprendo e chiudendo", 0, recorded("un-file") { openAndClose() }.first)
        ask { items.cover(row(photo), false) }
        until("visibile") { !row(photo).covered }
        ask { flow.cover(true) }
        until("tutta") { app.vault.covered && !flow.busy }
        ask { items.open(row(photo), items.documents!!) }
        until("aperta") { items.views.isNotEmpty() }
        Thread.sleep(1500)
        assertEquals("entrando e uscendo", 0, recorded("tutta") { inAndOut() }.first)
        ask { items.views.toList().forEach(items::close) }
    }

    private companion object {
        const val TAG = "VaultShots"
        const val PIN = "1379"
        const val PASSWORD = "una lunga password"
        val PINK = Color.rgb(255, 0, 255)
    }
}
