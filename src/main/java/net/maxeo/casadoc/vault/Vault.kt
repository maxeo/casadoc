package net.maxeo.casadoc.vault

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.content.ContentCopies
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.lock.LockTimer
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/** Quello che di una cassaforte si sa anche da chiusa. [problem] se le sue chiavi non si leggono: non si tocca niente e lo si dice. */
data class VaultState(val level: VaultLevel, val hasCode: Boolean, val hasPhone: Boolean, val problem: VaultProblem? = null)

/**
 * La Cassaforte dell'app: quale c'è, se è aperta e quando si richiude. `lock/AppLock` decide che cosa si vede, questa quali chiavi ci sono.
 * Lo stato si legge e si cambia dal thread principale; il lavoro lungo va altrove.
 */
class Vault(private val app: CasadocApp) {
    private val parent = File(app.filesDir, "vault")
    private val disk = VaultDisk(app.filesDir::roomLeft)
    private val timer = LockTimer(SystemClock::elapsedRealtime)
    private val main = Handler(Looper.getMainLooper())
    private val closing = Runnable(::update)
    private var visible = 0
    private var folder: VaultFolder? = null
    // le operazioni in corso: chiudendo non si vede più niente subito, ma le chiavi si azzerano quando hanno finito
    private var running = 0
    private var leaving: OpenVault? = null
    // in Massima quello che la chiave del telefono ha dato: sbagliare password non fa richiedere l'impronta
    private var waiting: PhoneOpening? = null

    /** Le copie in chiaro per chi vuole un percorso; vivono finché è aperta. */
    val copies = ContentCopies(File(app.cacheDir, "vault-open"))

    /** null se non c'è. */
    var state by mutableStateOf<VaultState?>(null)
        private set

    /** Aperta: null se è chiusa o non c'è. */
    var open by mutableStateOf<OpenVault?>(null)
        private set

    /** Cresce quando cambia quello che contiene. */
    val revision = MutableStateFlow(0)

    /** Chi mostra o legge qualcosa smette qui, prima che le chiavi si azzerino. */
    val onClose = ArrayList<() -> Unit>()

    /** Vero mentre si ascolta qualcosa che sta qui dentro: in Comoda la tiene aperta. */
    var listening: () -> Boolean = { false }

