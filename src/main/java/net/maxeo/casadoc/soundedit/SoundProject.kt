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

/** Un tratto di [file], da [start] a [end], com'è regolato. [total] è quanto dura il file. I tempi sono in microsecondi. */
data class SoundPiece(
    val id: String, val file: File, val start: Long, val end: Long, val total: Long,
    /** In decibel. */
    val gain: Float = 0f,
    val clean: Boolean = false, val voice: Boolean = false,
    val fadeIn: Long = 0, val fadeOut: Long = 0,
) {
    val length get() = end - start

    /** Le sfumature che ci stanno davvero. */
    val fades get() = Fades.fit(length, fadeIn, fadeOut)
}

/** Un audio che si sta tagliando: i suoi pezzi, uno dopo l'altro. */
data class SoundProject(val pieces: List<SoundPiece>) {
    val length get() = pieces.sumOf { it.length }
    val files get() = pieces.mapTo(LinkedHashSet()) { it.file }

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

    fun newId() = UUID.randomUUID().toString()

    fun whole(file: File, length: Long) = SoundPiece(newId(), file, 0, length, length)

    /** Divide il pezzo sotto [at]; troppo vicino a un bordo non fa niente. */
    fun split(p: SoundProject, at: Long): SoundProject {
        val i = p.at(at)
        val piece = p.pieces.getOrNull(i) ?: return p
        val cut = piece.start + at - p.starts[i]
        if (cut - piece.start < SHORTEST || piece.end - cut < SHORTEST) return p
        return replace(p, i, listOf(piece.copy(end = cut, fadeOut = 0), piece.copy(id = newId(), start = cut, fadeIn = 0)))
    }

    /** I pezzi fra [from] e [to], coi nomi nuovi. */
    fun span(p: SoundProject, from: Long, to: Long): List<SoundPiece> = inside(p, from, to).map { it.copy(id = newId()) }

    // un pezzo tagliato perde la sfumatura dalla parte del taglio
    private fun inside(p: SoundProject, from: Long, to: Long) = p.pieces.mapIndexedNotNull { i, x ->
        val a = maxOf(from, p.starts[i])
        val b = minOf(to, p.starts[i + 1])
        if (b - a < minOf(SHORTEST, x.length)) return@mapIndexedNotNull null
        val start = x.start + a - p.starts[i]
        val end = x.start + b - p.starts[i]
        x.copy(start = start, end = end, fadeIn = if (start == x.start) x.fadeIn else 0, fadeOut = if (end == x.end) x.fadeOut else 0)
    }

    /** Resta solo quello che sta fra [from] e [to]. */
    fun keep(p: SoundProject, from: Long, to: Long) = inside(p, from, to).let { if (it.isEmpty()) p else SoundProject(it) }

    /** Toglie quello che sta fra [from] e [to]; tutto non si può. */
    fun cut(p: SoundProject, from: Long, to: Long): SoundProject {
        if (to <= from) return p
        val head = inside(p, 0, from)
        val names = head.mapTo(HashSet()) { it.id }
        val rest = head + inside(p, to, p.length).map { if (it.id in names) it.copy(id = newId()) else it }
        return if (rest.isEmpty()) p else SoundProject(rest)
    }

    /** Mette [pieces] a [at], dividendo il pezzo che c'è sotto. */
    fun insert(p: SoundProject, at: Long, pieces: List<SoundPiece>): SoundProject {
        if (pieces.isEmpty() || p.pieces.size + pieces.size > MOST) return p
        val s = split(p, at)
        // vicino a un bordo si va su quello
        val i = s.starts.withIndex().minBy { (_, x) -> kotlin.math.abs(x - at) }.index
        return SoundProject(s.pieces.take(i) + pieces.map { it.copy(id = newId()) } + s.pieces.drop(i))
    }

    fun remove(p: SoundProject, ids: Collection<String>) = p.pieces.filter { it.id !in ids }.let { if (it.isEmpty()) p else SoundProject(it) }

    /** Il pezzo [id] diventa il numero [to], contando da zero. */
    fun move(p: SoundProject, id: String, to: Int): SoundProject {
        val x = p.find(id) ?: return p
        val rest = p.pieces - x
        return to.coerceIn(0, rest.size).let { SoundProject(rest.take(it) + x + rest.drop(it)) }
    }

    /** I bordi del pezzo [id] nel suo file; quello che non c'è resta. */
    fun trim(p: SoundProject, id: String, start: Long?, end: Long?): SoundProject {
        val i = p.pieces.indexOfFirst { it.id == id }
        if (i < 0) return p
        val x = p.pieces[i]
        val least = minOf(SHORTEST, x.length)
        val a = (start ?: x.start).coerceIn(0, x.end - least)
        val b = (end ?: x.end).coerceIn(a + least, maxOf(x.total, a + least))
        return replace(p, i, listOf(x.copy(start = a, end = b)))
    }

    fun change(p: SoundProject, id: String, make: (SoundPiece) -> SoundPiece) = SoundProject(p.pieces.map { if (it.id == id) make(it) else it })

    /** [file] dura davvero [total]: chi arrivava in fondo ci arriva ancora, chi andava oltre si ferma lì. */
    fun measured(p: SoundProject, file: File, total: Long): SoundProject {
        if (p.pieces.none { it.file == file && it.total != total }) return p
        val made = p.pieces.mapNotNull { x ->
            if (x.file != file) return@mapNotNull x
            val end = if (x.end >= x.total) total else minOf(x.end, total)
            x.copy(end = end, total = total).takeIf { it.start < end }
        }
        return if (made.isEmpty()) p else SoundProject(made)
    }

    private fun replace(p: SoundProject, index: Int, by: List<SoundPiece>) =
        if (p.pieces.size + by.size - 1 > MOST) p else SoundProject(p.pieces.take(index) + by + p.pieces.drop(index + 1))
}

/** Un [SoundProject] in JSON: nelle bozze coi percorsi, verso il browser coi codici di [name]. */
internal object SoundJson {
    fun write(p: SoundProject, name: (File) -> String = File::getPath) = JsonObject("pieces" to JsonArray(p.pieces.map { x ->
        JsonObject("id" to JsonText(x.id), "file" to JsonText(name(x.file)), "start" to JsonNumber(x.start), "end" to JsonNumber(x.end), "total" to JsonNumber(x.total), "gain" to JsonNumber(x.gain.toString()),
            "clean" to JsonBool(x.clean), "voice" to JsonBool(x.voice), "in" to JsonNumber(x.fadeIn), "out" to JsonNumber(x.fadeOut))
    }))

    /** Lancia se non torna. */
    fun read(v: JsonValue?): SoundProject {
        val all = ((v as JsonObject)["pieces"] as JsonArray).items.map { o ->
            o as JsonObject
            fun whole(name: String) = (o[name] as JsonNumber).raw.toLong()
            fun yes(name: String) = (o[name] as? JsonBool)?.value == true
            SoundPiece(o["id"].text!!, File(o["file"].text!!), whole("start"), whole("end"), whole("total"), (o["gain"] as JsonNumber).raw.toFloat(), yes("clean"), yes("voice"), whole("in"), whole("out")).also { require(it.start in 0 until it.end) }
        }
        require(all.isNotEmpty())
        return SoundProject(all)
    }
}
