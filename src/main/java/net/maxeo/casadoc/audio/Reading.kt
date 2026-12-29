package net.maxeo.casadoc.audio

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.security.MessageDigest

// Il punto a cui si è in un testo che si ascolta, il segnalibro e il timer: senza Android, così si provano sul PC.

/** Un carattere di un paragrafo. */
data class Place(val paragraph: Int, val offset: Int = 0) : Comparable<Place> {
    override fun compareTo(other: Place) = compareValuesBy(this, other, { it.paragraph }, { it.offset })
}

/** Un testo da ascoltare e il punto [place] a cui si è. I tempi sono stimati dai caratteri: quelli veri li sa solo la voce, dopo. */
class Reading(val paragraphs: List<Paragraph>, start: Place? = null) {
    private val sentences = paragraphs.flatMapIndexed { i, p -> p.sentences.map { Place(i, it) } }
    private val before = paragraphs.runningFold(0) { sum, p -> if (p.silent) sum else sum + p.text.length }

    /** Non c'è niente da dire. */
    val isEmpty get() = sentences.isEmpty()

    var place = start?.takeIf { it.paragraph in paragraphs.indices && !paragraphs[it.paragraph].silent && it.offset in 0..paragraphs[it.paragraph].text.length }
        ?: sentences.firstOrNull() ?: Place(0)
        private set
    val page get() = paragraphs.getOrNull(place.paragraph)?.page ?: 0
    val duration = before.last() / PER_SECOND
    val seconds get() = (before[place.paragraph] + place.offset) / PER_SECOND

    fun moveTo(to: Place) {
        place = to
    }

    /** All'inizio della frase in cui si è: da metà non si capirebbe. */
    fun toSentence() = sentence(0)

    fun sentence(by: Int) {
        if (!isEmpty) place = sentences[(at(place) + by).coerceIn(sentences.indices)]
    }

    /** All'inizio della pagina dopo o di quella prima, fra quelle che hanno del testo; se non c'è, della stessa. */
    fun page(by: Int) {
        val pages = sentences.map { paragraphs[it.paragraph].page }
        val wanted = if (by > 0) pages.firstOrNull { it > page } else pages.lastOrNull { it < page } ?: page
        if (wanted != null) toPage(wanted)
    }

    /** Se andando di [by] pagine non se ne trova un'altra che abbia del testo. */
    fun isLast(by: Int) = sentences.none { s -> paragraphs[s.paragraph].page.let { if (by > 0) it > page else it < page } }

    /** Alla prima frase da [page] in poi. */
    fun toPage(page: Int) {
        sentences.firstOrNull { paragraphs[it.paragraph].page >= page }?.let { place = it }
    }

    fun seek(seconds: Double) {
        if (isEmpty) return
        val wanted = (seconds * PER_SECOND).toInt().coerceIn(0, before.last())
        val i = paragraphs.indices.last { !paragraphs[it].silent && before[it] <= wanted }
        place = Place(i, wanted - before[i])
        toSentence()
    }

    /** Avanti o indietro di [seconds], fino all'inizio di una frase. */
    fun skip(seconds: Double) {
        val was = place
        seek(this.seconds + seconds)
        if (seconds > 0 && place <= was) {
            place = was
            sentence(1)
        }
    }

    /** Il paragrafo da leggere dopo [paragraph]; null se è l'ultimo. */
    fun after(paragraph: Int): Int? = (paragraph + 1..paragraphs.lastIndex).firstOrNull { !paragraphs[it].silent }

    // l'ultima frase già cominciata
    private fun at(place: Place) = sentences.binarySearch(place).let { if (it >= 0) it else -it - 2 }.coerceAtLeast(0)

    private companion object {
        /** I caratteri che una voce legge in un secondo a velocità normale. */
        const val PER_SECOND = 14.5
    }
}

/** Un punto da cui riprendere: [place] nella sezione [section] del testo. */
data class Mark(val place: Place, val section: Int = 0)

