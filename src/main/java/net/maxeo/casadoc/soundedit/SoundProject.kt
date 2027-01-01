package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.Fades
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

/** Un tratto di [file], da [start] a [end], com'è regolato. [total] è quanto dura il file. I tempi sono in microsecondi. */
data class SoundPiece(
    val id: String, val file: File, val start: Long, val end: Long, val total: Long,
    /** In decibel. */
    val gain: Float = 0f,
    val clean: Boolean = false, val voice: Boolean = false,
    val fadeIn: Long = 0, val fadeOut: Long = 0,
    /** Quante volte più svelto; l'altezza della voce resta quella. */
    val speed: Float = 1f,
    /** Bassi, medi e alti, in decibel. */
    val bass: Float = 0f, val mid: Float = 0f, val treble: Float = 0f,
    /** Il volume si porta tutto allo stesso livello. */
    val level: Boolean = false,
) {
    /** Quanto dura nell'audio che si sta facendo. */
    val length get() = if (speed == 1f) end - start else ((end - start) / speed.toDouble()).roundToLong()

    /** Un silenzio messo da chi modifica: non viene da nessun file. */
    val quiet get() = file == SILENCE

    /** Quanto file passa in [time], una durata dell'audio che si sta facendo. */
    fun source(time: Long) = if (speed == 1f) time else (time * speed.toDouble()).roundToLong()

    /** Quanto dura qui un tratto lungo [time] del file. */
    fun heard(time: Long) = if (speed == 1f) time else (time / speed.toDouble()).roundToLong()

    /** Regolato come [o]: cambia solo che cosa si sente. */
    fun like(o: SoundPiece) = copy(id = o.id, start = o.start, end = o.end, total = o.total, fadeIn = o.fadeIn, fadeOut = o.fadeOut) == o

    /** Le sfumature che ci stanno davvero. */
    val fades get() = Fades.fit(length, fadeIn, fadeOut)

    companion object {
        /** Al posto di un file, per i silenzi. */
        val SILENCE = File("silence")
    }
}

/**
 * Quello che si sente sotto a tutto il resto: [file], che dura [total], comincia a [at] saltandone i primi [skip], e finisce dove finisce l'audio. I tempi sono in
 * microsecondi.
 */
data class SoundBed(
    val file: File, val total: Long, val at: Long = 0, val skip: Long = 0,
    /** In decibel. */
    val gain: Float = -10f,
    val fadeIn: Long = 0, val fadeOut: Long = 0,
    /** Finito, ricomincia da capo finché c'è audio. */
    val repeat: Boolean = false,
    /** Si abbassa quando qualcuno parla. */
    val duck: Boolean = true,
) {
    /** Lo stesso suono fatto di pezzi, per un audio lungo [length]; null se comincia quando è già finito. */
    fun track(length: Long): SoundProject? {
        if (at >= length) return null
        val pieces = ArrayList<SoundPiece>()
        if (at > 0) pieces += SoundEdits.quiet(at)
        var (left, from) = length - at to skip
        do {
            val long = minOf(left, total - from)
            pieces += SoundPiece("${pieces.size}", file, from, from + long, total, gain)
            left -= long
            from = 0
        } while (repeat && left > 0)
        val first = if (at > 0) 1 else 0
        pieces[first] = pieces[first].copy(fadeIn = fadeIn)
        pieces += pieces.removeAt(pieces.lastIndex).copy(fadeOut = fadeOut)
        if (left > 0) pieces += SoundEdits.quiet(left)
        return SoundProject(pieces)
    }
}

/** Un audio che si sta tagliando: i suoi pezzi, uno dopo l'altro, e quello che ci sta sotto. */
data class SoundProject(val pieces: List<SoundPiece>, val bed: SoundBed? = null) {
    val length get() = pieces.sumOf { it.length }
    val files get() = pieces.filterNot { it.quiet }.mapTo(LinkedHashSet()) { it.file }.also { all -> bed?.let { all += it.file } }

