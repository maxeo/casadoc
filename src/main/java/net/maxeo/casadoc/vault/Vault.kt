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
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.lock.DeviceAuth
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/** Quello che di una cassaforte si sa anche da chiusa. [problem] se le sue chiavi non si leggono: non si tocca niente e lo si dice. */
data class VaultState(val level: VaultLevel, val hasCode: Boolean, val hasPhone: Boolean, val problem: VaultProblem? = null)

/**
 * La Cassaforte dell'app: quale c'è, se è aperta e quando si richiude. `lock/AppLock` decide che cosa si vede, questa quali chiavi ci sono.
 * Lo stato si legge e si cambia dal thread principale; il lavoro lungo va altrove.
 */
class Vault(private val app: CasadocApp) {
    private val place = app.vaults
    private val timer = VaultTimer(SystemClock::elapsedRealtime).also { it.listening = { listening() } }
    private val main = Handler(Looper.getMainLooper())
    private val closing = Runnable(::update)
    private var folder: VaultFolder? = null
    // chiudendo non si vede più niente subito, ma le chiavi si azzerano quando i lavori in corso hanno finito
    private val held = Held(::finish)
    // in Massima quello che la chiave del telefono ha dato: sbagliare password non fa richiedere l'impronta
    private var waiting: PhoneOpening? = null
    private var waitingFor: File? = null

    /** Le copie in chiaro per chi vuole un percorso; vivono finché è aperta. */
    val copies = ContentCopies(File(app.cacheDir, "vault-open"))

    /** null se non c'è. */
    var state by mutableStateOf<VaultState?>(null)
        private set

    /** Aperta: null se è chiusa o non c'è. */
    var open by mutableStateOf<OpenVault?>(null)
        private set

    /** Si è entrati col codice e il telefono non è stato ricollegato: la prossima volta il codice serve ancora. */
    var loose by mutableStateOf(false)
        private set

    /** Cresce quando cambia quello che contiene. */
    val revision = MutableStateFlow(0)

    /** Quello che una copia di sicurezza ha riportato. */
    val returns = VaultReturns(app, this)

    /** Chi mostra o legge qualcosa smette qui, prima che le chiavi si azzerino. */
    val onClose = ArrayList<() -> Unit>()

    /** Vero mentre si ascolta qualcosa che sta qui dentro: in Comoda la tiene aperta. */
    var listening: () -> Boolean = { false }

    /** All'avvio, prima che qualcuno usi la libreria: gli spostamenti a metà si finiscono anche da chiusa. */
    fun start() {
        // chi non ha una cassaforte non paga niente: né qui, né un ripristino da finire
        if (place.parent.isDirectory || app.library.restored.isDirectory) settle()
        find()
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
                timer.started()
                update()
            }

