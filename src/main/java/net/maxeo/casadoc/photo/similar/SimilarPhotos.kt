package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.files.FileEntry
import kotlin.math.abs

enum class SimilarKind { SHOTS, COPIES, BLURRED }

class SimilarPhoto(val entry: FileEntry, val print: PhotoPrint)

/** Foto quasi uguali; la prima è quella che conviene tenere. */
class SimilarGroup(val kind: SimilarKind, val photos: List<SimilarPhoto>) {
    val id get() = photos.first().entry.path

    /** Quanto si libera tenendo solo la prima. */
    val waste: Long get() = photos.drop(1).sumOf { it.entry.size }
}

/** Quello che si è trovato: i gruppi, prima quelli che occupano di più, e le foto senza niente di netto. Una foto sta in un gruppo solo. */
class SimilarPhotos(private val all: List<SimilarGroup>, val blurred: List<SimilarPhoto>) {
    fun groups(kind: SimilarKind) = all.filter { it.kind == kind && it.photos.size > 1 }

    /** Quanto si libera tenendo di ogni gruppo solo la foto migliore; le mosse non contano, che una per una vanno guardate. */
    val waste: Long get() = (groups(SimilarKind.SHOTS) + groups(SimilarKind.COPIES)).sumOf { it.waste }

    fun entries(kind: SimilarKind) = (if (kind == SimilarKind.BLURRED) blurred else groups(kind).flatMap { it.photos }).map { it.entry }

    /** Quanti gruppi sparirebbero del tutto senza [paths], compresi quelli di cui è già rimasta una foto sola. */
    fun wiped(paths: Set<String>) = all.count { g -> g.photos.all { it.entry.path in paths } }

    /** Senza le foto che non ci sono più. I gruppi rimasti con una restano: chi la elimina va avvisato. */
    fun keeping(there: (FileEntry) -> Boolean) = SimilarPhotos(
        all.map { g -> SimilarGroup(g.kind, g.photos.filter { there(it.entry) }) }.filter { it.photos.isNotEmpty() }, blurred.filter { there(it.entry) })

    /** Questi, più le foto rimaste sole di [before]. */
    fun after(before: SimilarPhotos?): SimilarPhotos {
        val lone = before?.all?.filter { it.photos.size == 1 }.orEmpty()
        if (lone.isEmpty()) return this
        val here = all.flatMap { g -> g.photos.map { it.entry.path } }.toSet()
        return SimilarPhotos(all + lone.filter { it.id !in here }, blurred)
    }

    companion object {
        /** Fra due scatti della stessa serie passa al più tanto così. */
        private const val PAUSE = 30_000L

        fun of(photos: List<SimilarPhoto>, step: () -> Unit = {}): SimilarPhotos {
            // le copie si attaccano alla migliore, che per questo si guarda prima
            val index = HashIndex<MutableList<SimilarPhoto>>()
            val originals = ArrayList<MutableList<SimilarPhoto>>()
            for (p in photos.filter { !it.print.plain }.sortedWith(compareByDescending<SimilarPhoto> { it.print.pixels }.thenByDescending { it.print.taken != 0L }.thenByDescending { it.entry.size }.thenBy { it.entry.path })) {
                step()
                var best: MutableList<SimilarPhoto>? = null
                var least = Float.MAX_VALUE
                index.near(p.print.hash) { copies ->
                    val error = Likeness.copy(copies.first().print, p.print)
                    if (error != null && error < least) {
                        least = error
                        best = copies
                    }
                }
                val found = best
                if (found != null) found += p
                else mutableListOf(p).let {
                    originals += it
                    index.add(p.print.hash, it)
                }
            }
            // poi le serie, in ordine di scatto: ognuna deve assomigliare alla prima, se no a piccoli passi si arriverebbe lontano
            val groups = ArrayList<SimilarGroup>()
            var run = ArrayList<MutableList<SimilarPhoto>>()
            fun close() {
                if (run.size > 1) groups += group(SimilarKind.SHOTS, run.flatten())
                else run.forEach { if (it.size > 1) groups += group(SimilarKind.COPIES, it) }
                run = ArrayList()
            }
            val (dated, others) = originals.partition { it.first().print.taken != 0L }
            for (o in dated.sortedBy { it.first().print.taken }) {
                step()
                val next = o.first().print
                if (run.isNotEmpty() && (abs(next.taken - run.last().first().print.taken) > PAUSE || !Likeness.shot(run.first().first().print, next))) close()
                run += o
            }
            close()
            others.forEach { if (it.size > 1) groups += group(SimilarKind.COPIES, it) }
            return SimilarPhotos(groups.sortedByDescending { it.waste }, photos.filter { it.print.blurred }.sortedBy { it.print.sharpness })
        }

        /** In testa la più definita; poi, fra gli scatti, la più nitida e, fra le copie, quella con la data di scatto; poi la più pesante e la più vecchia. */
        private fun group(kind: SimilarKind, photos: List<SimilarPhoto>): SimilarGroup {
            val pixels = photos.maxOf { it.print.pixels } * 0.9
            val sharp = photos.maxOf { it.print.sharpness.takeIf { s -> !s.isNaN() } ?: 0f } * 0.85f
            val large = compareByDescending<SimilarPhoto> { it.print.pixels >= pixels }
            val clear = compareByDescending<SimilarPhoto> { it.print.sharpness >= sharp }
            val original = compareByDescending<SimilarPhoto> { it.print.taken != 0L }
            val order = if (kind == SimilarKind.SHOTS) large.then(clear).then(original) else large.then(original).then(clear)
            return SimilarGroup(kind, photos.sortedWith(order.thenByDescending { it.entry.size }.thenBy { it.entry.modified }.thenBy { it.entry.path }))
        }
    }
}
