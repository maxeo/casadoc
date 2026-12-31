package net.maxeo.casadoc.web.screen

import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.AppRoot
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.lock.LockGate
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.Screens
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** PROVA 1B. L'app intera, senza [net.maxeo.casadoc.ui.Reserved], su uno schermo virtuale per chi è entrato da «Dal computer». Uno alla volta: chi arriva dopo prende il posto. */
class PhoneScreens(private val app: CasadocApp) : Screens {
    /** Lo schermo aperto e quello che ci sta sopra. Dal thread principale, tranne [frames] e i contatori. */
    internal inner class Shown(val guest: Guest, width: Int, height: Int, dpi: Int) {
        val owner = ScreenOwner(app, ::refused)
        @Volatile var frames = ScreenFrames(width, height)
        // privato (nessun segnale di quelli pubblici): ci mette finestre solo chi l'ha creato, e non copia lo schermo vero
        private val display: VirtualDisplay = app.getSystemService(DisplayManager::class.java)
            .createVirtualDisplay("CasaDoc", width, height, dpi, frames.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        val id = display.display.displayId
        val input = ScreenInput(id, owner.onBackPressedDispatcher::onBackPressed)
        val model = ViewModelProvider(owner)[AppViewModel::class.java]
        private val files = ViewModelProvider(owner)[FilesViewModel::class.java]
        private val apps = ViewModelProvider(owner)[AppsViewModel::class.java]
        var window = open()
            private set
        val sent = AtomicLong()
        val seen = AtomicLong()
        @Volatile var appliedAt = 0L
        @Volatile var editing = false
        @Volatile var windows = 1

        private fun open() = ScreenWindow(owner, display.display) { CasadocTheme { LockGate(model, null) { AppRoot(model, files, apps, null) } } }.also { it.show() }

        fun resize(width: Int, height: Int, dpi: Int) {
            val old = frames
            frames = ScreenFrames(width, height)
            display.surface = frames.surface
            display.resize(width, height, dpi)
            old.close()
            // prima di Android 12 una Presentation non segue il suo schermo: si chiude da sola, e se ne fa un'altra sugli stessi dati
            if (Build.VERSION.SDK_INT < 31) {
                window.dismiss()
                window = open()
            }
        }

        private fun refused(intent: Intent?) {
            Log.i(TAG, "rifiutata: ${intent?.component?.className ?: intent?.action ?: "una scelta o un permesso"}")
            model.say(UiText.plain("Si fa solo dal telefono"))
        }

        fun close() {
            window.dismiss()
            owner.end()
            display.release()
            frames.close()
        }
    }

    @Volatile internal var shown: Shown? = null
        private set

    private fun mine(guest: Guest) = shown?.takeIf { it.guest === guest } ?: throw HttpProblem(404)

    private fun <T> main(block: suspend () -> T): T = runBlocking(Dispatchers.Main) { block() }

    override fun start(guest: Guest, width: Int, height: Int, dpi: Int): JsonObject {
        if (width !in 240..3840 || height !in 240..3840 || width * height > MAX_PIXELS || dpi !in 100..640) throw HttpProblem(400)
        main {
            val now = shown
            if (now?.guest === guest) return@main now.resize(width, height, dpi)
            now?.close()
            shown = null
            // prima il divieto, poi le chiavi via: fra i due non se ne può aprire un'altra
            ScreenBar.on = true
            app.vault.close()
            try {
                shown = Shown(guest, width, height, dpi).also { ScreenBar.display = it.id }
            } catch (e: Throwable) {
                Log.e(TAG, "non si apre", e)
                ScreenBar.on = false
                throw e
            }
        }
        return JsonObject("width" to JsonNumber(width.toLong()), "height" to JsonNumber(height.toLong()), "bits" to JsonNumber(ScreenWindow.Mark.BITS.toLong()), "side" to JsonNumber(ScreenWindow.Mark.SIDE.toLong()),
            "phone" to JsonText("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, CasaDoc ${BuildConfig.VERSION_NAME}${if (BuildConfig.DEBUG) " debug" else ""}"))
    }

    override fun stop(guest: Guest) = main { if (shown?.guest === guest) end() }

    /** Lo si chiude dal telefono, o si spegne «Dal computer». Dal thread principale. */
    fun end() {
        shown?.close()
        shown = null
        ScreenBar.display = null
        ScreenBar.on = false
    }

    override fun input(guest: Guest, body: JsonObject): JsonObject {
        val s = mine(guest)
        (body["seen"] as? JsonNumber)?.raw?.toLongOrNull()?.let {
            s.seen.set(it)
            s.frames.wake()
        }
        val list = (body["events"] as? JsonArray)?.items.orEmpty()
        val mark = (body["mark"] as? JsonNumber)?.raw?.toIntOrNull()
        if (list.isNotEmpty() || mark != null) main {
            if (shown !== s) return@main
            s.input.focus()
            for (e in list.take(500)) (e as? JsonObject)?.let { s.input.take(it) }
            if (mark != null) s.window.mark.value = if (mark < 0) -1 else mark and 0xffff
            s.editing = s.input.editing
            s.windows = s.input.windows().size
            s.appliedAt = System.nanoTime()
        }
        return JsonObject("editing" to JsonBool(s.editing), "drawn" to JsonNumber(s.frames.count))
    }

    override fun frames(guest: Guest, out: OutputStream) {
        val s = mine(guest)
        s.seen.set(s.sent.get())
        s.frames.again()
        var beat = System.nanoTime()
        while (guest.inside && shown === s) {
            val from = s.frames
            val f = from.next(STILL) { s.sent.get() - s.seen.get() < AHEAD }
            if (f == null) {
                // fermo: ogni tanto si scrive lo stesso, per accorgersi di chi se n'è andato
                if (System.nanoTime() - beat > 2_000_000_000L) {
                    beat = System.nanoTime()
                    packet(out, JsonObject("editing" to JsonBool(s.input.let { main { it.editing } }.also { s.editing = it })), null)
                }
                continue
            }
            beat = System.nanoTime()
            packet(out, JsonObject("n" to JsonNumber(s.sent.incrementAndGet()), "w" to JsonNumber(from.width.toLong()), "h" to JsonNumber(from.height.toLong()), "y" to JsonNumber(f.y.toLong()),
                "fine" to JsonBool(f.fine), "waited" to JsonNumber(f.waited), "read" to JsonNumber(f.read), "encoded" to JsonNumber(f.encoded),
                // dall'ultimo tocco dato all'app a quando Android ha disegnato
                "drew" to JsonNumber(((f.shownAt - s.appliedAt) / 1000).coerceIn(-1, 10_000_000)), "editing" to JsonBool(s.editing), "windows" to JsonNumber(s.windows.toLong())), f.jpeg)
        }
    }

    private fun packet(out: OutputStream, head: JsonObject, picture: ByteArray?) {
        val h = Json.compact(head).toByteArray()
        val all = ByteBuffer.allocate(8 + h.size + (picture?.size ?: 0)).putInt(h.size).putInt(picture?.size ?: 0).put(h)
        picture?.let(all::put)
        out.write(all.array())
        out.flush()
    }

    override fun exact(guest: Guest, quality: Int?): ByteArray? = mine(guest).frames.exact(quality)

    companion object {
        private const val TAG = "CasadocScreen"
        private const val MAX_PIXELS = 5_000_000
        /** Fotogrammi in viaggio non ancora visti dal browser: con due la rete lavora mentre lui disegna. */
        private const val AHEAD = 2
        private const val STILL = 200L

        /** Solo in debug, nella beta o nella copia di prova. */
        val allowed = BuildConfig.DEBUG || "-beta" in BuildConfig.VERSION_NAME || "-proof" in BuildConfig.VERSION_NAME
    }
}
