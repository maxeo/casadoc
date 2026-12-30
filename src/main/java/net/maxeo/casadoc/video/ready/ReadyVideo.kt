package net.maxeo.casadoc.video.ready

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.FramingMove
import net.maxeo.casadoc.video.FramingTrack
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.TitleStyle
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

/** Una foto o un video fra quelli scelti, con quello che se ne sa. [aspect] è la forma come si vede, larghezza su altezza. */
data class Material(
    val file: File,
    val still: Boolean,
    val aspect: Float,
    /** Quando è stato fatto, in millisecondi. */
    val taken: Long = 0,
    /** Quanto dura un video. */
    val length: Long = 0,
    val glances: List<Glance> = emptyList(),
)

/** La musica, lunga [length]; [beats] null se non ha un ritmo chiaro. */
data class Song(val file: File, val length: Long, val beats: Beats? = null)

/** Che cosa ha scelto chi crea il video. [variant] cambia con «Rifai». */
data class Choices(val length: Long, val shape: VideoShape, val title: String = "", val byDate: Boolean = false, val variant: Int = 0)

/** Il progetto fatto, e quante delle foto e dei video non ci sono entrati perché non ci stavano. */
class Ready(val project: VideoProject, val left: Int)

/**
 * Da foto e clip a un montaggio: quali, in che ordine, dove tagliare, come muovere le foto. Lo stesso materiale, le stesse scelte e lo stesso
 * numero di «Rifai» danno lo stesso progetto.
 */
object ReadyVideo {
    /** Fra due tagli mai meno di così. */
    const val LEAST = 800_000L
    private const val PHOTO_MOST = 6_000_000L
    /** Di un video più corto di così non si fa un pezzo. */
    private const val SHORT_VIDEO = 1_000_000L
    private const val VIDEO_MOST = 8_000_000L

    /** Quanto dura di solito un pezzo. */
    private const val USUAL = 3_000_000L
    private const val DISSOLVE = 500_000L
    private const val TITLE = 3_000_000L

    /** Quanto di una foto si può tagliare per riempire il video; oltre, si mette intera su sé stessa sfocata. */
    private const val CROPPED = 0.34f

    /** Le durate fra cui si sceglie. */
    val LENGTHS = listOf(15_000_000L, 30_000_000L, 60_000_000L, 120_000_000L)

    /** La durata proposta: quella che fa stare tutto con calma. */
    fun usualLength(materials: List<Material>): Long {
        val wanted = materials.sumOf { if (it.still) 2_500_000L else minOf(most(it), 4_000_000L) }
        return LENGTHS.minBy { abs(it - wanted) }
    }

    /** La forma proposta: quella della maggior parte; a pari, in piedi. */
    fun usualShape(materials: List<Material>): VideoShape {
        val wide = materials.count { it.aspect > 1.1f }
        val tall = materials.count { it.aspect < 0.9f }
        return when {
            wide > tall && wide >= materials.size - wide -> VideoShape.HORIZONTAL
            tall >= wide && tall > 0 -> VideoShape.VERTICAL
            else -> VideoShape.SQUARE
        }
    }

    /** Il più lungo pezzo che si può ricavare. */
    fun most(m: Material): Long = if (m.still) PHOTO_MOST else ClipPick.usable(m.length).let { minOf(VIDEO_MOST, it.last - it.first) }

    /** Falso per un video troppo corto per farne un pezzo. */
    fun fits(m: Material) = most(m) >= if (m.still) LEAST else SHORT_VIDEO

    /** Se la foto, a riempire un video di forma [shape], perderebbe troppo: allora va intera sopra un suo sfondo sfocato. */
    fun needsBackdrop(m: Material, shape: VideoShape): Boolean = m.still && cut(m.aspect, shape) > CROPPED

    private fun cut(aspect: Float, shape: VideoShape): Float {
        val target = shape.w.toFloat() / shape.h
        return 1 - minOf(aspect / target, target / aspect)
    }

