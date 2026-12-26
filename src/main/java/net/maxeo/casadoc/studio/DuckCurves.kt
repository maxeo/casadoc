package net.maxeo.casadoc.studio

import android.content.Context
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.sound.DuckCurve

/** Quanto si abbassa la musica di sottofondo, nel tempo del montaggio: una curva sola, dalla voce di tutti i pezzi. */
class DuckCurves(private val curve: DuckCurve?) {
    /** Per la musica [s]: il fattore a un istante dall'inizio del suo audio. */
    fun of(s: Sound): (Long) -> Float {
        val c = curve
        if (!s.duck || c == null) return { 1f }
        var told = false
        return { t ->
            if (!told) android.util.Log.i("StudioDuck", "primo tempo della musica: $t")
            told = true
            c.gainAt(s.at + t - s.start)
        }
    }

    companion object {
        val NONE = DuckCurves(null)

        /** Bloccante: ascolta tutto il montaggio. Se non c'è musica che si abbassa non fa niente. */
        fun compute(context: Context, project: VideoProject, check: () -> Unit): DuckCurves {
            if (project.sounds.none { it.duck }) return NONE
            val pieces = project.clips.map { VoicePiece(it.file, it.start, it.end, it.still || it.sound.muted) }
            return DuckCurves(VoiceLevels.duckCurve(context, pieces, check))
        }

        fun compute(context: Context, project: VideoProject, progress: Progress) = compute(context, project) { progress.step(2, 100, project.name) }
    }
}
