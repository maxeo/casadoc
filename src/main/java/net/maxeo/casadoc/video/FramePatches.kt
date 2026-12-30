package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.File

/**
 * Un fotogramma ritoccato: [file] è un PNG grande come la ripresa, trasparente dove non si è cambiato niente, e resta fermo sopra i fotogrammi da [start] a [end]. Tutti i
 * tempi sono del file del pezzo. L'immagine è com'è il file, prima di [Pose]: girando il pezzo lo segue.
 *
 * [at] è il fotogramma da cui viene e [seen] quelli degli altri ritocchi che ci si vedevano sopra: dentro ce ne sono dei punti, e servono a [PatchEdits.shown] per non
 * far rivedere quello che una zona nasconde.
 */
data class FramePatch(val id: String, val file: File, val at: Long, val start: Long, val end: Long, val seen: List<Long> = emptyList()) {
    /** Tutti i fotogrammi da cui può venire un suo punto. */
    val sources get() = listOf(at) + seen

    fun later(by: Long) = copy(at = at + by, start = start + by, end = end + by, seen = seen.map { it + by })
}

/** Un ritocco in un fotogramma, da cui si tolgono i punti dentro [holes]. */
data class PatchNow(val file: File, val holes: List<ZoneNow>)

/** I ritocchi dei pezzi, senza Android. Li ha solo una ripresa: una foto si apre intera nell'editor ([PhotoEdits]). */
object PatchEdits {
    /** Quanto dura uno nuovo, nel montaggio. */
    const val LENGTH = 2_000_000L

    /** Quanti per pezzo. */
    const val MOST = 8

    /** Il più corto. */
    const val SHORTEST = 100_000L

    /** I tempi dei fotogrammi, passando dal montaggio, si arrotondano. */
    private const val SLACK = 2_000L

    /** Una ripresa che si può ritoccare, di A o di un'altra traccia; [at] è dove comincia nel montaggio. */
    class Piece(val id: String, val file: File, val span: FileSpan, val at: Long, val pose: Pose, val patches: List<FramePatch>, val zones: List<HiddenZone>) {
        /** L'istante del file che si vede a [position] del montaggio; null se il pezzo lì non c'è. */
        fun time(position: Long) = if (position < at || position >= at + span.length) null else span.fileAt(position - at).coerceIn(span.start, span.end - 1)

        /** Il tratto del montaggio in cui [p] si vede; null se il pezzo adesso non ci arriva. */
        fun shown(p: FramePatch): LongRange? {
            val from = maxOf(p.start, span.start)
            val to = minOf(p.end, span.end)
            return if (to <= from) null else at + span.elapsedAt(from)..at + span.elapsedAt(to)
        }
    }

    fun find(p: VideoProject, id: String): Piece? {
        val i = p.clips.indexOfFirst { it.id == id }
        if (i >= 0) return p.clips[i].takeIf { !it.still }?.let { Piece(id, it.file, it, p.starts[i], it.pose, it.patches, it.zones) }
        return p.overlays.find { it.id == id && !it.still }?.let { Piece(id, it.file, it, it.at, it.pose, it.patches, it.zones) }
    }

    fun any(p: VideoProject) = p.clips.any { it.patches.isNotEmpty() } || p.overlays.any { it.patches.isNotEmpty() }

    fun change(p: VideoProject, id: String, change: (List<FramePatch>) -> List<FramePatch>) = p.copy(
        clips = p.clips.map { if (it.id == id && !it.still) it.copy(patches = change(it.patches)) else it },
        overlays = p.overlays.map { if (it.id == id && !it.still) it.copy(patches = change(it.patches)) else it },
    )

    private fun on(p: FramePatch, time: Long) = time >= p.start - SLACK && time < p.end - SLACK

    /** Quelli sul fotogramma che sta a [time], dal primo fatto, senza guardare le zone. */
    fun at(patches: List<FramePatch>, time: Long) = patches.filter { on(it, time) }

    /**
     * I ritocchi sul fotogramma che sta a [time], di un pezzo che va da [from] a [until] e ha le zone nascoste [zones]. Le zone si disegnano dopo e coprono quello che hanno
     * sotto, ma non basta: il ritocco resta fermo e la zona no, e quello che lei copriva nel fotogramma da cui il ritocco viene si vedrebbe appena si sposta. Perciò lì il
     * ritocco si buca. Se una zona di adesso in quel fotogramma non c'era, dov'era la cosa nascosta non si sa, e il ritocco non si vede.
     */
    fun shown(patches: List<FramePatch>, zones: List<HiddenZone>, time: Long, from: Long, until: Long): List<PatchNow> = at(patches, time).mapNotNull { p ->
        if (hidden(p, zones, time, from, until)) null else PatchNow(p.file, zones.flatMap { z -> p.sources.filter { within(z, it) }.map(z::at) }.distinct())
    }

    /** Se il fotogramma [source] ha la zona [z]: con lo stesso margine con cui si copre ([ZoneTimes]), ma mai più in là, che la cosa nascosta può essere altrove. */
    private fun within(z: HiddenZone, source: Long) = source in z.start - ZoneTimes.EDGE..z.end + ZoneTimes.EDGE

    private fun hidden(p: FramePatch, zones: List<HiddenZone>, time: Long, from: Long, until: Long) =
        zones.any { z -> p.sources.any { !within(z, it) } && ZoneTimes.on(listOf(z), time, from, until).isNotEmpty() }

