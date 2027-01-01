package net.maxeo.casadoc.webedit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.soundedit.SoundStream
import net.maxeo.casadoc.web.Guest
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicReference

/** Una sessione che non c'è più: [text] dice perché. */
class SeatGone(override val text: UiText) : Exception(), ShownProblem

/**
 * Una foto o un montaggio aperti in un browser. Dal thread principale, salvo dove è detto. Quello che fa il telefono resta fuori: qui un comando arriva da
 * [EditSite], quello che si vede parte da [channel], e se il browser sparisce la sessione si chiude da sé tenendo tutto.
 */
abstract class Seat(val id: String, val guest: Guest, protected val scope: CoroutineScope, clock: () -> Long) : Holder {
    val channel = Channel(clock)
    override val browser get() = guest.name

    /** L'ultima volta che il browser ha chiesto qualcosa. */
    @Volatile var touched = 0L

    /** La pagina ha detto che se ne va: se è solo ricaricata, torna subito. */
    @Volatile var leaving = false

    /** Il browser ne ha avuto il nome, e l'ha usato. */
    @Volatile var met = false

    /** Il video da cui è nato il montaggio; null se c'era già. */
    var from: File? = null

    /** Perché non c'è più; null finché c'è. Da qualunque thread. */
    @Volatile var gone: UiText? = null
        protected set

    /** I nomi di quello che si modifica (vedi [Editors]). */
    abstract val keys: Set<String>
    override fun holds(keys: Set<String>) = gone == null && this.keys.any { it in keys }

    /** I file da cui viene: se entrano in Cassaforte la sessione finisce. */
    @Volatile var origins: List<File> = emptyList()

    /** I file che adesso le servono, passi da annullare compresi. Da qualunque thread, e può leggere la libreria. */
    override val using: Collection<File> get() = emptyList()

    /** Uno di [using] non c'è più, o non si vede più dal browser. Bloccante. */
    open fun lost() = false

    /** Usa uno di [files], o qualcosa che ci sta dentro. */
    fun uses(files: Collection<File>) = (origins + using).any { o -> files.any { it.startsWith(o) || o.startsWith(it) } }

    var revision = 0L
        private set

    // tanti cambiamenti di fila sono uno solo
    private var telling = false
    protected fun moved() {
        if (telling || gone != null) return
        telling = true
        scope.launch {
            yield()
            telling = false
            if (gone != null) return@launch
            revision++
            channel.tell(JsonObject("revision" to JsonNumber(revision)))
            redraw()
        }
    }

    /** Quello che si vede è cambiato: se qualcuno guarda parte un'immagine nuova. */
    abstract fun redraw()

    private val unsaid = ArrayList<UiText>()
    private var busy = 0

    /** Dice [text] a chi sta al browser: subito, o con la prossima risposta. */
    fun say(text: UiText) {
        if (channel.listening) channel.tell(JsonObject("said" to JsonText(text.toString()))) else unsaid += text
    }