    /** Quelli che vanno letti tutti prima di sentire il suono com'è davvero. */
    val studied get() = pieces.filter { !it.quiet && (it.level || it.speed != 1f || bed?.duck == true) }.mapTo(HashSet()) { it.file }

    /** Dove comincia ogni pezzo, e in fondo dove finisce tutto. */
    val starts: List<Long> by lazy { pieces.runningFold(0L) { at, p -> at + p.length } }

    /** Il pezzo che si sente a [at]; in fondo vale l'ultimo. */
    fun at(at: Long): Int = starts.drop(1).indexOfFirst { at < it }.let { if (it < 0) pieces.lastIndex else it }

    fun find(id: String) = pieces.find { it.id == id }
}

/** I passi fatti e quelli da rifare. */
data class SoundHistory(val now: SoundProject, val past: List<SoundProject> = emptyList(), val future: List<SoundProject> = emptyList()) {
    fun add(next: SoundProject) = if (next == now) this else SoundHistory(next, (past + now).takeLast(LIMIT))
    fun undo() = if (past.isEmpty()) this else SoundHistory(past.last(), past.dropLast(1), listOf(now) + future)
    fun redo() = if (future.isEmpty()) this else SoundHistory(future.first(), past + now, future.drop(1))
    fun map(change: (SoundProject) -> SoundProject) = SoundHistory(change(now), past.map(change), future.map(change))

    private companion object {
        const val LIMIT = 200
    }
}

/** I cambiamenti di un [SoundProject]. Quello che non si può fare lo lascia com'è. */
object SoundEdits {
    /** Un pezzo più corto non si prende più in mano: dividendo non se ne fanno, e gli avanzi di un taglio se ne vanno. */
    const val SHORTEST = 20_000L
    const val MOST = 2000
    val GAIN = -20f..12f
    val SPEED = .5f..2f
    val TONE = -12f..12f

    /** Quanto può durare un silenzio. */
    const val BRIEFEST = 100_000L
    const val LONGEST = 600_000_000L

    fun newId() = UUID.randomUUID().toString()

    fun whole(file: File, length: Long) = SoundPiece(newId(), file, 0, length, length)

    fun quiet(length: Long) = SoundPiece(newId(), SoundPiece.SILENCE, 0, length, LONGEST)

    /** Soli silenzi non sono un audio: piuttosto resta [p]. */
    private fun of(p: SoundProject, pieces: List<SoundPiece>) = if (pieces.all { it.quiet }) p else p.copy(pieces = pieces)

    /** Divide il pezzo sotto [at]; troppo vicino a un bordo non fa niente. */
    fun split(p: SoundProject, at: Long): SoundProject {
        val i = p.at(at)
        val piece = p.pieces.getOrNull(i) ?: return p
        if (at - p.starts[i] < SHORTEST || p.starts[i + 1] - at < SHORTEST) return p
        val cut = piece.start + piece.source(at - p.starts[i])
        return replace(p, i, listOf(piece.copy(end = cut, fadeOut = 0), piece.copy(id = newId(), start = cut, fadeIn = 0)))
    }

    /** I pezzi fra [from] e [to], coi nomi nuovi. */
    fun span(p: SoundProject, from: Long, to: Long): List<SoundPiece> = inside(p, from, to).map { it.copy(id = newId()) }

    // un pezzo tagliato perde la sfumatura dalla parte del taglio
    private fun inside(p: SoundProject, from: Long, to: Long) = p.pieces.mapIndexedNotNull { i, x ->
        val a = maxOf(from, p.starts[i])
        val b = minOf(to, p.starts[i + 1])
        if (b - a < minOf(SHORTEST, x.length)) return@mapIndexedNotNull null
        val start = x.start + x.source(a - p.starts[i])
        val end = if (b == p.starts[i + 1]) x.end else x.start + x.source(b - p.starts[i])
        x.copy(start = start, end = end, fadeIn = if (start == x.start) x.fadeIn else 0, fadeOut = if (end == x.end) x.fadeOut else 0)
    }

