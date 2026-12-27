package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import kotlin.math.abs

/** Un file citato da un progetto altrui: [path] è come sta scritto, [name] solo il suo nome. Le misure sono quelle dette dal progetto, 0 se non le dice. */
internal class InMedia(val key: String, val path: String, val name: String, val width: Int, val height: Int, val still: Boolean,
    /** Se nel file c'è audio; null se il progetto non lo dice. */
    val audio: Boolean?,
    /** È solo un audio. */
    val sound: Boolean = InTimeline.sound(name))

/** Come è scritta una posizione, che va capita con le misure vere del file. */
internal sealed interface InPlace {
    /** Quella nostra. */
    class Own(val place: Placement) : InPlace

    /**
     * [scale] volte i punti del file ([Unit.PIXELS]), quello che ci sta intero ([Unit.FIT]) o quello che riempie tutto ([Unit.FILL]); [x] e [y] sono il centro, da 0 a 1.
     * I ritagli sono parti dell'immagine; con [byHeight] tutti dell'altezza.
     */
    class Other(val unit: Unit, val scale: Double, val x: Double, val y: Double, val crop: List<Double>, val byHeight: Boolean, val opacity: Double) : InPlace

    enum class Unit { PIXELS, FIT, FILL }
}

/** Un pezzo, coi tempi in microsecondi. [source] è da dove parte nel file. [muted] e [hidden] sono suoi, non della traccia. */
internal data class InItem(val media: InMedia?, val at: Long, val end: Long, val source: Long, val place: InPlace? = null, val gain: Double = 0.0, val muted: Boolean = false, val hidden: Boolean = false, val id: String? = null, val links: Set<String> = emptySet()) {
    val length get() = end - at
}

internal class InTrack(val items: List<InItem>, val hidden: Boolean = false, val muted: Boolean = false)

/** Un passaggio sul taglio all'istante [cut]. */
internal class InTransition(val cut: Long, val length: Long)

internal class InTitle(val text: String, val at: Long, val end: Long, val x: Double, val y: Double)

/** Quello che si è capito di un progetto altrui, prima di sapere dove sono i suoi file. */
internal class InTimeline(val name: String, val width: Int, val height: Int, val video: List<InTrack>, val audio: List<InTrack>, val titles: List<InTitle>, val transitions: List<InTransition>, val notes: Tally<NoteKind>) {
    companion object {
        /** Con migliaia di pezzi l'editor di un telefono non si muove più. */
        const val MAX_ITEMS = 3000

        fun limit(tracks: List<InTrack>) {
            if (tracks.sumOf { it.items.size } > MAX_ITEMS) throw UnreadableException(tr(R.string.office_too_many_parts))
        }

        /** L'audio di un pezzo può scostarsi così poco dalla sua immagine: meno di un fotogramma. */
        private const val SAME = 15_000L

        private fun InItem.with(o: InItem) = media != null && media.key == o.media?.key && abs(at - o.at) <= SAME && abs(end - o.end) <= SAME && abs(source - o.source) <= SAME

        /**
         * Dove audio e video sono in tracce separate: l'audio che va con la sua immagine torna nel pezzo, il resto sta per conto suo. Lo stereo scritto su due tracce è
         * un audio solo.
         */
        fun joined(video: List<InTrack>, audio: List<InTrack>, silent: Boolean): Pair<List<InTrack>, List<InTrack>> {
            /** Quelli che cominciano più o meno insieme, per non confrontare tutti con tutti. */
            fun near(map: Map<Long, List<IndexedValue<InItem>>>, i: InItem) = (-1L..1L).asSequence().flatMap { map[i.at / SAME + it].orEmpty() }
            limit(video + audio)
            val heard = HashMap<Long, MutableList<IndexedValue<InItem>>>()
            val rows = audio.withIndex().map { (n, row) ->
                InTrack(row.items.filter { i ->
                    (near(heard, i).none { it.index != n && it.value.with(i) && it.value.gain == i.gain && it.value.muted == i.muted }).also { if (it) heard.getOrPut(i.at / SAME) { ArrayList() } += IndexedValue(n, i) }
                }, row.hidden, row.muted)
            }
            val used = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<InItem, Boolean>())
            val whole = video.map { row ->
                var sounds = 0
                var off = 0
                val items = row.items.map { i ->
                    val own = near(heard, i).filter { it.value !in used && it.value.with(i) }.maxByOrNull { (_, a) -> if (a.id != null && a.id in i.links) 1 else 0 }
                    if (own == null) return@map if (silent || i.media?.audio == true) i.copy(muted = true) else i
                    used += own.value
                    sounds++
                    if (rows[own.index].muted) off++
                    i.copy(gain = own.value.gain, muted = own.value.muted)
                }
                // la traccia è muta se lo sono tutte quelle dei suoi audio; se solo alcune, lo sono i pezzi
                if (off in 1 until sounds) InTrack(items.map { i -> near(heard, i).find { it.value in used && it.value.with(i) && rows[it.index].muted }?.let { i.copy(muted = true) } ?: i }, row.hidden)
                else InTrack(items, row.hidden, off > 0)
            }
            return whole to rows.map { r -> InTrack(r.items.filter { it !in used }, r.hidden, r.muted) }.filter { it.items.isNotEmpty() }
        }

        private val PHOTOS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif", "bmp", "tif", "tiff", "dng")
        private val SOUNDS = setOf("mp3", "m4a", "aac", "wav", "aif", "aiff", "flac", "ogg", "opus", "oga", "amr", "wma", "caf")

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
        fun photo(name: String) = extension(name) in PHOTOS
        fun sound(name: String) = extension(name) in SOUNDS

        /** Il nome del file in fondo a un percorso o a un indirizzo, di qualunque sistema. */
        fun fileName(path: String) = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

        /** Da un indirizzo `file://` o da un percorso, senza `%20` e simili. */
        fun path(url: String): String {
            val t = url.trim()
            val bare = if (t.startsWith("file:", true)) t.substring(5).let { if (it.startsWith("//")) it.substring(2).let { s -> if (s.startsWith("/")) s else "/" + s.substringAfter('/', "") } else it } else t
            return MediaNames.decode(bare)
        }
    }
}