            override fun onActivityStopped(a: Activity) {
                timer.stopped(a.isChangingConfigurations)
                // chi stava ancora scrivendo la password ricomincia dall'impronta
                if (timer.away && !a.isChangingConfigurations && !asking) forgetOpening()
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
                if (timer.closesWithScreen) close()
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    /** Un video di Documenti ridotto in miniatura: chi lo guarda facendo altro è uscito dall'app. */
    fun pictured(inside: Boolean) {
        timer.pictured(inside)
        update()
    }

    private fun update() {
        main.removeCallbacks(closing)
        if (open == null) return
        val left = timer.check()
        if (!timer.open) close() else if (left != null) main.postDelayed(closing, left)
    }

    /** Via quelle rimaste a metà, e una a parte prende il posto di quella che non c'è. */
    private fun settle() {
        try {
            VaultFolder.all(place.parent, place.disk)
            place.ready(app.library)
        } catch (e: IOException) {
            // passeggero: la cartella resta com'è, e si riprova al prossimo avvio
            AppLog.warning("CasadocVault", LogEvent.AUTHENTICATION, e)
        }
    }

    /** Che cassaforte c'è. Se la cartella non si lascia leggere non è come non averla: se no se ne farebbe un'altra. */
    private fun find() {
        try {
            // la stessa cartella vuole lo stesso oggetto: è lui che mette in fila chi scrive
            val found = place.home()
            if (found?.root != folder?.root) folder = found
            refresh()
        } catch (e: IOException) {
            state = VaultState(VaultLevel.MAXIMUM, hasCode = false, hasPhone = false, problem = VaultProblem.KEY_BUSY)
        }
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
        state?.let { timer.level = it.level }
    }

    fun changed() {
        revision.value++
    }

    /** Chiude adesso. */
    fun close() {
        main.removeCallbacks(closing)
        timer.close()
        forgetOpening()
        if (open == null) return
        open = null
        loose = false
        // uno che non riesce a fermarsi non deve lasciare le chiavi in memoria, né gli altri senza avviso
        for (f in onClose.toList()) try {
            f()
        } catch (e: Exception) {
            AppLog.warning("CasadocVault", LogEvent.AUTHENTICATION, e)
        }
        held.close()
        changed()
    }

    private fun finish(x: OpenVault) {
        x.close()
        copies.clear()
    }

    private fun forgetOpening() {
        waiting?.forget()
        waiting = null
        waitingFor = null
    }

    /** Un lavoro che, cominciato da aperta, può finire anche se intanto si chiude; uno che sa riprendere un'altra volta dà [stop], e allora chiudendo si ferma. */
    suspend fun <T> using(stop: Progress? = null, block: suspend (OpenVault, VaultMoves) -> T): T {
        val now = held.begin(stop) ?: throw VaultException(VaultProblem.CLOSED)
        try {
            return withContext(Dispatchers.IO) { block(now, moves(now.folder)) }
        } finally {
            held.end(stop)
            changed()
        }
    }

    private fun moves(f: VaultFolder) = VaultMoves(f, app.library, forget)

    /** Toglie quello che l'app ricorda dei file in chiaro: lo riempie chi conosce miniature, testo riconosciuto e posizioni. */
    var forget: (List<File>) -> Unit = {}

    // ---------------------------------------------------------------- aprire

    private var asking = false

    /** Mentre Android chiede, coprire l'app con la sua finestra non è uscirne. */
    private suspend fun <T> asked(block: suspend () -> T): T {
        timer.asking(true)
        asking = true
        try {
            return block()
        } finally {
            asking = false
            timer.asking(false)
            update()
        }
    }

    private suspend fun ask(activity: Activity, title: String, cipher: () -> Cipher): Cipher? = asked {
        suspendCancellableCoroutine { wait ->
            val signal = VaultAuth.ask(activity, title, cipher) { r -> if (wait.isActive) if (r == null) wait.resume(null) else wait.resumeWith(r) }
            wait.invokeOnCancellation { signal.cancel() }
        }
    }

    /** Riconoscere chi usa il telefono senza usare una chiave: basta anche un volto semplice. */
    suspend fun recognize(activity: Activity, title: String): Boolean = asked {
        suspendCancellableCoroutine { wait ->
            val signal = DeviceAuth.ask(activity, title) { if (wait.isActive) wait.resume(it) }
            wait.invokeOnCancellation { signal.cancel() }
        }
    }

    private fun opened(x: OpenVault) {
        open = held.put(x)
        refresh()
        timer.opened()
        update()
        changed()
        returns.look()
    }

    /** Apre col telefono, e con la [password] in Massima. Falso se chi usa il telefono ha rinunciato; lancia [VaultException]. */
    suspend fun unlock(activity: Activity, title: String, password: String?): Boolean {
        if (folder == null) find()
        val f = folder ?: throw VaultException(state?.problem ?: VaultProblem.GONE)
        opened(byPhone(activity, title, f, password) ?: return false)
        loose = false
        // la richiesta della cassaforte è più forte di quella del blocco, e vale per tutti e due
        app.lock.unlock()
        tidyKeys()
        return true
    }

    /** Apre [f], questa o una a parte; null se chi usa il telefono ha rinunciato. */
    internal suspend fun byPhone(activity: Activity, title: String, f: VaultFolder, password: String?): OpenVault? {
        if (waitingFor != f.root) forgetOpening()
        val opening = waiting ?: run {
            val keys = withContext(Dispatchers.IO) { f.keys() }
            val phone = keys.phone ?: throw VaultException(VaultProblem.KEY_GONE)
            val cipher = ask(activity, title) { PhoneKeys.opening(phone) } ?: return null
            withContext(Dispatchers.IO) { f.unwrap(keys, cipher) }
        }
        waiting = opening
        waitingFor = f.root
        val x = try {
            withContext(Dispatchers.IO) { f.open(opening, password) }
        } catch (e: VaultException) {
            if (e.problem != VaultProblem.WRONG_PASSWORD) forgetOpening()
            throw e
        }
        forgetOpening()
        return x
    }

    /** Apre col codice, anche senza più la chiave del telefono. Poi [reseal], se no la prossima volta il codice serve ancora. Il Blocco no: non si è riconosciuto nessuno. */
    suspend fun recover(code: RecoveryCode) {
        if (folder == null) find()
        val f = folder ?: throw VaultException(state?.problem ?: VaultProblem.GONE)
        forgetOpening()
        opened(withContext(Dispatchers.IO) { f.open(code) })
        loose = true
    }

    // ---------------------------------------------------------------- creare e cambiare

    /**
     * La chiave del telefono pronta a chiudere; null se chi lo usa ha rinunciato. È quella di adesso quando può restare ([VaultKeys.keeps]):
     * così le copie di sicurezza già fatte senza codice si aprono ancora. Se no è nuova, e se non serve non resta.
     */
    private suspend fun seal(activity: Activity, title: String, level: VaultLevel, password: String?): PhoneSeal? {
        val kept = open?.keys?.takeIf { !loose && it.keeps(level) }?.phone?.alias
        val alias = withContext(Dispatchers.IO) { kept?.takeIf(PhoneKeys::exists) ?: PhoneKeys.create() }
        val cipher = ask(activity, title) { PhoneKeys.sealing(alias) } ?: return null
        return PhoneSeal(alias, cipher, level, password)
    }

    private suspend fun tidyKeys() = withContext(Dispatchers.IO) { runCatching { PhoneKeys.tidy(place.all()) } }

    /** Una cassaforte nuova, che resta aperta. Falso se si è rinunciato. */
    suspend fun create(activity: Activity, title: String, level: VaultLevel, password: String?, code: RecoveryCode?): Boolean {
        check(folder == null && state == null)
        val seal = seal(activity, title, level, password) ?: return false.also { tidyKeys() }
        val x = try {
            withContext(Dispatchers.IO) {
                place.parent.mkdirs()
                VaultFolder.create(place.parent, place.disk, seal, code)
            }
        } catch (e: Exception) {
            tidyKeys()
            throw e
        }
        folder = x.folder
        opened(x)
        return true
    }

    /** Un altro livello, un'altra password, o una chiave nuova dopo [recover]. Da aperta. */
    suspend fun reseal(activity: Activity, title: String, level: VaultLevel, password: String?): Boolean {
        val seal = seal(activity, title, level, password) ?: return false.also { tidyKeys() }
        using { x, _ -> x.reseal(seal) }
        loose = false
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
            loose = false
            tidyKeys()
        }
        refresh()
        return true
    }