    /**
     * Il montaggio; null se non c'è niente che si possa usare. [materials] sono nell'ordine scelto, senza le foto doppie.
     */
    fun make(materials: List<Material>, song: Song?, choices: Choices, id: String, name: String): Ready? {
        val usable = materials.filter(::fits)
        if (usable.isEmpty()) return null
        val ordered = if (choices.byDate) usable.sortedBy { it.taken } else usable
        val random = Random(choices.variant * 7919 + 17)
        val length = maxOf(choices.length, LEAST)
        val (items, left) = chosen(ordered, length, random, choices.variant)
        val ends = cuts(items, length, song?.beats, random)
        val used = HashMap<File, Int>()
        val starts = listOf(0L) + ends.dropLast(1)
        val movement = random.nextInt(4)
        val clips = items.take(ends.size).mapIndexed { i, m ->
            val long = ends[i] - starts[i]
            val times = used.getOrDefault(m.file, 0)
            used[m.file] = times + 1
            val clip = if (m.still) {
                val aspect = if (needsBackdrop(m, choices.shape)) choices.shape.w.toFloat() / choices.shape.h else m.aspect
                Clip("r${i + 1}", m.file, 0, long, still = true, framing = movement(aspect, choices.shape, long, (movement + i) % 4))
            } else {
                val from = ClipPick.usable(m.length)
                val start = ClipPick.start(m.glances, from, long, times + choices.variant)
                Clip("r${i + 1}", m.file, start, start + long, sound = ClipSound(muted = song != null),
                    // si riempie solo se si perde poco: di un video in piedi dentro uno coricato non si tagliano le teste
                    framing = cut(m.aspect, choices.shape).let { if (it > 0.002f && it <= CROPPED) FramingTrack(Framing(), emptyList()) else null })
            }
            clip
        }
        val dissolved = clips.mapIndexed { i, c ->
            if (i == 0) return@mapIndexed c
            val before = clips[i - 1]
            val room = minOf(c.length, before.length)
            // fra due video il taglio è netto: la dissolvenza fermerebbe l'immagine
            if ((c.still || before.still) && room >= 1_200_000 && (i + choices.variant) % 2 == 1) c.copy(transition = Transition(TransitionKind.DISSOLVE, minOf(DISSOLVE, room / 2))) else c
        }
        val total = dissolved.sumOf { it.length }
        val titles = choices.title.trim().takeIf { it.isNotEmpty() }?.let {
            listOf(Title("t1", it, 0, minOf(TITLE, total), style = TitleStyle(size = 1.4f)))
        }.orEmpty()
        val project = VideoProject(id, name, dissolved, titles, song?.let { music(it, total) }.orEmpty(), shape = choices.shape)
        // il video si chiude nel nero e la musica con lui; uno cortissimo non ci passa tutto il tempo
        return Ready(Edits.fit(project).copy(fadeOut = minOf(Fades.DEFAULT, total / 4)), left)
    }

    /** Quali pezzi, anche ripetuti, e quante foto o video restano fuori. */
    private fun chosen(all: List<Material>, length: Long, random: Random, variant: Int): Pair<List<Material>, Int> {
        val many = maxOf(1, (length / 1_500_000).toInt())
        if (all.size > many) {
            // sparsi lungo tutto l'elenco, il primo sempre
            val step = all.size.toDouble() / many
            val shift = if (variant == 0) 0.0 else random.nextDouble() * step
            val kept = List(many) { i -> all[if (i == 0) 0 else minOf(all.size - 1, (i * step + shift).toInt())] }.distinctBy { it.file }
            return fill(kept, length) to all.size - kept.size
        }
        return fill(all, length) to 0
    }

    /** Ripete l'elenco finché i pezzi bastano per la durata chiesta, senza che nessuno resti lì troppo. */
    private fun fill(all: List<Material>, length: Long): List<Material> {
        var n = all.size
        if (length / n > 4_000_000) n = maxOf(n, (length.toDouble() / USUAL).roundToLong().toInt())
        var room = (0 until n).sumOf { most(all[it % all.size]) }
        while (room < length) room += most(all[n++ % all.size])
        val cap = maxOf(1, (length / LEAST).toInt())
        return List(minOf(n, cap)) { all[it % all.size] }
    }

