package net.maxeo.casadoc.widget

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.Library

/** Chi suonava: le registrazioni dei documenti, i file audio, la voce che legge. */
enum class ListeningSource { RECORDING, FILE, SPEECH }

/** L'ultima cosa ascoltata, e a che punto; [path] è il suo file, se si sa. */
data class Listened(val source: ListeningSource, val key: String, val title: String, val subtitle: String, val path: String?, val seconds: Double, val duration: Double) {
    fun encoded(): String = Json.compact(JsonObject("source" to JsonText(source.name), "key" to JsonText(key), "title" to JsonText(title), "subtitle" to JsonText(subtitle),
        "path" to path?.let(::JsonText), "seconds" to JsonNumber(seconds), "duration" to JsonNumber(duration)))

    companion object {
        fun decode(text: String?): Listened? = try {
            (Json.parse(text!!) as JsonObject).let { o ->
                Listened(ListeningSource.valueOf(o["source"].text!!), o["key"].text!!, o["title"].text!!, o["subtitle"].text!!, o["path"].text,
                    (o["seconds"] as JsonNumber).raw.toDouble(), (o["duration"] as JsonNumber).raw.toDouble())
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Un lettore com'è adesso. */
data class ListeningNow(val key: String?, val title: String, val subtitle: String, val playing: Boolean, val duration: Double, val speed: Float)

/**
 * Ricorda che cosa si ascoltava, anche dopo che il lettore si è chiuso con la sua schermata o l'app è stata tolta dalla memoria. Tutto
 * sul thread principale.
 */
class ListeningMemory(private val scope: CoroutineScope, private val load: () -> String?, private val save: (String?) -> Unit, private val clock: () -> Long = SystemClock::elapsedRealtime, private val changed: () -> Unit) {
    @Volatile var last: Listened? = Listened.decode(load())
        private set

    @Volatile var playing = false
        private set
    private val loaded = HashMap<ListeningSource, String?>()
    private val positions = HashMap<ListeningSource, () -> Double>()

    /** Il lettore ha ancora quello che si ascoltava: basta farlo ripartire. */
    val ready: Boolean get() = last?.let { synchronized(loaded) { loaded[it.source] } == it.key } == true

    private var ticking: Job? = null

    // quello che è entrato in cassaforte: chi lo sta ancora suonando non lo fa ricordare di nuovo
    private val gone = HashSet<String>()
    private var sampled = 0.0
    private var at = 0L

    fun follow(source: ListeningSource, states: Flow<ListeningNow>, position: () -> Double, path: (String) -> String?) = scope.launch {
        positions[source] = position
        states.distinctUntilChanged().collect { s ->
            val before = Triple(last?.key, playing, ready)
            val title = last?.title
            synchronized(loaded) { loaded[source] = s.key }
            if (s.playing && s.key != null && path(s.key)?.let(Library::ownerIn) !in gone) {
                fun sample() {
                    sampled = position()
                    at = clock()
                    last = Listened(source, s.key, s.title, s.subtitle, path(s.key), sampled, s.duration)
                }
                sample()
                playing = true
                ticking?.cancel()
                ticking = scope.launch {
                    // anche se l'app cade si riparte da lì vicino
                    while (true) {
                        last?.let { save(it.encoded()) }
                        delay(10_000)
                        sample()
                    }
                }
            } else if (playing && last?.source == source) {
                ticking?.cancel()
                playing = false
                val old = last!!
                // il lettore può essere già vuoto: si conta il tempo passato dall'ultima volta che lo si è guardato
                val now = if (s.key == old.key) position() else sampled + (clock() - at) / 1000.0 * s.speed
                last = old.at(now).copy(duration = if (s.key == old.key && s.duration > 0) s.duration else old.duration).also { save(it.encoded()) }
            }
            if (before != Triple(last?.key, playing, ready) || title != last?.title) changed()
        }
    }

    /** Quei file entrano in cassaforte: se l'ultima cosa ascoltata è fra loro non se ne ricorda più niente, nemmeno alla prossima volta che si salva. */
    fun forget(paths: Set<String>) {
        val path = last?.path?.takeIf { Library.sameOwner(it, paths) } ?: return
        gone += Library.ownerIn(path)
        ticking?.cancel()
        playing = false
        last = null
        save(null)
        changed()
    }

    /** Da fermi ci si è spostati: il lettore non cambia stato, e da solo non lo direbbe. */
    fun moved() {
        val old = last ?: return
        if (playing || !ready) return
        val now = positions[old.source]?.invoke() ?: return
        val moved = old.at(now)
        if (moved.seconds.toInt() == old.seconds.toInt()) return
        last = moved
        save(moved.encoded())
        changed()
    }

    // finito: si ricomincia da capo
    private fun Listened.at(now: Double) = copy(seconds = if (duration > 0 && now > duration - 1) 0.0 else now)
}
