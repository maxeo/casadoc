package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.ZonePictures
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneTimes
import java.io.File
import kotlin.math.roundToInt

/** Le miniature della striscia nel browser: il fotogramma com'è nel file, ma con le zone nascoste già coperte. */
internal object Thumbs {
    /** Un pezzo, o l'altra ripresa di un pezzo: i tempi delle zone sono quelli del file, meno [offset]. */
    private class Use(val id: String, val file: File, val still: Boolean, val zones: List<HiddenZone>, val offset: Long, val start: Long, val end: Long, val pose: Pose)

    private fun uses(p: VideoProject) = p.clips.flatMap { c ->
        listOfNotNull(Use(c.id, c.file, c.still, c.zones, 0, c.start, c.end, c.pose), c.second?.let { Use(c.id, it.file, false, it.zones, it.offset, c.start, c.end, it.pose ?: c.pose) })
    } + p.overlays.map { Use(it.id, it.file, it.still, it.zones, 0, it.start, it.end, it.pose) }

    /**
     * Il fotogramma di [file] all'istante [at], col lato lungo di [side]. Si copre quello che nascondono i pezzi che lì lo usano, o solo il pezzo [piece]; di una
     * foto, tutti i posti in cui passa una zona. Null se non si legge, o se non si sa che cosa coprire: un istante che non è di nessun pezzo. Bloccante.
     */
    fun frame(sources: Sources, p: VideoProject, file: File, at: Long, side: Int, piece: String?): Bitmap? {
        val every = uses(p).filter { it.file == file }
        val all = every.filter { piece == null || it.id == piece }
        if (all.isEmpty()) return null
        val ratio = sources.aspect(file) ?: return null
        val (w, h) = if (ratio >= 1) side to (side / ratio).roundToInt().coerceAtLeast(1) else (side * ratio).roundToInt().coerceAtLeast(1) to side
        val bare = { Sources.frame(file, at, w, h) }
        if (every.all { it.zones.isEmpty() }) return bare()
        val photo = Sources.isPhoto(file)
        val here = if (photo) all else all.filter { at - it.offset in it.start - ZoneTimes.EDGE..it.end + ZoneTimes.EDGE }
        if (here.isEmpty()) return null
        return try {
            val near = if (photo) null else Sources.near(file, at)
            here.filter { it.zones.isNotEmpty() }.fold(bare() ?: return null) { b, u ->
                val zones = if (near == null) ZoneTimes.around(u.zones, u.start, u.start, u.end, u.start, u.end) else ZoneTimes.around(u.zones, at - u.offset, near.first - u.offset, near.last - u.offset, u.start, u.end)
                if (zones.isEmpty()) b else Sources.posed(ZonePictures.shade(Sources.posed(b, u.pose), zones, u.pose.aspect(ratio)), back(u.pose))
            }
        } catch (e: Exception) {
            // senza sapere i suoi istanti non si sa dove sono le zone
            null
        }
    }

    // prima si gira e poi si specchia: specchiata, girarla ancora uguale la riporta com'era
    private fun back(p: Pose) = if (p.mirror) p else Pose((360 - p.turn) % 360)
}