    /** Un lavoro che può non riuscire: chi chiama aspetta quello che dà, e l'errore lo si dice. */
    fun task(block: suspend () -> Unit): Job {
        busy++
        return scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is ShownProblem) AppLog.error("CasadocWeb", LogEvent.FILE_IO, e)
                say((e as? ShownProblem)?.text ?: UiText(R.string.library_read_write_failed))
            } finally {
                busy--
                moved()
            }
        }
    }

    /** Quello che c'è adesso, da mettere in JSON su un altro thread. */
    protected abstract fun shot(): () -> Map<String, JsonValue?>

    /** Lo stato intero: quello che dà si chiama su un altro thread, perché può leggere dei file. */
    fun state(): () -> JsonObject {
        val first = linkedMapOf<String, JsonValue?>("id" to JsonText(id), "revision" to JsonNumber(revision), "busy" to JsonNumber(busy.toLong()),
            "said" to JsonArray(unsaid.map { JsonText(it.toString()) }).takeIf { unsaid.isNotEmpty() })
        unsaid.clear()
        val rest = shot()
        return { JsonObject(*(first + rest()).map { it.key to it.value }.toTypedArray()) }
    }

    /** Fa i comandi [orders]; se uno non si può lancia, e quelli di prima restano. Torna a lavoro finito. */
    abstract suspend fun act(orders: List<JsonValue>, live: Boolean)

    /** `undo`, `redo`, `settle` o `cancel`; falso se è altro. */
    abstract fun step(way: String): Boolean

    /** Che cosa si guarda; falso se non si capisce. */
    abstract fun view(what: JsonObject): Boolean

    /** Un'immagine piccola di [layer]; null se non c'è. Da un altro thread, come quelle che seguono. */
    open fun picture(layer: String): ByteArray? = null

    /** La selezione nella zona [box], in grigio; null se non c'è. */
    open fun selection(box: Box?, side: Int): ByteArray? = null

    /** Il livello e il colore nel punto [at]. */
    open fun point(at: Spot): JsonObject? = null

    /** Quanti punti ci sono per ogni valore sotto il livello [layer]; null se non c'è. */
    open fun bars(layer: String): JsonObject? = null

    /** La prova del filtro, o con [effects] dell'effetto, [name]; senza nome com'è senza. */
    open fun sample(effects: Boolean, name: String?): ByteArray? = null

    /** Un fotogramma del file [file] di un montaggio, col suo codice, all'istante [at] di quel file, per il pezzo [piece] o per tutti; null se non c'è, o se non si sa che cosa coprire. */
    open fun frame(file: String, at: Long, side: Int, piece: String?): ByteArray? = null

    /** L'istante [at] di un montaggio in pezzi, da comporre nel browser: messaggi come quelli del canale, prima le notizie e poi un'immagine per volta. Null se non si può. */
    open fun pieces(at: Long, side: Int): ByteArray? = null

    /** L'audio che si taglia com'era al numero [number], da ascoltare; null se non c'è più. */
    open fun hear(number: Long): SoundStream? = null

    /** I picchi dell'onda del file [file] di un audio, [net.maxeo.casadoc.soundedit.SoundMap.PEAKS] al secondo; null se ancora non si è letto. */
    open fun wave(file: String): ByteArray? = null

    /** Le pause di un audio, o del suo pezzo [piece], più piane di [floor] decibel e lunghe almeno [least]. */
    open fun pauses(piece: String?, floor: Float, least: Long): JsonObject? = null

    /** In che cosa si può esportare, e quanto pesa; null se non è un montaggio. */
    open fun formats(light: Boolean, compact: Boolean): JsonObject? = null

    /** Il salvataggio in corso, o l'ultimo. */
    val saving = AtomicReference<Saving?>()

    /** Un file scritto: il nome, e come lo chiama il browser se lo può raggiungere. */
    class Saved(val name: String, val at: String?)

    /** Salva come dice [how]; se non si salva da qui è null. */
    open fun save(how: JsonObject, progress: Progress): Saved? = null

    /** Quello che si vede mentre va, dall'istante [at], al posto di quello di prima; null se non è un montaggio. */
    open fun film(at: Long): Film? = null

    /** Chi guarda è arrivato a [at]. */
    open fun reached(at: Long) {}

    // le ultime richieste fatte, per nome
    private val made = LinkedHashMap<String, CompletableFuture<Unit>>()

    /**
     * Fa [block], ma una volta sola per [code]: se la risposta si è persa il browser rimanda la stessa richiesta, e qui si aspetta la prima e si risponde com'era
     * andata. Da un altro thread.
     */
    fun once(code: String?, block: () -> Unit) {
        if (code == null) return block()
        val mine = CompletableFuture<Unit>()
        val first = synchronized(made) {
            made[code] ?: null.also {
                made[code] = mine
                if (made.size > KEPT) made.keys.remove(made.keys.first())
            }
        }
        if (first != null) try {
            first.get()
            return
        } catch (e: ExecutionException) {
            throw e.cause!!
        }
        try {
            block()
            mine.complete(Unit)
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        }
    }

    // ---------------------------------------------------------------- chi vuole continuare

    private var asking: Pair<String, CompletableDeferred<Boolean>>? = null
    private var asked = 0

    override suspend fun asked(by: String): Boolean {
        // uno che non ascolta non può rispondere: chi se n'è andato non trattiene niente
        if (!channel.listening) return true
        if (asking != null) return false
        val answer = CompletableDeferred<Boolean>()
        val n = "${++asked}"
        asking = n to answer
        try {
            channel.tell(JsonObject("asks" to JsonText(n), "name" to JsonText(by)))
            return answer.await()
        } finally {
            asking = null
        }
    }

    fun answer(n: String, give: Boolean) {
        asking?.takeIf { it.first == n }?.second?.complete(give)
    }

    /** Il lavoro passa a [to]: qui non resta niente. */
    protected fun handed(to: String?) {
        passed = true
        finish(if (to == null) UiText(R.string.edit_now_phone) else UiText(R.string.edit_now_browser, to), JsonObject("taken" to JsonText(if (to == null) "phone" else "browser"), "name" to to?.let(::JsonText)))
    }

    /** Quello che si modificava ce l'ha un altro: chiudendo non si tocca. */
    protected var passed = false
        private set

    protected fun finish(why: UiText, last: JsonObject = JsonObject("closed" to JsonBool(true))) {
        if (gone == null) gone = why
        channel.end(last)
    }

    /** La sessione finisce; con [keep] quello che si è fatto resta, e si riprende. Torna quando è sul disco. */
    abstract suspend fun close(keep: Boolean)

    /** Un suo file è entrato in Cassaforte, e allora della bozza non resta niente, o con [keep] se n'è solo andato. */
    @Volatile protected var dropped = false
        private set

    /** Un suo file non c'è più: da subito non esce più niente. Da qualunque thread. */
    fun forget(keep: Boolean = false) {
        if (!keep) dropped = true
        gone = UiText(R.string.common_file_gone)
        channel.end(JsonObject("closed" to JsonBool(true)))
    }

    private companion object {
        const val KEPT = 32
    }
}