    /** Se da qualche parte [p] non si vede per colpa di una zona. */
    fun covered(piece: Piece, p: FramePatch) = piece.zones.any { z -> p.sources.any { !within(z, it) } && z.start < minOf(p.end, piece.span.end) && z.end > maxOf(p.start, piece.span.start) }

    /** Il tratto di un ritocco nuovo sul fotogramma [frame]: due secondi del montaggio da lì in poi, o fino in fondo al pezzo e allora comincia prima. */
    fun span(s: FileSpan, frame: Long): Pair<Long, Long> {
        val length = maxOf(1, s.covers(LENGTH))
        val end = minOf(s.end, frame + length)
        return minOf(frame, maxOf(s.start, end - length)) to maxOf(end, frame + 1)
    }

    /**
     * Mette [file], fatto sul fotogramma [frame], nel pezzo [id]: al posto del ritocco [old], che tiene il suo tratto, o nuovo col nome [newId]. Con [file] null il ritocco
     * [old] se ne va: riaprendolo si è tolto tutto. Null se il pezzo o il ritocco non ci sono più, o se non ce ne stanno altri.
     */
    fun put(p: VideoProject, id: String, old: String?, file: File?, frame: Long, newId: () -> String): VideoProject? {
        val piece = find(p, id) ?: return null
        if (old != null) {
            val i = piece.patches.indexOfFirst { it.id == old }
            if (i < 0) return null
            return change(p, id) { all -> all.mapNotNull { if (it.id != old) it else if (file == null) null else it.copy(file = file, seen = sources(all.take(i), maxOf(frame, piece.span.start)) - it.at) } }
        }
        if (file == null || piece.patches.size >= MOST) return null
        val (start, end) = span(piece.span, frame)
        val at = maxOf(frame, piece.span.start)
        return change(p, id) { all -> all + FramePatch(newId(), file, at, start, end, sources(all, at) - at) }
    }

    private fun sources(below: List<FramePatch>, frame: Long) = at(below, frame).flatMap { it.sources }.distinct()

    fun remove(p: VideoProject, id: String, patch: String) = change(p, id) { all -> all.filter { it.id != patch } }

    /** Sposta di [by], nei tempi del montaggio, l'inizio o la fine di un ritocco. */
    fun nudge(p: VideoProject, id: String, patch: String, end: Boolean, by: Long): VideoProject {
        val piece = find(p, id) ?: return p
        val x = piece.patches.find { it.id == patch } ?: return p
        // da dove si vede adesso: può avanzare fuori dal pezzo
        val to = (if (end) minOf(x.end, piece.span.end) else maxOf(x.start, piece.span.start)) + piece.span.covers(by)
        return if (end) bounds(p, id, patch, end = to) else bounds(p, id, patch, start = to)
    }

    /** Fino al fotogramma [frame], compreso. */
    fun until(frame: Long) = frame + SLACK + 1

    /** Il ritocco [patch] vale da [start] a [end], dentro il pezzo e mai più corto di [SHORTEST]: si ferma il bordo che si sta spostando. */
    fun bounds(p: VideoProject, id: String, patch: String, start: Long? = null, end: Long? = null): VideoProject {
        val s = find(p, id)?.span ?: return p
        return change(p, id) { all -> all.map { x ->
            if (x.id != patch) x
            else if (start != null) x.copy(start = minOf(maxOf(start, s.start), x.end - SHORTEST).coerceAtLeast(0))
            else if (end != null) x.copy(end = maxOf(minOf(end, s.end), x.start + SHORTEST))
            else x
        } }
    }

    /** Se [p] si capisce e i suoi tempi sono possibili. */
    fun sound(p: FramePatch, longest: Long) = p.start in 0 until p.end && p.end <= longest && p.sources.all { it in 0..longest }
}

/** I ritocchi in un progetto. Quello che non si capisce si lascia, come un effetto: sotto c'è la ripresa, con le sue zone. */
internal object PatchJson {
    fun write(all: List<FramePatch>, names: ProjectNames): JsonArray? = if (all.isEmpty()) null else JsonArray(all.map { p ->
        JsonObject("id" to JsonText(p.id), names.field to JsonText(names.name(p.file)), "at" to JsonNumber(p.at), "start" to JsonNumber(p.start), "end" to JsonNumber(p.end),
            "seen" to p.seen.takeIf { it.isNotEmpty() }?.let { seen -> JsonArray(seen.map { JsonNumber(it) }) })
    })

    fun read(o: JsonObject, names: ProjectNames): List<FramePatch> = if (o.isStill()) emptyList() else (o["patches"] as? JsonArray)?.items.orEmpty().mapNotNull { (it as? JsonObject)?.let { p -> patch(p, names) } }.distinctBy { it.id }

    private fun JsonObject.isStill() = (this["still"] as? JsonBool)?.value == true

    private fun patch(o: JsonObject, names: ProjectNames): FramePatch? {
        fun long(name: String) = (o[name] as? JsonNumber)?.raw?.toLongOrNull()
        val seen = when (val all = o["seen"]) {
            null -> emptyList()
            // senza sapere da dove viene non si può dire che cosa nasconde: allora si lascia tutto il ritocco
            else -> (all as? JsonArray)?.items?.map { (it as? JsonNumber)?.raw?.toLongOrNull() ?: return null } ?: return null
        }
        val file = o[names.field].text ?: return null
        return FramePatch(o["id"].text ?: return null, try { names.file(file) } catch (e: JsonException) { return null }, long("at") ?: return null, long("start") ?: return null, long("end") ?: return null, seen)
    }
}
