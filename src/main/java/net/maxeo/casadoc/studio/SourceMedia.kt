package net.maxeo.casadoc.studio

import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.AutoLight
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.Freeze
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.io.IOException

/** I file veri, letti da [sources]. */
class SourceMedia(private val app: CasadocApp, val sources: Sources) : MontageMedia {
    override fun known(file: File) = sources.known(file)
    override fun length(file: File) = sources.length(file)
    override fun info(file: File) = sources.info(file)
    override fun light(file: File, still: Boolean, start: Long, end: Long, effects: List<Effect>) = AutoLight.of(AutoFrames.tones(file, still, start, end, effects))
    override fun unused(files: List<File>) = app.made.unused(files)

    override fun freeze(p: VideoProject, at: Long): Frozen? {
        // la durata del secondo file serve solo a una ripresa a due camere
        val second = p.clips.getOrNull(Edits.clipAt(p, at))?.takeIf { !it.still }?.second
        val length = second?.let { sources.length(it.file) } ?: 0
        val point = Freeze.point(p, at, length) ?: return null
        val picture = try {
            FreezeShot.take(app, sources, app.made, point.file, point.time) { FrameShot.retouched(it, PatchEdits.find(p, point.id)!!, sources.frameAt(point.file, point.time)) }
        } catch (e: IOException) {
            // il ritocco non si legge: senza, il fermo sarebbe un altro
            AppLog.error("CasadocStudio", LogEvent.FILE_IO, e)
            null
        }
        val other = point.other?.let { FreezeShot.take(app, sources, app.made, second!!.file, it) }
        if (picture == null || point.other != null && other == null) {
            app.made.unused(listOfNotNull(picture, other))
            return null
        }
        // quando comincia ognuno dei due fotogrammi: è quello che vede chi copre
        return Frozen(picture, other, length, sources.frameAt(point.file, point.time), point.other?.let { sources.frameAt(second!!.file, it) })
    }
}