    suspend fun check(code: RecoveryCode): Boolean = withContext(Dispatchers.IO) { (folder ?: throw VaultException(VaultProblem.GONE)).check(code) }

    /** Se la chiave sta nel chip di sicurezza separato; null se non si può sapere. Da aperta. */
    suspend fun inChip(): Boolean? = open?.keys?.phone?.alias?.let { alias -> withContext(Dispatchers.IO) { runCatching { PhoneKeys.inStrongBox(alias) }.getOrNull() } }

    /** Toglie la cassaforte dopo aver rimesso tutto in Documenti (vedi [VaultRemoval]); se si ferma, quello che manca è ancora qui. Da aperta. */
    suspend fun remove(progress: Progress) {
        // un'unione a metà metterebbe dentro altri documenti mentre questi escono
        returns.stop()
        try {
            using { x, moves -> VaultRemoval(x, app.library, moves).run(progress) }
        } catch (e: Exception) {
            returns.look()
            throw e
        }
        close()
        // una a parte può prendere il suo posto, anche con lo stesso nome: è un'altra
        folder = null
        withContext(Dispatchers.IO) { settle() }
        reload()
        // solo adesso che la cartella non c'è più
        tidyKeys()
    }

    /** Rilegge che cassaforte c'è: dopo un ripristino, o dopo averla tolta. */
    fun reload() {
        find()
        changed()
        returns.look()
    }
}
