package net.maxeo.casadoc.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.readBytes
import net.maxeo.casadoc.hide.DataKind
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrScript
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/** «Nascondi i dati» su una foto della Cassaforte: la copia resta dentro, sul telefono non passa niente in chiaro, e chiusa la Cassaforte si chiude tutto. */
@RunWith(AndroidJUnit4::class)
class VaultHideTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val emulator = Build.HARDWARE in listOf("ranchu", "goldfish")
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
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
            shell("input text $CODE")
            shell("input keyevent 66")
        }
        assertTrue(done?.getOrThrow() == true)
    }

    private fun page(): ByteArray {
        val b = Bitmap.createBitmap(1600, 1000, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.WHITE)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 80f }
            drawText("Buona giornata", 150f, 250f, p)
            drawText("333 1234567", 150f, 650f, p)
        }
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
    }

    /** Tutti i file dell'app: nome e grandezza, tranne quelli chiusi della Cassaforte e quelli che Android scrive per conto suo. */
    private fun files() = listOf(context.filesDir, context.cacheDir, context.noBackupFilesDir).flatMap { it.walk() }
        .filter { it.isFile && !it.startsWith(File(context.filesDir, "vault")) }.map { it.path }.toSet()

    @Before fun start() {
        assumeTrue("solo sull'emulatore", emulator)
        app.settings.introSeen()
        shell("locksettings set-pin $CODE")
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
    }

    @After fun clean() {
        if (!emulator) return
        if (::scenario.isInitialized) {
            ask { app.vault.close() }
            runCatching { scenario.close() }
        }
        shell("locksettings clear --old $CODE")
        app.library.list().forEach { app.library.delete(it.id) }
        File(context.filesDir, "vault").deleteRecursively()
        ask { app.vault.reload() }
        clearPhoneKeys()
    }

    @Test fun copyStaysInside() {
        recognized { a -> app.vault.create(a, "Prova", VaultLevel.MAXIMUM, "una lunga password", null) }
        val x = ask { app.vault.open!! }
        val d = VaultDocuments(x.store, app.library)
        val bytes = page()
        val id = d.createFile("tessera.jpg", d.createFolder("Mie", null), { SealedSource(it, bytes, 0) })
        val own = d.list().first { it.id == id }
        VaultCover.set(x.store, id, true)
        ask { app.vault.changed() }
        ask { model.vaultItems.open(d.list().first { it.id == id }, d.list()) }
        until("la foto aperta") { model.vaultItems.views.size == 1 }
        val content = ask { model.vaultItems.views[0].content } as VaultContent
        val before = files()

        ask { model.hiding.open(content, "tessera.jpg") }
        until("la ricerca") { model.hiding.session?.findings != null }
        assertEquals(listOf(DataKind.PHONE), ask { model.hiding.session!!.found.map { it.kind } })
        ask { model.hiding.save() }
        until("la copia") { model.hiding.session == null && !model.hiding.saving }

        val all = d.list()
        val copy = all.single { app.getString(R.string.hide_suffix) in it.title }
        assertEquals("accanto alla foto", own.folder, copy.folder)
        assertTrue("nascosta negli screenshot come lei", copy.covered)
        assertEquals("niente fra i documenti", emptyList<Any>(), app.library.list())
        assertEquals("niente in chiaro sul telefono", emptySet<String>(), files() - before)
        ask { model.vaultItems.close(model.vaultItems.views[0]) }
        ask { model.vaultItems.open(copy, all) }
        until("la copia aperta") { model.vaultItems.views.size == 1 }
        val made = (ask { model.vaultItems.views[0].content } as VaultContent)
        val out = made.readBytes()
        val text = OcrEngine(app, listOf(OcrScript.LATIN)).use { ocr -> ocr.readings(BitmapFactory.decodeByteArray(out, 0, out.size))!!.flatten().joinToString(" ") { l -> l.words.joinToString("") { it.text } } }
        assertTrue(text, "Buona" in text)
        assertFalse(text, "333" in text || "4567" in text)

        // aperta di nuovo, chiudendo la Cassaforte se ne va
        ask { model.hiding.open(made, copy.title) }
        until("aperta") { model.hiding.session != null }
        ask { app.vault.close() }
        until("chiusa") { model.hiding.session == null }
        assertNull(ask { app.vault.open })
    }

    private companion object {
        const val CODE = "2580"
    }
}