    /** Resta solo quello che sta fra [from] e [to]. */
    fun keep(p: SoundProject, from: Long, to: Long) = of(p, inside(p, from, to))

    /** Toglie quello che sta fra [from] e [to]; tutto non si può. */
    fun cut(p: SoundProject, from: Long, to: Long): SoundProject {
        if (to <= from) return p
        val head = inside(p, 0, from)
        val names = head.mapTo(HashSet()) { it.id }
        val rest = head + inside(p, to, p.length).map { if (it.id in names) it.copy(id = newId()) else it }
        return of(p, rest)
    }

    /** Toglie tutti gli [spans], in ordine e senza accavallarsi. */
    fun cutAll(p: SoundProject, spans: List<LongRange>): SoundProject {
        val names = HashSet<String>()
        val edges = listOf(0L) + spans.flatMap { listOf(it.first, it.last) } + p.length
        return of(p, edges.chunked(2).filter { (a, b) -> a < b }.flatMap { (a, b) -> inside(p, a, b) }.map { if (names.add(it.id)) it else it.copy(id = newId()) })
    }

    /** Mette [pieces] a [at], dividendo il pezzo che c'è sotto. */
    fun insert(p: SoundProject, at: Long, pieces: List<SoundPiece>): SoundProject {
        if (pieces.isEmpty() || p.pieces.size + pieces.size > MOST) return p
        val s = split(p, at)
        // vicino a un bordo si va su quello
        val i = s.starts.withIndex().minBy { (_, x) -> kotlin.math.abs(x - at) }.index
        return p.copy(pieces = s.pieces.take(i) + pieces.map { it.copy(id = newId()) } + s.pieces.drop(i))
    }

    fun remove(p: SoundProject, ids: Collection<String>) = of(p, p.pieces.filter { it.id !in ids })

    /** Il pezzo [id] diventa il numero [to], contando da zero. */
    fun move(p: SoundProject, id: String, to: Int): SoundProject {
        val x = p.find(id) ?: return p
        val rest = p.pieces - x
        return to.coerceIn(0, rest.size).let { p.copy(pieces = rest.take(it) + x + rest.drop(it)) }
    }

    /** I bordi del pezzo [id] nel suo file; quello che non c'è resta. */
    fun trim(p: SoundProject, id: String, start: Long?, end: Long?): SoundProject {
        val i = p.pieces.indexOfFirst { it.id == id }
        if (i < 0) return p
        val x = p.pieces[i]
        val least = minOf(x.source(SHORTEST), x.end - x.start)
        val a = (start ?: x.start).coerceIn(0, x.end - least)
        val b = (end ?: x.end).coerceIn(a + least, maxOf(x.total, a + least))
        return replace(p, i, listOf(x.copy(start = a, end = b)))
    }

    /** Cambia il pezzo [id], o con null tutti quelli che vengono da un file. */
    fun change(p: SoundProject, id: String?, make: (SoundPiece) -> SoundPiece) = p.copy(pieces = p.pieces.map { if (if (id == null) !it.quiet else it.id == id) make(it) else it })

    /** Le sfumature del pezzo [id], o con null dell'inizio e della fine di tutto; quella che non si dice resta. */
    fun fades(p: SoundProject, id: String?, fadeIn: Long?, fadeOut: Long?) = p.copy(pieces = p.pieces.mapIndexed { i, x ->
        x.copy(fadeIn = fadeIn?.takeIf { x.id == id || id == null && i == 0 } ?: x.fadeIn, fadeOut = fadeOut?.takeIf { x.id == id || id == null && i == p.pieces.lastIndex } ?: x.fadeOut)
    })

