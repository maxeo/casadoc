package net.maxeo.casadoc.books

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Un punto di un libro: il capitolo e quanto ne è passato, da 0 a 1. Lo usano lettura, voce del telefono e audiolibro. Di solito si
 * conta sul testo (le lettere di [Letters]); [byTime] se lo ha dato un audiolibro senza tempi del testo, e allora si conta sul tempo.
 */
data class BookPlace(val chapter: Int, val at: Double = 0.0, val byTime: Boolean = false) {
    /** Lo stesso punto per chi conta sul testo: senza tempi si sa solo il capitolo. */
    fun onText() = if (byTime) BookPlace(chapter) else this
}

/** Un segnalibro, con l'inizio del testo in cui sta per riconoscerlo. */
data class Bookmark(val place: BookPlace, val text: String)

/**
 * L'audiolibro collegato: un `.m4b` coi capitoli, o più file da sentire in quell'ordine. [durations] in secondi, una per file.
 * [chapters] è l'abbinamento scelto a mano, per ogni parte dell'audio il capitolo del libro (-1 nessuno); null se va bene quello automatico.
 */
data class AudioLink(val files: List<String>, val durations: List<Double>, val chapters: List<Int>? = null)

/** Chi legge: l'audiolibro o la voce del telefono. */
enum class Narrator { AUDIO, VOICE }

/** Quello che si ricorda di un libro. [own] se l'ha aggiunto chi legge (un audiolibro scelto a mano): lo scaffale lo mostra anche se non lo trova. */
data class BookRecord(
    val place: BookPlace? = null,
    /** Quanto se n'è letto o ascoltato, da 0 a 1. */
    val progress: Double = 0.0,
    /** Quando lo si è aperto l'ultima volta, in millisecondi; 0 mai. */
    val opened: Long = 0,
    val bookmarks: List<Bookmark> = emptyList(),
    val audio: AudioLink? = null,
    val narrator: Narrator? = null,
    val own: Boolean = false,
    /** Il titolo del capitolo in cui si è, per «Continua»; vuoto se il capitolo non ne ha. */
    val chapterTitle: String = "",
) {
    val finished get() = progress >= FINISHED

    companion object {
        const val FINISHED = 0.995
    }
}

/**
 * Quello che si ricorda dei libri, in [file]: una riga JSON per libro. Un libro si riconosce dall'impronta della sua identità
 * ([keyOf]), non dal nome del file. Si tengono gli ultimi [MAX]. Tutto bloccante e sincronizzato.
 */
class BookStore(private val file: File) {
    private var known: LinkedHashMap<String, BookRecord>? = null

    private fun load(): LinkedHashMap<String, BookRecord> = known ?: LinkedHashMap<String, BookRecord>().also { map ->
        try {
            if (file.isFile) file.forEachLine { row -> parse(row)?.let { (key, record) -> map[key] = record } }
        } catch (e: IOException) {
            // si ricomincia: si perde solo dove si era arrivati
        }
        known = map
    }

    @Synchronized operator fun get(key: String): BookRecord? = load()[key]

    @Synchronized fun all(): Map<String, BookRecord> = LinkedHashMap(load())

    /** Cambia il ricordo di [key] e lo scrive. */
    @Synchronized fun change(key: String, update: (BookRecord) -> BookRecord): BookRecord {
        val map = load()
        val next = update(map.remove(key) ?: BookRecord())
        map[key] = next
        save(map)
        return next
    }

    /** L'audio [from] adesso è [to]: punto e segnalibri lo seguono, e col nome vecchio non resta niente. */
    @Synchronized fun follow(from: File, to: File) {
        val map = load()
        val (old, new) = listOf(from, to).map { Books.audioKey(it.name, to.length()) }
        val own = map[old]
        val linked = map.filterValues { from.path in it.audio?.files.orEmpty() }.keys
        if (own == null && linked.isEmpty()) return
        for (key in linked) map[key] = map.getValue(key).let { r -> r.copy(audio = r.audio!!.copy(files = r.audio.files.map { if (it == from.path) to.path else it })) }
        // se ce n'era già uno con quel nome e quella misura vale l'ultimo aperto
        if (own != null && old != new) map.remove(old)!!.let { r -> if ((map[new]?.opened ?: -1) <= r.opened) map[new] = r }
        save(map)
    }

    @Synchronized fun remove(key: String) {
        val map = load()
        if (map.remove(key) != null) save(map)
    }

    /** Le righe del file, per la copia di sicurezza. */
    @Synchronized fun lines(): List<String> = load().map { (k, r) -> line(k, r) }

    /** Aggiunge quelle di una copia; dove qui ce n'è già una vale la nostra. */
    @Synchronized fun add(lines: List<String>) {
        val map = load()
        val own = LinkedHashMap(map)
        map.clear()
        for (row in lines) parse(row)?.takeIf { (key, _) -> key !in own }?.let { (key, r) -> map[key] = r }
        map.putAll(own)
        save(map)
    }

