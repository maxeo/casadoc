package net.maxeo.casadoc.studio

import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.VideoProject
import java.io.File

/** Quello che resta di un montaggio da un certo punto in poi: [from] è l'istante, nel tempo del montaggio intero, da cui [project] comincia davvero. */
class Rest(val project: VideoProject, val from: Long)

/**
 * Il montaggio dall'istante [at] in poi, per suonarlo o codificarlo da lì. Al contrario di [Edits.delete], che serve a tagliare, quello che era cominciato prima continua
 * da dov'era: la musica non riparte dal suo inizio. Dentro un passaggio o una dissolvenza si comincia un po' prima, dal loro inizio, perché a metà non si saprebbe
 * a che punto sono: quello che avanza, da [Rest.from] ad [at], lo salta chi guarda. La musica che si abbassa segue ancora le curve del montaggio intero
 * ([DuckCurves]): a loro si dà il suono spostato avanti di [Rest.from].
 */
fun VideoProject.from(at: Long): Rest {
    val total = length
    val (head, tail) = Fades.fit(total, fadeIn, fadeOut)
    var from = at.coerceIn(0, maxOf(0, total - Edits.SHORTEST))
    while (true) {
        val was = from
        if (from < head) from = 0
        if (tail > 0 && from > total - tail) from = total - tail
        clips.forEachIndexed { i, c ->
            val begin = starts[i]
            c.transition?.let { if (from > begin - it.length / 2 && from < begin + it.length / 2) from = maxOf(0, begin - it.length / 2) }
            // di un pezzo non resta mai un niente
            if (from > begin && from < begin + c.length) from = minOf(from, maxOf(begin, begin + c.length - Edits.SHORTEST))
        }
        for (s in sounds) {
            if (from <= s.at || from >= s.until) continue
            val (a, b) = Fades.fit(s.length, s.fadeIn, s.fadeOut)
            if (from < s.at + a) from = s.at else if (b > 0 && from > s.until - b) from = s.until - b
        }
        if (from == was) break
    }
    if (from == 0L) return Rest(this, 0)
    return Rest(copy(
        clips = clips.mapIndexedNotNull { i, c ->
            val begin = starts[i]
            if (begin + c.length <= from) null else if (begin > from) c else c.copy(start = c.fileAt(from - begin), transition = null)
        },
        titles = titles.filter { it.end > from }.map { it.copy(start = maxOf(0, it.start - from), end = it.end - from) },
        sounds = sounds.filter { it.until > from }.map { s ->
            if (s.at >= from) s.copy(at = s.at - from) else s.copy(at = 0, start = s.fileAt(from - s.at), fadeIn = 0, fadeOut = Fades.fit(s.length, s.fadeIn, s.fadeOut).second)
        },
        overlays = overlays.filter { it.until > from }.map { o -> if (o.at >= from) o.copy(at = o.at - from) else o.copy(at = 0, start = o.fileFrom(from - o.at)) },
        fadeIn = 0, fadeOut = tail,
    ), from)
}

/** Il montaggio come si fa vedere senza i file [missing]: un pezzo che manca è nero ([blank]), una seconda ripresa o una musica che manca non c'è. */
fun VideoProject.without(missing: Set<File>, blank: File): VideoProject = if (missing.isEmpty()) this else copy(clips = clips.map { c ->
    if (c.file in missing) c.copy(file = blank, still = true, second = null, framing = null, start = 0, end = c.length, speed = 1f, patches = emptyList())
    else c.copy(second = c.second?.takeIf { it.file !in missing }, patches = c.patches.filter { it.file !in missing })
}, sounds = sounds.filter { it.file !in missing }, overlays = overlays.filter { it.file !in missing }.map { o -> o.copy(patches = o.patches.filter { it.file !in missing }) })
