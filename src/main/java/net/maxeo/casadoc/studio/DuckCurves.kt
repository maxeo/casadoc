package net.maxeo.casadoc.studio

import android.content.Context
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.sound.DuckCurve

/** Quanto si abbassa la musica di sottofondo, nel tempo del montaggio: una curva sola, dalla voce di tutti i pezzi. */
class DuckCurves(private val curve: DuckCurve?) {
    /**
     * Per la musica [s]: il fattore a un istante dall'inizio del suo tratto nel montaggio. Media3 dà ai processori dell'audio il tempo da
     * dove comincia il tratto, non la posizione nel file (provato su Media3 1.9.5 con una musica che parte a metà).
     */
    fun of(s: Sound): (Long) -> Float {
        val c = curve
        if (!s.duck || c == null) return { 1f }
        return { t -> c.gainAt(s.at + t) }
    }

    companion object {
        val NONE = DuckCurves(null)

        /** Bloccante: ascolta tutto il montaggio. Se non c'è musica che si abbassa non fa niente. */
        fun compute(context: Context, project: VideoProject, check: () -> Unit): DuckCurves {
            if (project.sounds.none { it.duck }) return NONE
            val pieces = project.clips.map { VoicePiece(it.file, it.start, it.end, it.still || it.sound.muted || project.mutedFirst) }
            // le altre tracce, coi loro vuoti
            val others = project.overlays.filter { it.track !in project.mutedTracks }.groupBy { it.track }.values.map { track ->
                var at = 0L
                buildList {
                    for (o in track.sortedBy { it.at }) {
                        if (o.at > at) add(VoicePiece(o.file, 0, o.at - at, muted = true))
                        add(VoicePiece(o.file, o.start, minOf(o.end, o.start + maxOf(0, project.length - o.at)), o.still || o.sound.muted))
                        at = o.until
                    }
                }
            }
            return DuckCurves(VoiceLevels.duckCurve(context, listOf(pieces) + others, check))
        }

        fun compute(context: Context, project: VideoProject, progress: Progress) = compute(context, project) { progress.step(2, 100, project.name) }
    }
}
