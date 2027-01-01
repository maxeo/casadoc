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
import net.maxeo.casadoc.web.Guest
import java.io.File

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

    /** Perché non c'è più; null finché c'è. Da qualunque thread. */
    @Volatile var gone: UiText? = null
        protected set

    /** I nomi di quello che si modifica (vedi [Editors]). */
    abstract val keys: Set<String>
    override fun holds(keys: Set<String>) = gone == null && this.keys.any { it in keys }

    /** I file da cui viene: se entrano in Cassaforte la sessione finisce. */
    @Volatile var origins: List<File> = emptyList()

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

    /** Un'immagine piccola di [layer]; null se non c'è. Da un altro thread. */
    open fun picture(layer: String): ByteArray? = null

    /** Salva come dice [how], e dà il nome del file. Da un altro thread; se non si salva da qui è null. */
    open fun save(how: JsonObject, progress: Progress): String? = null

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

    /** Un originale è entrato in Cassaforte: da subito non esce più niente. Da qualunque thread. */
    fun forget() {
        gone = UiText(R.string.common_file_gone)
        channel.end(JsonObject("closed" to JsonBool(true)))
    }
}
