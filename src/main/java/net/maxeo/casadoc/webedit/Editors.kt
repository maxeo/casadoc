package net.maxeo.casadoc.webedit

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

/** Chi tiene aperto qualcosa: l'editor del telefono, quello dell'app mandata a un altro schermo, o una sessione del browser. Dal thread principale. */
interface Holder {
    /** Il nome del dispositivo da cui si modifica; null è il telefono. */
    val browser: String?

    /** Sta modificando una di [keys] (vedi [Editors]). */
    fun holds(keys: Set<String>): Boolean

    /** I file che servono a quello che si sta modificando, passi da annullare compresi. */
    val using: Collection<File> get() = emptyList()

    /** [by] vorrebbe continuare lui: sì o no. Si aspetta la risposta. */
    suspend fun asked(by: String): Boolean

    /** Lascia a [to] (null: il telefono), senza perdere niente: dà la sessione intera, coi passi da annullare; null se adesso non si può. */
    suspend fun release(to: String?): Any?
}

/**
 * Chi sta modificando che cosa, fra il telefono, lo schermo lontano e i browser: un posto solo per volta. Una cosa si chiama `file:<percorso>`, `item:<voce di Documenti>`,
 * `draft:<immagine a metà>` o `project:<montaggio>`, e può avere più nomi. Dal thread principale.
 */
class Editors {
    private val holders = LinkedHashSet<Holder>()

    fun enter(h: Holder) { holders += h }
    fun leave(h: Holder) { holders -= h }

    fun holder(keys: Set<String>, among: (Holder) -> Boolean = { true }): Holder? = holders.firstOrNull { among(it) && it.holds(keys) }

    /** Chi ha aperto una di [keys] da un altro dispositivo. */
    fun browser(vararg keys: String): Holder? = holder(keys.toSet()) { it.browser != null }

    /** Mentre [block] apre [keys], che ancora non sono di nessuno, non le può aprire nessun altro. */
    suspend fun <T> opening(keys: Set<String>, name: String?, block: suspend () -> T): T {
        val coming = object : Holder {
            override val browser = name
            override fun holds(keys: Set<String>) = keys.any { it in all }
            override suspend fun asked(by: String) = false
            override suspend fun release(to: String?): Any? = null
            private val all = keys
        }
        holders += coming
        try {
            return block()
        } finally {
            holders -= coming
        }
    }

    sealed interface Claim {
        /** Non lo teneva più nessuno. */
        data object Free : Claim
        class Given(val work: Any) : Claim
        data object Refused : Claim
    }

    /** [by] chiede [keys] a chi le ha. Chi non risponde in [ANSWER] ha detto di no. */
    suspend fun claim(keys: Set<String>, by: String): Claim {
        val h = holder(keys) ?: return Claim.Free
        val yes = try {
            withTimeout(ANSWER) { h.asked(by) }
        } catch (e: TimeoutCancellationException) {
            false
        }
        if (!yes) return Claim.Refused
        // intanto può averlo chiuso, o passato a un altro
        if (h !in holders || !h.holds(keys)) return if (holder(keys) == null) Claim.Free else Claim.Refused
        return handed(h, keys, by)?.let(Claim::Given) ?: Claim.Refused
    }

    /** [h] lascia [keys] a [to]. Mentre finisce di scrivere non le apre nessun altro, e chi le aspettava non può smettere a metà: quello che c'era si perderebbe. */
    suspend fun handed(h: Holder, keys: Set<String>, to: String?): Any? = withContext(NonCancellable) { opening(keys, to) { h.release(to) } }

    companion object {
        const val ANSWER = 30_000L
    }
}