    /** [file] dura davvero [total]: chi arrivava in fondo ci arriva ancora, chi andava oltre si ferma lì. */
    fun measured(p: SoundProject, file: File, total: Long): SoundProject = pieces(p, file, total).let { q ->
        q.bed?.takeIf { it.file == file && it.total != total }?.let { q.copy(bed = it.copy(total = total, skip = minOf(it.skip, maxOf(0, total - SHORTEST)))) } ?: q
    }

    private fun pieces(p: SoundProject, file: File, total: Long): SoundProject {
        if (p.pieces.none { it.file == file && it.total != total }) return p
        val made = p.pieces.mapNotNull { x ->
            if (x.file != file) return@mapNotNull x
            val end = if (x.end >= x.total) total else minOf(x.end, total)
            x.copy(end = end, total = total).takeIf { it.start < end }
        }
        return of(p, made)
    }

    private fun replace(p: SoundProject, index: Int, by: List<SoundPiece>) =
        if (p.pieces.size + by.size - 1 > MOST) p else p.copy(pieces = p.pieces.take(index) + by + p.pieces.drop(index + 1))
}

/** Un [SoundProject] in JSON: nelle bozze coi percorsi, verso il browser coi codici di [name]. */
internal object SoundJson {
    fun write(p: SoundProject, name: (File) -> String = File::getPath) = JsonObject("pieces" to JsonArray(p.pieces.map { x ->
        JsonObject("id" to JsonText(x.id), "file" to JsonText(name(x.file)), "start" to JsonNumber(x.start), "end" to JsonNumber(x.end), "total" to JsonNumber(x.total), "gain" to JsonNumber(x.gain.toString()),
            "clean" to JsonBool(x.clean), "voice" to JsonBool(x.voice), "level" to JsonBool(x.level), "speed" to JsonNumber(x.speed.toString()), "bass" to JsonNumber(x.bass.toString()), "mid" to JsonNumber(x.mid.toString()), "treble" to JsonNumber(x.treble.toString()),
            "quiet" to JsonBool(x.quiet), "in" to JsonNumber(x.fadeIn), "out" to JsonNumber(x.fadeOut))
    }), "bed" to p.bed?.let { b ->
        JsonObject("file" to JsonText(name(b.file)), "total" to JsonNumber(b.total), "at" to JsonNumber(b.at), "skip" to JsonNumber(b.skip), "gain" to JsonNumber(b.gain.toString()), "in" to JsonNumber(b.fadeIn), "out" to JsonNumber(b.fadeOut),
            "repeat" to JsonBool(b.repeat), "duck" to JsonBool(b.duck))
    })

    /** Lancia se non torna. */
    fun read(v: JsonValue?): SoundProject {
        val all = ((v as JsonObject)["pieces"] as JsonArray).items.map { o ->
            o as JsonObject
            fun whole(name: String) = (o[name] as JsonNumber).raw.toLong()
            // le bozze di prima non hanno tutto
            fun number(name: String, usual: Float) = (o[name] as? JsonNumber)?.raw?.toFloat() ?: usual
            fun yes(name: String) = (o[name] as? JsonBool)?.value == true
            SoundPiece(o["id"].text!!, File(o["file"].text!!), whole("start"), whole("end"), whole("total"), (o["gain"] as JsonNumber).raw.toFloat(), yes("clean"), yes("voice"), whole("in"), whole("out"),
                number("speed", 1f), number("bass", 0f), number("mid", 0f), number("treble", 0f), yes("level")).also { require(it.start in 0 until it.end && it.speed in SoundEdits.SPEED) }
        }
        require(all.any { !it.quiet })
        return SoundProject(all, (v["bed"] as? JsonObject)?.let { o ->
            fun whole(name: String) = (o[name] as JsonNumber).raw.toLong()
            SoundBed(File(o["file"].text!!), whole("total"), whole("at"), whole("skip"), (o["gain"] as JsonNumber).raw.toFloat(), whole("in"), whole("out"), (o["repeat"] as JsonBool).value, (o["duck"] as JsonBool).value)
                .also { require(it.at >= 0 && it.skip in 0 until it.total) }
        })
    }
}