    /**
     * Dove finisce ogni pezzo: l'ultimo proprio a [length], mai più corto di [LEAST] né più lungo di quello che il suo file permette. Con un ritmo
     * i tagli vanno sul colpo più vicino, se no sono regolari. Possono essere meno dei pezzi, se non ci stanno.
     */
    private fun cuts(items: List<Material>, length: Long, beats: Beats?, random: Random): List<Long> {
        val weights = items.map { if (beats == null) 1.0 else (if (it.still) 1.0 else 1.4) * (0.75 + random.nextDouble() / 2) }
        val most = items.map(::most)
        val restWeight = DoubleArray(items.size + 1)
        val restMost = LongArray(items.size + 1)
        for (i in items.indices.reversed()) {
            restWeight[i] = restWeight[i + 1] + weights[i]
            restMost[i] = restMost[i + 1] + most[i]
        }
        val ends = ArrayList<Long>()
        var start = 0L
        for (i in items.indices) {
            val rest = items.size - i - 1
            val lo = maxOf(start + LEAST, length - restMost[i + 1])
            val hi = minOf(start + most[i], length - LEAST * rest)
            if (rest == 0 || lo > hi) {
                ends += length
                break
            }
            val target = (start + (length - start) * weights[i] / restWeight[i]).roundToLong().coerceIn(lo, hi)
            val end = beats?.near(target, lo, hi) ?: target
            ends += end
            start = end
            if (end >= length) break
        }
        return ends
    }

    /** Un movimento lento di una foto, sempre dentro i suoi bordi: la [kind]-esima maniera, per [long]. */
    private fun movement(aspect: Float, shape: VideoShape, long: Long, kind: Int): FramingTrack {
        val target = shape.w.toFloat() / shape.h
        val width = minOf(1f, target / aspect)
        val height = minOf(1f, aspect / target)
        val grow = (long / 1_000_000f * 0.035f).coerceIn(0.05f, 0.14f)
        // di una foto tagliata in altezza si tiene un po' di più la parte alta, dove stanno i volti
        fun at(zoom: Float, x: Float, y: Float): Framing {
            val halfW = width / (2 * zoom)
            val halfH = height / (2 * zoom)
            return Framing(x.coerceIn(halfW, 1 - halfW), y.coerceIn(halfH, 1 - halfH), zoom)
        }
        val y = if (height < 1) 0.45f else 0.5f
        val wide = 1.04f + grow
        val (from, to) = when (kind) {
            0 -> at(1f, 0.5f, y) to at(1f + grow, 0.5f, y)
            2 -> at(1f + grow, 0.5f, y) to at(1f, 0.5f, y)
            else -> {
                // lungo il lato che avanza; se la foto è della forma del video, di traverso
                val reach = 0.09f * (long / 4_000_000f).coerceIn(0.4f, 1f)
                val sign = if (kind == 1) 1 else -1
                if (height < width) at(wide, 0.5f, y - sign * reach) to at(wide, 0.5f, y + sign * reach)
                else at(wide, 0.5f - sign * reach, y) to at(wide, 0.5f + sign * reach, y)
            }
        }
        return FramingTrack(from, listOf(FramingMove(0, from), FramingMove(long, to)))
    }

    /** La musica fino in fondo al video: se è più corta si ripete, sul colpo se ne ha, così il ritmo continua. */
    private fun music(song: Song, length: Long): List<Sound> {
        var from = 0L
        var first = song.length
        var again = song.length
        song.beats?.let { b ->
            val count = Math.floor((song.length - b.phase) / b.period).toLong()
            if (count >= 4) {
                first = b.at(count)
                from = b.at(0)
                again = first - from
            }
        }
        fun sound(n: Int, at: Long, start: Long, long: Long) = Sound("m$n", song.file, at, start, start + long, duck = false)
        val all = arrayListOf(sound(1, 0, 0, minOf(first, length)))
        var done = all[0].until
        // una musica di un attimo non si ripete: sarebbe solo un rumore
        while (length - done >= Edits.SHORTEST && again >= 2_000_000) {
            val long = minOf(again, length - done)
            all += sound(all.size + 1, done, from, long)
            done += long
        }
        return all
    }
}
