package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.lock.LockTimer

/**
 * Quando la cassaforte si richiude: i tempi dei livelli sopra quelli di [LockTimer]. Senza Android, così si prova sul PC; chi la usa le dice
 * che cosa succede alle finestre e poi chiede [check].
 */
class VaultTimer(now: () -> Long) {
    private val timer = LockTimer(now)
    private var visible = 0
    private var small = false
    private var asking = 0

    /** Finché non si sa, il più severo. */
    var level = VaultLevel.MAXIMUM

    /** Si ascolta qualcosa che sta dentro. */
    var listening: () -> Boolean = { false }
    val open get() = timer.open

    /** Nessuna finestra dell'app si vede intera. */
    val away get() = visible == 0 || small

    private val delay get() = when (level) {
        VaultLevel.EASY -> 5 * 60_000L
        VaultLevel.RECOMMENDED -> 30_000L
        VaultLevel.MAXIMUM -> 0L
    }

    fun started() {
        if (visible++ == 0) timer.enter()
    }

    /** [changing]: la finestra si rifà subito, come girando il telefono. */
    fun stopped(changing: Boolean) {
        if (--visible > 0 || changing) return
        small = false
        // in Android 10 la richiesta del PIN copre l'app: non è un'uscita, ma non può nemmeno tenerla aperta per sempre
        timer.leave(if (asking > 0) maxOf(delay, ASKING) else delay)
    }

    /** Un video in miniatura si guarda facendo altro: è come essere usciti. */
    fun pictured(inside: Boolean) {
        if (inside) {
            small = true
            timer.leave(delay)
        } else if (small && visible > 0) {
            small = false
            timer.enter()
        }
    }

    /** Si sta aspettando la risposta a una richiesta di Android. Dopo, la finestra ha il tempo di tornare davanti. */
    fun asking(on: Boolean) {
        asking += if (on) 1 else -1
        if (asking == 0 && away && timer.open) timer.unlock(true, delay)
    }

    fun opened() = timer.unlock(away, delay)

    fun close() = timer.close()

    /** Se spegnere lo schermo la chiude; in Comoda contano i minuti, come uscendo. */
    val closesWithScreen get() = level != VaultLevel.EASY

    /** Chiude se è ora ([open] lo dice); altrimenti dà fra quanto ricontrollare, null se non serve. */
    fun check(): Long? {
        if (timer.open && away && level == VaultLevel.EASY && listening()) {
            // i cinque minuti si contano da quando l'ascolto finisce
            timer.unlock(true, delay)
            return LISTENING
        }
        return timer.check()
    }

    companion object {
        const val ASKING = 60_000L
        const val LISTENING = 15_000L
    }
}

/**
 * Una cosa aperta, e i lavori che la usano: [close] la toglie subito a chi guarda, ma [finish], che azzera le chiavi, arriva quando l'ultimo
 * lavoro è finito. Se intanto la si riapre si riprende la stessa: due insieme non saprebbero l'una dei cambiamenti dell'altra. Un lavoro che può
 * riprendere un'altra volta dà il suo [Progress], e chiudendo si annulla: le chiavi non aspettano lui.
 */
class Held<T : Any>(private val finish: (T) -> Unit) {
    var now: T? = null
        private set
    private var leaving: T? = null
    private var running = 0
    private val stops = HashSet<Progress>()

    /** Cresce quando si chiude, o si sarebbe chiuso: un'apertura cominciata prima non vale più ([still]). */
    var closings = 0
        private set

    fun interrupt() {
        closings++
    }

    /** [x], che si è cominciato ad aprire quando [closings] era [since]; null, e la si chiude, se intanto si doveva chiudere. */
    fun still(x: T, since: Int): T? = if (since == closings) x else null.also { finish(x) }

    /** Aperta [x]; dà quella da usare. Quella che non serve si chiude. */
    fun put(x: T): T {
        val kept = now ?: leaving
        leaving = null
        now = kept ?: x
        if (kept != null && kept !== x) finish(x)
        return now!!
    }

    fun close() {
        closings++
        val x = now ?: return
        now = null
        stops.forEach(Progress::cancel)
        if (running > 0) leaving = x else finish(x)
    }

    fun begin(stop: Progress? = null): T? = now?.also {
        running++
        if (stop != null) stops += stop
    }

    fun end(stop: Progress? = null) {
        if (stop != null) stops -= stop
        if (--running > 0) return
        val x = leaving ?: return
        leaving = null
        finish(x)
    }
}
