package net.maxeo.casadoc.ui.studio

import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject

/** Un pezzo delle strisce: quello [index] di A, o quello [id] di un'altra traccia, video o [sound]. */
internal data class Held(val index: Int, val id: String?, val sound: Boolean = false)

/**
 * Le righe delle strisce, dall'alto, in dp: la A, le altre tracce video, l'audio di A, le tracce audio e le righe sottili. Il righello, alto [TOP], resta
 * fermo sopra di loro. Senza Android.
 */
internal class StripRows private constructor(val all: List<Row>) {
    enum class Kind { VIDEO, FIRST_SOUND, SOUND, LANES }

    /** [track] è 0 per la A; [fresh] è il posto di una traccia che ancora non c'è. */
    data class Row(val kind: Kind, val track: Int, val top: Int, val height: Int, val fresh: Boolean = false) {
        val bottom get() = top + height
    }

    /** Dove finisce tutto. */
    val bottom = all.last().bottom

    fun video(track: Int) = all.find { it.kind == Kind.VIDEO && it.track == track }

    fun sound(track: Int) = all.find { it.kind == Kind.SOUND && it.track == track }

    fun first(kind: Kind) = all.find { it.kind == kind }

    /** La riga a quell'altezza; nello spazio fra due vale quella sotto. */
    fun at(y: Float) = all.firstOrNull { y < it.bottom + 2 }?.takeIf { y >= TOP - 4 }

    /** La riga più vicina dove [held] può stare. */
    fun nearest(y: Float, held: Held) = all.filter { it.kind == if (held.sound) Kind.SOUND else Kind.VIDEO }
        .minByOrNull { if (y < it.top) it.top - y else if (y > it.bottom) y - it.bottom else 0f }

    /** Quanto deve scorrere quello che si vede, alto [window] righello compreso e già a [scroll], perché [row] ci stia tutta. */
    fun reveal(row: Row, scroll: Float, window: Int): Float =
        if (row.top - scroll < TOP) (row.top - TOP).toFloat() else if (row.bottom + GAP - scroll > window) (row.bottom + GAP - window).toFloat() else scroll

    companion object {
        private const val GAP = 4
        private const val LANES = 26

        fun videoHeight(low: Boolean) = if (low) 34 else 48

        fun soundHeight(low: Boolean) = if (low) 24 else 32

        /** L'altezza di quello che si vede: ci stanno la A, la B, l'audio di A e le righe sottili. Il resto scorre, e il video non si rimpicciolisce. */
        fun window(low: Boolean) = TOP + 2 * (videoHeight(low) + GAP) + soundHeight(low) + GAP + LANES

        /** Portando [held] c'è anche il posto per una traccia nuova, se serve a qualcosa. */
        fun of(p: VideoProject, low: Boolean, held: Held? = null): StripRows = build {
            for (t in 0..Tracks.last(p)) add(Kind.VIDEO, t, videoHeight(low))
            if (held != null && !held.sound && fresh(p, held)) add(Kind.VIDEO, Tracks.last(p) + 1, videoHeight(low), true)
            add(Kind.FIRST_SOUND, 0, soundHeight(low))
            for (t in 1..Tracks.lastSound(p)) add(Kind.SOUND, t, soundHeight(low))
            if (held != null && held.sound && fresh(p, held)) add(Kind.SOUND, Tracks.lastSound(p) + 1, soundHeight(low), true)
            add(Kind.LANES, 0, LANES)
        }

        /** Nello spazio delle disposizioni: solo la ripresa che si modifica e quella sotto; una sola se [lower] e [upper] sono la stessa. */
        fun pair(lower: Int, upper: Int, height: Int) = build {
            add(Kind.VIDEO, lower, height)
            if (upper != lower) add(Kind.VIDEO, upper, height)
        }

        // chi è già solo nell'ultima tornerebbe dov'era
        private fun fresh(p: VideoProject, held: Held): Boolean {
            if (held.sound) return p.sounds.find { it.id == held.id }?.let { s -> p.sounds.any { it.id != s.id && it.track == Tracks.lastSound(p) } || s.track != Tracks.lastSound(p) } == true
            val o = p.overlays.find { it.id == held.id } ?: return true
            return o.track == Tracks.SECOND || o.track != Tracks.last(p) || p.overlays.any { it.id != o.id && it.track == o.track }
        }

        private class Builder {
            val rows = ArrayList<Row>()

            fun add(kind: Kind, track: Int, height: Int, fresh: Boolean = false) {
                rows += Row(kind, track, rows.lastOrNull()?.let { it.bottom + GAP } ?: TOP, height, fresh)
            }
        }

        private fun build(fill: Builder.() -> Unit) = StripRows(Builder().apply(fill).rows)
    }
}
