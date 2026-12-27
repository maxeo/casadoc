@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.developer

import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.transformer.CompositionPlayer
import java.util.concurrent.atomic.AtomicInteger

/** Quello che si sa adesso dell'anteprima; [width] e [height] sono 0 finché non passa un fotogramma. */
data class PreviewReading(val width: Int, val height: Int, val fps: Int, val lost: Int)

/** I dati dell'anteprima dell'editor video, da quando il suo lettore nasce. Ce n'è una sola alla volta. Quali decodificatori usa, Media3 non lo dice. */
object PreviewData {
    private val frames = FrameRate()
    private val lost = AtomicInteger()
    @Volatile private var size = 0 to 0

    /** Ascolta [player]; spento non si aggancia niente. */
    fun follow(player: CompositionPlayer) {
        if (!DeveloperTools.on(DeveloperTool.PREVIEW_DATA)) return
        frames.clear()
        lost.set(0)
        size = 0 to 0
        player.setVideoFrameMetadataListener { _, _, format, _ ->
            frames.add(System.nanoTime(), false)
            // finché non apre il decodificatore, la misura è sconosciuta (-1)
            if (format.width > 0 && format.height > 0) size = format.width to format.height
        }
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(time: AnalyticsListener.EventTime, count: Int, elapsed: Long) {
                lost.addAndGet(count)
            }
        })
    }

    fun read(now: Long = System.nanoTime()) = PreviewReading(size.first, size.second, frames.read(now).first, lost.get())
}
