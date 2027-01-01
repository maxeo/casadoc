package net.maxeo.casadoc.webedit

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Quello che una sessione manda al browser, su un collegamento che resta aperto: immagini e avvisi. Un'immagine nuova prende il posto di quella che non è ancora
 * partita; gli avvisi arrivano tutti. Chi legge è uno solo: uno nuovo prende il posto del vecchio. Da qualunque thread.
 */
class Channel(private val clock: () -> Long) {
    private val lock = ReentrantLock()
    private val moved = lock.newCondition()
    private val news = ArrayDeque<JsonObject>()
    private var picture: Pair<JsonObject, ByteArray>? = null
    private var reader: Any? = null
    private var ended = false

    // quante immagini sono partite, quando l'ultima, e l'ultima che il browser dice di aver mostrato
    private var sent = 0L
    private var sentAt = 0L
    private var seen: Long? = null

    /** C'è qualcuno che legge. */
    val listening get() = lock.withLock { reader != null }

    fun picture(about: JsonObject, bytes: ByteArray) = lock.withLock {
        if (reader == null || ended) return@withLock
        picture = about to bytes
        moved.signalAll()
    }

    fun tell(about: JsonObject) = lock.withLock {
        if (ended) return@withLock
        // se nessuno legge basta sapere che qualcosa è successo: chi arriva rilegge lo stato
        if (news.size >= MOST) news.removeFirst()
        news += about
        moved.signalAll()
    }

    /** Chi legge se n'è andato: lo si sa prima di provare a scrivergli. */
    fun left() = lock.withLock {
        reader = null
        moved.signalAll()
    }

    /** Il browser ha mostrato l'immagine [number]. */
    fun seen(number: Long) = lock.withLock {
        seen = maxOf(seen ?: 0, minOf(number, sent))
        moved.signalAll()
    }

    /** Non si manda altro, se non gli avvisi già scritti e [last]. */
    fun end(last: JsonObject? = null) = lock.withLock {
        if (ended) return@withLock
        last?.let { news += it }
        picture = null
        ended = true
        moved.signalAll()
    }

    // con troppe immagini in viaggio le prossime sarebbero già vecchie; se però il browser tace si riprova
    private val ready get() = picture != null && (seen.let { it == null || sent - it < AHEAD } || clock() - sentAt >= SILENT)

    /** Scrive su [out] finché non finisce, o non arriva un altro lettore, o [alive] dice di no. [started] quando si può già ricevere. */
    fun write(out: OutputStream, alive: () -> Boolean, started: () -> Unit) {
        val me = Any()
        lock.withLock {
            reader = me
            seen = null
            sent = 0
            picture = null
            moved.signalAll()
        }
        try {
            // Firefox dà i primi byte solo quando ce n'è abbastanza da capire che cosa sono
            out.write(message(EMPTY, null, null))
            out.flush()
            started()
            while (true) {
                var next: ByteArray? = null
                var over = false
                lock.withLock {
                    var left = BEAT
                    while (reader === me && !ended && news.isEmpty() && !ready && left > 0 && alive()) {
                        // anche solo per accorgersi di chi è stato scollegato
                        val step = minOf(left, STEP)
                        moved.await(step, java.util.concurrent.TimeUnit.MILLISECONDS)
                        left -= step
                    }
                    if (reader !== me || !alive()) over = true
                    else if (news.isNotEmpty()) next = message(NEWS, news.removeFirst(), null)
                    else if (ended) over = true
                    else if (ready) picture?.let { (about, bytes) ->
                        picture = null
                        sent++
                        sentAt = clock()
                        next = message(PICTURE, JsonObject(linkedMapOf<String, net.maxeo.casadoc.format.JsonValue>("number" to JsonNumber(sent)) + about.fields), bytes)
                    }
                }
                if (over) return
                // senza novità si scrive lo stesso, per accorgersi di chi se n'è andato
                out.write(next ?: message(EMPTY, null, null))
                out.flush()
            }
        } finally {
            lock.withLock { if (reader === me) reader = null }
        }
    }

    companion object {
        const val EMPTY = 0
        const val PICTURE = 1
        /** Il suono di un montaggio. */
        const val SOUND = 2
        const val NEWS = 3
        /** Quante immagini possono essere in viaggio. */
        const val AHEAD = 3
        private const val SILENT = 1_000L
        private const val BEAT = 10_000L
        private const val STEP = 500L
        private const val MOST = 200

        internal fun message(kind: Int, about: JsonObject?, data: ByteArray?): ByteArray {
            val text = about?.let { Json.compact(it).toByteArray() } ?: ByteArray(0)
            val out = ByteArrayOutputStream(9 + text.size + (data?.size ?: 0))
            DataOutputStream(out).run {
                writeByte(kind)
                writeInt(text.size)
                writeInt(data?.size ?: 0)
                write(text)
                data?.let(::write)
            }
            return out.toByteArray()
        }
    }
}