    private fun save(map: LinkedHashMap<String, BookRecord>) {
        while (map.size > MAX) map.remove(map.keys.first())
        try {
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".part")
            temp.writeText(map.entries.joinToString("") { (k, r) -> line(k, r) + "\n" })
            if (!temp.renameTo(file)) temp.copyTo(file, overwrite = true).also { temp.delete() }
        } catch (e: IOException) {
            // memoria piena: la prossima volta si riparte da un punto più vecchio
        }
    }

    companion object {
        const val MAX = 1000
        private val KEY = Regex("[0-9a-f]{32}")

        /** L'impronta di un'identità di libro o di un audiolibro: né titoli né percorsi finiscono scritti in chiaro. */
        fun keyOf(identity: String): String = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

        fun line(key: String, r: BookRecord): String = Json.compact(JsonObject(
            "k" to JsonText(key),
            "p" to r.place?.let(::place),
            "g" to JsonNumber(r.progress).takeIf { r.progress > 0 },
            "o" to JsonNumber(r.opened).takeIf { r.opened > 0 },
            "b" to JsonArray(r.bookmarks.map { JsonObject("p" to place(it.place), "t" to JsonText(it.text)) }).takeIf { r.bookmarks.isNotEmpty() },
            "a" to r.audio?.let { a ->
                JsonObject("f" to JsonArray(a.files.map(::JsonText)), "d" to JsonArray(a.durations.map(::JsonNumber)), "c" to a.chapters?.let { c -> JsonArray(c.map { JsonNumber(it.toLong()) }) })
            },
            "r" to r.narrator?.let { JsonText(it.name) },
            "w" to JsonBool(true).takeIf { r.own },
            "n" to JsonText(r.chapterTitle).takeIf { r.chapterTitle.isNotEmpty() },
        ))

        private fun place(p: BookPlace) = JsonArray(listOfNotNull(JsonNumber(p.chapter.toLong()), JsonNumber(p.at), JsonBool(true).takeIf { p.byTime }))

        fun parse(row: String): Pair<String, BookRecord>? {
            val o = try {
                Json.parse(row) as? JsonObject
            } catch (e: JsonException) {
                null
            } ?: return null
            val key = o["k"].text?.takeIf(KEY::matches) ?: return null
            return key to BookRecord(
                place = placeOf(o["p"]),
                progress = number(o["g"])?.coerceIn(0.0, 1.0) ?: 0.0,
                opened = number(o["o"])?.toLong()?.coerceAtLeast(0) ?: 0,
                bookmarks = (o["b"] as? JsonArray)?.items.orEmpty().mapNotNull { b -> (b as? JsonObject)?.let { m -> placeOf(m["p"])?.let { Bookmark(it, m["t"].text.orEmpty().take(200)) } } }.take(MAX_BOOKMARKS),
                audio = (o["a"] as? JsonObject)?.let { a ->
                    val files = (a["f"] as? JsonArray)?.items.orEmpty().mapNotNull { it.text }.take(MAX_FILES)
                    val durations = (a["d"] as? JsonArray)?.items.orEmpty().map { number(it)?.coerceAtLeast(0.0) ?: 0.0 }
                    val chapters = (a["c"] as? JsonArray)?.items?.map { number(it)?.toInt()?.coerceAtLeast(-1) ?: -1 }
                    if (files.isEmpty()) null else AudioLink(files, files.indices.map { durations.getOrElse(it) { 0.0 } }, chapters)
                },
                narrator = o["r"].text?.let { n -> Narrator.entries.firstOrNull { it.name == n } },
                own = (o["w"] as? JsonBool)?.value == true,
                chapterTitle = o["n"].text.orEmpty().take(200),
            )
        }

        private fun placeOf(v: JsonValue?): BookPlace? {
            val items = (v as? JsonArray)?.items ?: return null
            val chapter = number(items.getOrNull(0))?.toInt()?.takeIf { it >= 0 } ?: return null
            return BookPlace(chapter, number(items.getOrNull(1))?.coerceIn(0.0, 1.0) ?: 0.0, (items.getOrNull(2) as? JsonBool)?.value == true)
        }

        private fun number(v: JsonValue?): Double? = (v as? JsonNumber)?.let { runCatching { it.double }.getOrNull() }?.takeIf { it.isFinite() }

        private const val MAX_BOOKMARKS = 500
        private const val MAX_FILES = 2000
    }
}

/** I segnalibri di un libro, in ordine di lettura. */
object Bookmarks {
    /** Quelli che stanno nel pezzo di capitolo [chapter] che si vede, da [from] a [to]. */
    fun inView(marks: List<Bookmark>, chapter: Int, from: Double, to: Double) = marks.filter { it.place.chapter == chapter && it.place.at in from..to }

    /** Il segnalibro in alto: toglie quelli che si vedono o, se non ce n'è, ne mette uno in [place]. */
    fun toggle(marks: List<Bookmark>, place: BookPlace, from: Double, to: Double, text: String): List<Bookmark> {
        val shown = inView(marks, place.chapter, from, to)
        val next = if (shown.isNotEmpty()) marks - shown.toSet() else marks + Bookmark(place, text.trim().take(120))
        return next.sortedWith(compareBy({ it.place.chapter }, { it.place.at }))
    }
}