/** Dove si era arrivati nei testi ascoltati, in [file] perché valga anche la volta dopo. Il testo si riconosce dal suo contenuto: né nomi né percorsi. Da qualunque thread. */
class Bookmarks(private val file: File) {
    private val places by lazy {
        val saved = object : LinkedHashMap<String, Mark>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, Mark>) = size > MAX
        }
        val lines = try {
            file.readLines()
        } catch (e: IOException) {
            emptyList()
        }
        for (line in lines) parse(line)?.let { (key, mark) -> saved[key] = mark }
        saved
    }

    private fun parse(line: String): Pair<String, Mark>? {
        // la sezione c'è solo se non è la prima
        val parts = line.split(' ').takeIf { it.size in 3..4 } ?: return null
        val (paragraph, offset, section) = (parts.drop(1) + "0").map { it.toIntOrNull() ?: -1 }
        return if (paragraph >= 0 && offset >= 0 && section >= 0) parts[0] to Mark(Place(paragraph, offset), section) else null
    }

    private fun line(key: String, m: Mark) = "$key ${m.place.paragraph} ${m.place.offset}${if (m.section > 0) " ${m.section}" else ""}"

    /** Le righe del file, per la copia di sicurezza. */
    @Synchronized fun lines(): List<String> = places.entries.map { (k, m) -> line(k, m) }

    /** Aggiunge quelle di una copia; dove qui ce n'è già una vale la nostra. */
    @Synchronized fun add(lines: List<String>) {
        val new = lines.mapNotNull(::parse).filter { (key, _) -> KEY.matches(key) && key !in places }.takeLast(maxOf(0, MAX - places.size))
        for ((key, mark) in new) places[key] = mark
        save()
    }

    @Synchronized operator fun get(key: String): Mark? = places[key]

    /** Il segnalibro [from] da qui in poi si chiama [to]; se c'è già, vale quello. */
    @Synchronized fun rename(from: String, to: String) {
        val mark = places.remove(from) ?: return
        if (to !in places) places[to] = mark
        save()
    }

    /** Con null si ricomincerà da capo. */
    @Synchronized operator fun set(key: String, mark: Mark?) {
        if (mark == null) places.remove(key) else places[key] = mark
        save()
    }

    private fun save() {
        val next = File(file.path + ".new")
        try {
            next.writeText(lines().joinToString("") { "$it\n" })
            next.renameTo(file)
        } catch (e: IOException) {
            // memoria piena: la prossima volta si riparte da un punto più vecchio
        }
    }

    companion object {
        private const val MAX = 300
        // l'impronta di un testo, o quella di un file
        private val KEY = Regex("[0-9a-f]{32}([0-9a-f]{32})?")

        fun key(paragraphs: List<Paragraph>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (p in paragraphs) digest.update((p.text + "\n").toByteArray())
            return digest.digest().take(16).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Quando smettere da soli, uguale per musica, lettura e libri; [END] è la fine della pagina, del capitolo o dell'audio che si ascolta. */
enum class Sleep(val minutes: Int = 0) { OFF, FIVE(5), QUARTER(15), HALF(30), THREE_QUARTERS(45), HOUR(60), HOUR_AND_HALF(90), END }

/** Il timer di spegnimento; [now] sono i millisecondi di un orologio che va solo avanti. */
class SleepTimer(private val now: () -> Long) {
    var choice = Sleep.OFF
        private set
    private var until = 0L

    fun set(choice: Sleep) {
        this.choice = choice
        until = now() + choice.minutes * 60_000L
    }

    /** Quanto manca, in millisecondi; null se non si aspetta un'ora precisa. */
    val left: Long? get() = if (choice.minutes == 0) null else (until - now()).coerceAtLeast(0)

    /** Finita la pagina [page] non si passa a [next]. */
    fun stops(page: Int, next: Int) = choice == Sleep.END && next != page

    /** Come si dice mentre si ascolta una pagina, un capitolo…; null se è spento. */
    fun label(unit: SpokenUnit = SpokenUnit.PAGE): UiText? = left?.let { UiText(R.string.audio_stops_in, (it + 59_999) / 60_000) } ?: if (choice == Sleep.END) UiText(unit.stops) else null
}
