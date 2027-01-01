@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.sound.DuckCurve
import java.io.File

/** Quanto si abbassa la musica di sottofondo, nel tempo del montaggio: una curva sola, dalla voce di tutti i pezzi e da quelle registrate. */
class DuckCurves(private val curve: DuckCurve?) {
    /**
     * Per la musica [s]: il fattore a un istante dall'inizio del suo tratto nel montaggio. Media3 dà ai processori dell'audio il tempo da
     * dove comincia il tratto, non la posizione nel file (provato su Media3 1.9.5 con una musica che parte a metà).
     */
    fun of(s: Sound): (Long) -> Float {
        val c = curve
        if (!s.ducks || c == null) return { 1f }
        return { t -> c.gainAt(s.at + t) }
    }

    /** Come si lavora l'audio [s], nell'anteprima e nell'esportazione: prima i filtri dei pezzi video, poi il volume. [from]: vedi [Rest]. */
    fun processors(s: Sound, from: Long = 0): List<AudioProcessor> =
        listOf(ClipSoundProcessor(ClipSound(clean = s.clean, voice = s.voice)), MusicProcessor(s.gain, of(s.copy(at = s.at + from))), FadeProcessor(s.length, s.fadeIn, s.fadeOut))

    companion object {
        val NONE = DuckCurves(null)

        /** Bloccante: ascolta tutto il montaggio. Se non c'è musica che si abbassa non fa niente. */
        fun compute(context: Context, project: VideoProject, check: () -> Unit): DuckCurves {
            if (project.sounds.none { it.ducks }) return NONE
            return DuckCurves(VoiceLevels.duckCurve(context, voices(project), check))
        }

        /** Dove si può sentire qualcuno che parla: le tracce video e le voci registrate, coi loro vuoti; quello che è muto conta come silenzio. */
        fun voices(project: VideoProject): List<List<VoicePiece>> {
            val first = project.clips.map { VoicePiece(it.file, it.start, it.end, it.still || it.sound.muted || project.mutedFirst, it.speed) }
            // quello che avanza oltre la fine di A non si sente
            fun piece(file: File, at: Long, span: FileSpan, muted: Boolean) = at to VoicePiece(file, span.start, minOf(span.end, span.fileAt(maxOf(0, project.length - at))), muted, span.speed)
            val overlays = project.overlays.filter { it.track !in project.mutedTracks }.groupBy({ it.track }) { piece(it.file, it.at, it, it.still || it.sound.muted) }
            val recorded = project.sounds.filter { it.recorded && it.track !in project.mutedSounds }.groupBy({ it.track }) { piece(it.file, it.at, it, false) }
            return listOf(first) + (overlays.values + recorded.values).map(::spaced)
        }

        private fun spaced(track: List<Pair<Long, VoicePiece>>) = buildList {
            var done = 0L
            for ((at, piece) in track.sortedBy { it.first }) {
                if (at > done) add(VoicePiece(piece.file, 0, at - done, muted = true))
                add(piece)
                done = at + piece.length
            }
        }

        fun compute(context: Context, project: VideoProject, progress: Progress) = compute(context, project) { progress.step(2, 100, project.name) }
    }
}