    /** All'avvio, prima che qualcuno usi la libreria: gli spostamenti a metà si finiscono anche da chiusa. */
    fun start() {
        folder = VaultFolder.all(parent, disk).firstOrNull()
        refresh()
        copies.clear()
        folder?.let { f ->
            try {
                moves(f).settle()
            } catch (e: Exception) {
                // si riprova alla prossima apertura: niente si perde
                AppLog.warning("CasadocVault", LogEvent.AUTHENTICATION, e)
            }
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (visible++ == 0) {
                    timer.enter()
                    update()
                }
            }

            override fun onActivityStopped(a: Activity) {
                if (--visible > 0 || a.isChangingConfigurations) return
                timer.leave(delay)
                update()
            }

            override fun onActivityCreated(a: Activity, state: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (state?.level != VaultLevel.EASY) close()
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    private val delay get() = when (state?.level) {
        VaultLevel.EASY -> 5 * 60_000L
        VaultLevel.RECOMMENDED -> 30_000L
        else -> 0L
    }

    private fun update() {
        main.removeCallbacks(closing)
        if (open == null) return
        if (visible == 0 && state?.level == VaultLevel.EASY && listening()) {
            // i cinque minuti si contano da quando l'ascolto finisce
            timer.unlock(true, delay)
            main.postDelayed(closing, 15_000)
            return
        }
        val left = timer.check()
        if (!timer.open) close() else if (left != null) main.postDelayed(closing, left)
    }

    private fun refresh() {
        state = folder?.let { f ->
            try {
                f.keys().run { VaultState(level, hasCode, phone != null) }
            } catch (e: VaultException) {
                VaultState(VaultLevel.RECOMMENDED, hasCode = false, hasPhone = false, problem = e.problem)
            } catch (e: IOException) {
                VaultState(VaultLevel.RECOMMENDED, hasCode = false, hasPhone = false, problem = VaultProblem.KEY_BUSY)
            }
        }
    }

    fun changed() {
        revision.value++
    }

    /** Chiude adesso. */
    fun close() {
        main.removeCallbacks(closing)
        timer.close()
        forgetOpening()
        val now = open ?: return
        open = null
        onClose.toList().forEach { it() }
        if (running > 0) leaving = now else finish(now)
        changed()
    }

    private fun finish(x: OpenVault) {
        x.close()
        copies.clear()
    }

    private fun forgetOpening() {
        waiting?.forget()
        waiting = null
    }

    /** Un lavoro che, cominciato da aperta, può finire anche se intanto si chiude. */
    suspend fun <T> using(block: suspend (OpenVault, VaultMoves) -> T): T {
        val now = open ?: throw VaultException(VaultProblem.CLOSED)
        running++
        try {
            return withContext(Dispatchers.IO) { block(now, moves(now.folder)) }
        } finally {
            running--
            if (running == 0) leaving?.let {
                leaving = null
                finish(it)
            }
            changed()
        }
    }

    private fun moves(f: VaultFolder) = VaultMoves(f, app.library, forget)

    /** Toglie quello che l'app ricorda dei file in chiaro: lo riempie chi conosce miniature, testo riconosciuto e posizioni. */
    var forget: (List<File>) -> Unit = {}

    // ---------------------------------------------------------------- aprire

    private suspend fun ask(activity: Activity, title: String, cipher: () -> Cipher): Cipher? = suspendCancellableCoroutine { wait ->
        val signal = VaultAuth.ask(activity, title, cipher) { r ->
            if (wait.isActive) if (r == null) wait.resume(null) else r.fold(wait::resume) { wait.cancelWith(it) }
        }
        wait.invokeOnCancellation { signal.cancel() }
    }

    private fun kotlinx.coroutines.CancellableContinuation<Cipher?>.cancelWith(e: Throwable) = resumeWith(Result.failure(e))

    private fun opened(x: OpenVault) {
        // aperta con un'altra intanto rimasta aperta: non succede, ma due chiavi in memoria no
        open?.takeIf { it !== x }?.close()
        open = x
        refresh()
        timer.unlock(visible == 0, delay)
        // la richiesta della cassaforte è più forte di quella del blocco, e vale per tutti e due
        app.lock.unlock()
        update()
        changed()
    }

    /** Apre col telefono, e con la [password] in Massima. Falso se chi usa il telefono ha rinunciato; lancia [VaultException]. */
    suspend fun unlock(activity: Activity, title: String, password: String?): Boolean {
        val f = folder ?: throw VaultException(VaultProblem.GONE)
        val opening = waiting ?: run {
            val keys = withContext(Dispatchers.IO) { f.keys() }
            val phone = keys.phone ?: throw VaultException(VaultProblem.KEY_GONE)
            val cipher = ask(activity, title) { PhoneKeys.opening(phone) } ?: return false
            withContext(Dispatchers.IO) { f.unwrap(keys, cipher) }
        }
        waiting = opening
        val x = try {
            withContext(Dispatchers.IO) { f.open(opening, password) }
        } catch (e: VaultException) {
            if (e.problem != VaultProblem.WRONG_PASSWORD) forgetOpening()
            throw e
        }
        forgetOpening()
        opened(x)
        withContext(Dispatchers.IO) { runCatching { PhoneKeys.tidy(VaultFolder.all(parent, disk)) } }
        return true
    }

    /** Apre col codice, anche senza più la chiave del telefono. Poi [reseal], se no la prossima volta il codice serve ancora. */
    suspend fun recover(code: RecoveryCode) {
        val f = folder ?: throw VaultException(VaultProblem.GONE)
        forgetOpening()
        opened(withContext(Dispatchers.IO) { f.open(code) })
    }

    // ---------------------------------------------------------------- creare e cambiare

    /** Una chiave nuova del telefono, pronta a chiudere; null se chi lo usa ha rinunciato, e allora non resta. */
    private suspend fun seal(activity: Activity, title: String, level: VaultLevel, password: String?): PhoneSeal? {
        val alias = withContext(Dispatchers.IO) { PhoneKeys.create() }
        val cipher = ask(activity, title) { PhoneKeys.sealing(alias) } ?: return null
        return PhoneSeal(alias, cipher, level, password)
    }

    private suspend fun tidyKeys() = withContext(Dispatchers.IO) { runCatching { PhoneKeys.tidy(VaultFolder.all(parent, disk)) } }

    /** Una cassaforte nuova, che resta aperta. Falso se si è rinunciato. */
    suspend fun create(activity: Activity, title: String, level: VaultLevel, password: String?, code: RecoveryCode?): Boolean {
        check(folder == null)
        val seal = seal(activity, title, level, password) ?: return false.also { tidyKeys() }
        val x = withContext(Dispatchers.IO) {
            parent.mkdirs()
            VaultFolder.create(parent, disk, seal, code)
        }
        folder = x.folder
        opened(x)
        return true
    }

    /** Un altro livello, un'altra password, o una chiave nuova dopo [recover]. Da aperta. */
    suspend fun reseal(activity: Activity, title: String, level: VaultLevel, password: String?): Boolean {
        val seal = seal(activity, title, level, password) ?: return false.also { tidyKeys() }
        using { x, _ -> x.reseal(seal) }
        refresh()
        update()
        tidyKeys()
        return true
    }

    /** Un codice a chi non l'aveva, o uno nuovo al posto di quello di prima: solo questo chiede di farsi riconoscere, perché cambia anche la chiave. */
    suspend fun setCode(activity: Activity, title: String, code: RecoveryCode, password: String?): Boolean {
        val now = state ?: throw VaultException(VaultProblem.GONE)
        if (!now.hasCode) using { x, _ -> x.addCode(code) } else {
            val seal = seal(activity, title, now.level, password) ?: return false.also { tidyKeys() }
            using { x, _ -> x.renewCode(code, seal) }
            tidyKeys()
        }
        refresh()
        return true
    }

    suspend fun check(code: RecoveryCode): Boolean = withContext(Dispatchers.IO) { (folder ?: throw VaultException(VaultProblem.GONE)).check(code) }

    /** Rilegge che cassaforte c'è: dopo un ripristino, o dopo averla tolta. */
    fun reload() {
        folder = VaultFolder.all(parent, disk).firstOrNull()
        refresh()
        changed()
    }
}
