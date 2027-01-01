package net.maxeo.casadoc.lock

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
import kotlinx.coroutines.CompletableDeferred
import net.maxeo.casadoc.CasadocApp
import java.io.File

/**
 * Il blocco dell'app. Protegge da chi prende in mano il telefono già sbloccato, non da un attacco al telefono: i file restano nella
 * cartella privata dell'app, non cifrati da lei. Le schermate lo fanno rispettare con `ui/lock/LockGate`; chi mostra documenti fuori
 * dall'app (widget, notifiche) chiede a [isLocked] e non li mostra mai, nemmeno mentre l'app è sbloccata. Dal thread principale, salvo dove è detto.
 */
class AppLock(private val app: CasadocApp) {
    private val saved = app.getSharedPreferences("lock", Context.MODE_PRIVATE)
    private val timer = LockTimer(SystemClock::elapsedRealtime)
    private val main = Handler(Looper.getMainLooper())
    private val closing = Runnable { update() }
    private var visible = 0
    private var small = false

    // se il valore salvato non si capisce si blocca tutto, non niente
    var scope by mutableStateOf(saved.getString(SCOPE, null).let { s -> if (s == null) LockScope.OFF else LockScope.entries.firstOrNull { it.name == s } ?: LockScope.APP })
        private set
    var folders by mutableStateOf(saved.getStringSet(FOLDERS, null).orEmpty().toSet())
        private set

    /** Dopo quanti minuti fuori dall'app si richiude. */
    var minutes by mutableStateOf(saved.getInt(MINUTES, 0))
        private set

    /** C'è qualcosa di protetto: niente istantanee dello schermo, niente titoli nelle notifiche. */
    val on get() = scope != LockScope.OFF

    /** Il blocco c'è e adesso è chiuso. */
    var engaged by mutableStateOf(on)
        private set

    /** Qualcuno aspetta lo sblocco per andare avanti. */
    var asked by mutableStateOf<CompletableDeferred<Boolean>?>(null)
        private set

    /** Al posto dell'app si vede la richiesta: un ascolto non deve finire perché la sua schermata non c'è. */
    var covering = false

    fun start() {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (visible++ == 0) {
                    timer.enter()
                    update()
                }
            }

            override fun onActivityStopped(a: Activity) {
                if (--visible > 0 || a.isChangingConfigurations) return
                small = false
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
            override fun onReceive(c: Context, i: Intent) = close()
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    private val delay get() = minutes * 60_000L

    /** Un video in miniatura si guarda facendo altro: tornando all'app vale il tempo passato fuori. */
    fun pictured(inside: Boolean) {
        if (inside) {
            small = true
            if (timer.open) timer.leave(maxOf(delay, 1))
        } else if (small && visible > 0) {
            small = false
            timer.enter()
            update()
        }
    }

    // rilegge il tempo passato e, se manca ancora, si dà appuntamento
    private fun update() {
        main.removeCallbacks(closing)
        val left = if (small) null else timer.check()
        val now = on && !timer.open
        if (now != engaged) {
            engaged = now
            app.changed()
            app.files.changed()
        }
        if (left != null) main.postDelayed(closing, left)
    }

    fun close() {
        timer.close()
        update()
    }

    fun unlock() {
        timer.unlock(visible == 0, delay)
        update()
        asked?.complete(true)
        asked = null
    }

    /** Aspetta lo sblocco se serve; falso se chi usa l'app ci rinuncia. */
    suspend fun ask(): Boolean {
        if (!engaged) return true
        val waiting = asked ?: CompletableDeferred<Boolean>().also { asked = it }
        return waiting.await()
    }

    fun giveUp() {
        asked?.complete(false)
        asked = null
    }

    /** Cambia che cosa è protetto; chi chiama si è appena fatto riconoscere. Senza cartelle scelte non c'è niente da bloccare. */
    fun choose(scope: LockScope, folders: Set<String> = this.folders) {
        val new = if (scope == LockScope.FOLDERS && folders.isEmpty()) LockScope.OFF else scope
        val first = !on && new != LockScope.OFF
        saved.edit().putString(SCOPE, new.name).putStringSet(FOLDERS, folders).commit()
        this.scope = new
        this.folders = folders
        timer.unlock(visible == 0, delay)
        // le notifiche di un ascolto in corso hanno ancora il titolo: finisce
        if (first) {
            app.player.stop()
            app.speech.stop()
            app.fileAudio.close()
        }
        // chi è entrato dal computer vedrebbe quello che adesso è protetto
        if (new != LockScope.OFF) app.webOrNull?.stop()
        update()
        app.changed()
        app.widgets.refresh()
    }

    fun wait(minutes: Int) {
        this.minutes = minutes
        saved.edit().putInt(MINUTES, minutes).commit()
    }

    /**
     * Se il documento, o la voce del cestino, [id] è fra quelli protetti, anche mentre l'app è sbloccata. Nel dubbio sì. Da qualunque thread
     * che non sia quello dell'interfaccia: legge la libreria. Cambia con `CasadocApp.revision`.
     */
    fun isLocked(id: String): Boolean = when (scope) {
        LockScope.FOLDERS -> covers(scope, folders, runCatching { app.library.placeOf(id) }.getOrNull())
        else -> covers(scope, folders, null)
    }

    /** Lo stesso per il [file] che si ascolta; di quello che non si sa da dove viene, sì. Vale anche per i file del telefono, se è bloccata tutta l'app. */
    fun isLocked(file: File?): Boolean {
        if (!on) return false
        val owner = app.library.ownerOf(file ?: return true)
        return if (owner != null) isLocked(owner) else scope == LockScope.APP || file.startsWith(app.cacheDir)
    }

    /**
     * Il documento [id], o il [file], sta in una cartella col lucchetto che adesso è chiusa. Quando è bloccata tutta l'app no: quello che si ricorda
     * dei file lo si vede solo da qui.
     */
    fun shut(id: String) = scope == LockScope.FOLDERS && engaged && isLocked(id)
    fun shut(file: File) = scope == LockScope.FOLDERS && engaged && isLocked(file)

    companion object {
        private const val SCOPE = "scope"
        private const val FOLDERS = "folders"
        private const val MINUTES = "minutes"
        val WAITS = listOf(0, 1, 5)
    }
}
