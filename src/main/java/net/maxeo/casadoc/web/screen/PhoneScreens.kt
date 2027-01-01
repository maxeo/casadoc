package net.maxeo.casadoc.web.screen

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.WindowSound
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.AppRoot
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.lock.LockGate
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HttpProblem
import net.maxeo.casadoc.web.Screens
import net.maxeo.casadoc.webedit.BrowserEditing
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * L'app intera su uno schermo virtuale, per chi è entrato da «Dal computer» con un telefono. Le sue schermate non hanno il lasciapassare
 * ([net.maxeo.casadoc.ui.Reserved]). Uno schermo solo alla volta: si spegne quando chi guarda se ne va, o non si fa più sentire.
 */
class PhoneScreens(private val app: CasadocApp, /** Lo schermo si è acceso o spento. */ private val changed: () -> Unit) : Screens {
    /** Perché lo schermo si è chiuso, detto alla pagina. */
    private enum class End(val word: String) { TAKEN("taken"), PHONE("phone"), AWAY("away") }

    /** Lo schermo aperto e quello che ci sta sopra. Dal thread principale, tranne quello che serve a mandare le immagini. */
    internal inner class Shown(val guest: Guest, width: Int, height: Int, dpi: Int, saved: Bundle?, /** Come liberare quello che è già nato, se il resto non riesce. */ undo: MutableList<() -> Unit>) : Viewer {
        override val name get() = guest.name
        // ogni immagine ha la sua risposta, e da fermo gliene si chiede una ogni pochi secondi
        override val here get() = guest.inside && SystemClock.elapsedRealtime() - heard < QUIET

        private val main = Handler(Looper.getMainLooper())
        private val store = ViewModelStore().also { undo += it::clear }
        @Volatile var frames = ScreenFrames(width, height).also { undo += it::close }
            private set

        // privato (nessun segnale di quelli pubblici): ci mette finestre solo chi l'ha creato, e non copia lo schermo vero
        private fun display(width: Int, height: Int, dpi: Int): VirtualDisplay = app.getSystemService(DisplayManager::class.java)
            .createVirtualDisplay("CasaDoc", width, height, dpi, frames.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        // prima dei modelli, che se lo prendono nascendo
        override val sound = WindowSound(app, this).also { undo += it::close }

        private var display = display(width, height, dpi).also { undo += it::release }
        val id get() = display.display.displayId

        var owner = owner(saved).also { undo += it::end }
            private set
        val model = ViewModelProvider(owner)[AppViewModel::class.java]
        private val files = ViewModelProvider(owner)[FilesViewModel::class.java]
        private val apps = ViewModelProvider(owner)[AppsViewModel::class.java]
        val input = ScreenInput({ id }, { owner.onBackPressedDispatcher.onBackPressed() }, { window.keyboard(it) }, ::copied)
        private var ended = false
        var window = window { undo += it::end }
            private set

        /** Quello che la pagina deve sapere, fuori dalle immagini. */
        val news = ConcurrentLinkedQueue<Pair<String, JsonValue>>()
        private var editing = false
        private var selecting = false

        /** Le immagini mandate, e quelle che la pagina ha finito di disegnare. */
        val sent = AtomicLong()
        val seen = AtomicLong()
        val streams = AtomicInteger()
        @Volatile var heard = SystemClock.elapsedRealtime()
        @Volatile var end: String? = null

        private fun owner(saved: Bundle?) = ScreenOwner(app, this, store, saved) { tell("left", JsonBool(true)) }

        private fun window(born: (ScreenWindow) -> Unit = {}): ScreenWindow {
            lateinit var w: ScreenWindow
            w = ScreenWindow(app, owner, display.display, this, { main.post { if (!ended && window === w) again() } }, ::look) { CasadocTheme { LockGate(model, null) { AppRoot(model, files, apps, null) } } }
            born(w)
            return w.also { it.show() }
        }

        // come quando Android rifà un'attività: i modelli restano, e le schermate ritrovano quello che avevano salvato
        private fun again(meanwhile: () -> Unit = {}) {
            val saved = owner.save()
            window.end()
            owner.end()
            meanwhile()
            owner = owner(saved)
            window = window()
        }

        private var size = Triple(width, height, dpi)

        fun resize(width: Int, height: Int, dpi: Int) {
            val new = Triple(width, height, dpi)
            if (new == size) return
            size = new
            // prima di Android 12 una Presentation non segue il suo schermo, e quelle nuove riavrebbero le misure vecchie, tenute in memoria col suo
            // numero: si chiuderebbero da sole, una dopo l'altra. Uno schermo nuovo ha un altro numero
            if (Build.VERSION.SDK_INT < 31) return again {
                display.release()
                frames.close()
                frames = ScreenFrames(width, height)
                display = display(width, height, dpi)
                ScreenBar.display = id
            }
            // prima quelle vecchie: insieme potrebbero non starci
            display.surface = null
            frames.close()
            frames = ScreenFrames(width, height)
            display.surface = frames.surface
            display.resize(width, height, dpi)
        }

        override fun copied(text: String) = tell("copied", JsonText(text))

        // dopo quello che direbbe la schermata: «non si può stampare» farebbe pensare a un guasto
        override fun refused() = told(UiText(R.string.screen_only_phone))

        override fun told(text: UiText) {
            main.post { model.say(text) }
        }

        fun tell(name: String, value: JsonValue) {
            news += name to value
            frames.hurry()
        }

        /** Se si scrive o si è scelto del testo può cambiare anche un po' dopo il tocco. */
        fun look() {
            if (ended) return
            input.editing.let { if (it != editing) tell("editing", JsonBool(it)); editing = it }
            window.selecting.let { if (it != selecting) tell("selecting", JsonBool(it)); selecting = it }
        }

        fun lookAgain() {
            look()
            for (wait in listOf(60L, 250L)) main.postDelayed(::look, wait)
        }

        /** Un foglio nuovo prende il fuoco quando la sua pagina è pronta, molto dopo il tocco: chi guarda deve poterci scrivere senza toccarlo. */
        fun follow() {
            input.follow()
            look()
        }

        /** Chi si ricollega non sa niente di com'è. */
        fun retell() {
            tell("editing", JsonBool(editing))
            tell("selecting", JsonBool(selecting))
        }

        /** Spegne tutto, anche se qualcosa si era già rotto; dà quello che serve per ritrovarlo com'era. */
        fun close(): Bundle? {
            val saved = runCatching { owner.save() }.getOrNull()
            ended = true
            free(listOf(window::end, owner::end, store::clear, sound::close, { display.release() }, { frames.close() }))
            return saved
        }
    }

    // uno che non riesce non ferma gli altri
    private fun free(steps: List<() -> Unit>) {
        for (step in steps) runCatching(step).onFailure { AppLog.warning(TAG, LogEvent.WEB, it) }
    }

    @Volatile internal var shown: Shown? = null
        private set

    /** Com'era l'app di chi si è allontanato: tornando la ritrova, come quando Android la chiude. Sta solo in memoria. */
    private var left: Pair<Guest, Bundle>? = null

    /** Dopo quanto silenzio si pensa che chi guarda sia andato via. Lo accorcia solo una prova. */
    internal var silence = 60_000L
    private var watching: Job? = null

    private fun mine(guest: Guest) = shown?.takeIf { it.guest === guest } ?: throw HttpProblem(404)

    private fun <T> main(block: suspend () -> T): T = runBlocking(Dispatchers.Main) { block() }

    override fun start(guest: Guest, width: Int, height: Int, dpi: Int, take: Boolean): JsonObject {
        if (width !in 240..3840 || height !in 240..3840 || width * height > MAX_PIXELS || dpi !in 100..640) throw HttpProblem(400)
        return main {
            val now = shown
            if (!guest.inside) throw HttpProblem(401)
            if (now?.guest === guest) {
                now.heard = SystemClock.elapsedRealtime()
                try {
                    now.resize(width, height, dpi)
                } catch (e: Exception) {
                    AppLog.warning(TAG, LogEvent.WEB, e)
                    end(End.AWAY)
                    throw HttpProblem(503)
                } catch (e: OutOfMemoryError) {
                    end(End.AWAY)
                    throw HttpProblem(503)
                }
                return@main JsonObject()
            }
            if (now != null && now.guest.inside && !take) return@main JsonObject("busy" to JsonText(now.guest.name))
            answer(guest)?.let { return@main JsonObject("private" to JsonText(it)) }
            end(End.TAKEN)
            open(guest, width, height, dpi)
            JsonObject()
        }
    }

    /** Chi aspetta che dal telefono gli si lasci aprire l'app: farlo chiude la Cassaforte, che lì si sta usando. */
    internal var wish by mutableStateOf<Guest?>(null)
        private set
    private var asked = 0L

    // il no vale finché resta aperta quella a cui si è detto
    private var denied: OpenVault? = null

    // entrando dal telefono nella Cassaforte, aprirla chiede qualche secondo: chi è stato appena chiuso non torna prima
    private var held = 0L

    /** Che cosa dire a [guest] se prima deve rispondere il telefono: aspettare, o no; null se può aprire. Una Cassaforte lasciata aperta da chi è andato altrove si chiude e basta. */
    private fun answer(guest: Guest): String? {
        val vault = app.vault.open
        val now = SystemClock.elapsedRealtime()
        if (now < held) return "no"
        if (vault == null || !BrowserEditing.onScreen()) {
            denied = null
            wish = null
            return null
        }
        if (denied === vault) return "no"
        // una domanda per volta
        if (wish != null && wish !== guest) return "wait"
        asked = now
        if (wish == null) {
            wish = guest
            app.scope.launch {
                // chi non lo richiede più se n'è andato
                while (wish === guest) {
                    delay(1_000)
                    if (wish === guest && (!guest.inside || app.vault.open == null || SystemClock.elapsedRealtime() - asked > PATIENCE)) wish = null
                }
            }
        }
        return "wait"
    }

    /** La risposta del telefono a chi aspetta. */
    internal fun reply(yes: Boolean) {
        if (wish == null) return
        wish = null
        if (yes) app.vault.close() else denied = app.vault.open
    }

    /** Chiude l'app là per entrare nella Cassaforte qui. */
    internal fun endForVault() {
        end()
        held = SystemClock.elapsedRealtime() + ENTERING
    }

    private fun open(guest: Guest, width: Int, height: Int, dpi: Int) {
        // prima il divieto, poi le chiavi via: fra i due non se ne può aprire un'altra
        ScreenBar.on = true
        val undo = ArrayList<() -> Unit>()
        try {
            app.vault.close()
            val s = Shown(guest, width, height, dpi, left?.takeIf { it.first === guest }?.second, undo)
            ScreenBar.display = s.id
            shown = s
            watching = app.scope.launch { watch(s) }
        } catch (e: Exception) {
            // ci sono telefoni che non lasciano creare uno schermo: resta la pagina
            AppLog.warning(TAG, LogEvent.WEB, e)
            throw HttpProblem(503)
        } catch (e: OutOfMemoryError) {
            throw HttpProblem(503)
        } finally {
            left = null
            // nato a metà, per qualunque motivo: non ne resta niente
            if (shown == null) {
                free(undo.asReversed())
                ScreenBar.display = null
                ScreenBar.on = false
            }
        }
        changed()
    }

    /** Chi guarda risponde a ogni immagine e, se non si muove niente, ogni pochi secondi: se tace è andato via. */
    private suspend fun watch(s: Shown) {
        while (shown === s) {
            delay(FOLLOW)
            if (shown === s) s.follow()
            if (shown === s && (!s.guest.inside || SystemClock.elapsedRealtime() - s.heard > silence)) end(End.AWAY)
        }
    }

    override fun stop(guest: Guest) = main {
        if (wish === guest) wish = null
        if (shown?.guest === guest) end(End.AWAY)
    }

    /** Lo si chiude dal telefono. Dal thread principale. */
    fun end() = end(End.PHONE)

    private fun end(why: End) {
        val s = shown ?: return
        s.end = why.word
        shown = null
        watching?.cancel()
        watching = null
        val saved = s.close()
        if (s.guest.inside && saved != null) left = s.guest to saved
        ScreenBar.display = null
        ScreenBar.on = false
        changed()
    }

    /** «Dal computer» si spegne: non resta niente di nessuno. Dal thread principale. */
    fun clear() {
        end()
        wish = null
        held = 0
        left = null
    }

    override fun input(guest: Guest, body: JsonObject) {
        val s = mine(guest)
        s.heard = SystemClock.elapsedRealtime()
        (body["seen"] as? JsonNumber)?.raw?.toLongOrNull()?.let {
            s.seen.set(it)
            s.frames.wake()
        }
        val list = (body["events"] as? JsonArray)?.items.orEmpty()
        if (list.isNotEmpty()) main {
            if (shown !== s) return@main
            s.input.focus()
            for (e in list.take(MAX_EVENTS)) if (shown === s) (e as? JsonObject)?.let { s.input.take(it) }
            if (shown === s) s.lookAgain()
        }
    }

    override fun frames(guest: Guest, out: OutputStream) {
        val s = mine(guest)
        // chi si ricollega prende il posto del collegamento di prima, che forse non si è ancora accorto di essere caduto
        val turn = s.streams.incrementAndGet()
        s.seen.set(s.sent.get())
        s.frames.again()
        main { if (shown === s) s.retell() }
        var beat = System.nanoTime()
        while (guest.inside && shown === s && s.streams.get() == turn) {
            val from = s.frames
            val f = from.next(STILL) { s.sent.get() - s.seen.get() < AHEAD }
            if (s.streams.get() != turn) break
            val news = generateSequence { s.news.poll() }.toList()
            // fermo: ogni tanto si scrive lo stesso, e la pagina risponde
            if (f == null && news.isEmpty() && System.nanoTime() - beat < BEAT) continue
            beat = System.nanoTime()
            for (one in news) packet(out, JsonObject(one.first to one.second), null)
            if (f != null) packet(out, JsonObject("n" to JsonNumber(s.sent.incrementAndGet()), "w" to JsonNumber(from.width.toLong()), "h" to JsonNumber(from.height.toLong()), "y" to JsonNumber(f.y.toLong())), f.jpeg)
            else if (news.isEmpty()) packet(out, JsonObject("beat" to JsonBool(true)), null)
        }
        s.end?.let { packet(out, JsonObject("end" to JsonText(it)), null) }
    }

    private fun packet(out: OutputStream, head: JsonObject, picture: ByteArray?) {
        val h = Json.compact(head).toByteArray()
        val all = ByteBuffer.allocate(8 + h.size + (picture?.size ?: 0)).putInt(h.size).putInt(picture?.size ?: 0).put(h)
        picture?.let(all::put)
        out.write(all.array())
        out.flush()
    }

    private companion object {
        const val TAG = "CasadocScreen"
        const val MAX_PIXELS = 5_000_000
        const val MAX_EVENTS = 500

        /** Immagini in viaggio non ancora viste dal browser: con due la rete lavora mentre lui disegna. */
        const val AHEAD = 2
        const val STILL = 200L
        const val FOLLOW = 300L

        /** La pagina lo richiede ogni due secondi. */
        const val PATIENCE = 8_000L
        const val ENTERING = 60_000L

        /** Chi non risponde da tanto forse se n'è già andato: non lo si aspetta per una domanda. */
        const val QUIET = 12_000L
        const val BEAT = 5_000_000_000L
    }
}
