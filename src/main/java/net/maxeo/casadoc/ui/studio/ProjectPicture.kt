package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.ZonePictures
import net.maxeo.casadoc.ui.Picture
import net.maxeo.casadoc.ui.rememberPicture
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ZoneTimes

/**
 * L'immagine piccola del primo pezzo di un progetto. Se ha zone nascoste non è quella del file, che le farebbe vedere: è il suo primo fotogramma, coperto. Se non si riesce non c'è
 * immagine.
 */
@Composable
internal fun rememberFirst(c: Clip, side: Int): State<Picture?> {
    if (c.zones.isEmpty()) return rememberPicture(c.file, side, video = !c.still)
    val context = LocalContext.current.applicationContext
    return produceState<Picture?>(null, c, side) {
        value = withContext(Dispatchers.IO) {
            val picture = try {
                covered(c, side, Sources(context).aspect(c.file))
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
            Picture(picture?.asImageBitmap())
        }
    }
}

private fun covered(c: Clip, side: Int, source: Float?) = c.pose.aspect(source)?.let { aspect ->
    val (w, h) = if (aspect > 1) side to (side / aspect).toInt().coerceAtLeast(1) else (side * aspect).toInt().coerceAtLeast(1) to side
    val near = if (c.still) c.start..c.start else Sources.near(c.file, c.start)
    Sources.frame(c.file, c.start, w, h, c.pose)?.let { ZonePictures.shade(it, ZoneTimes.around(c.zones, c.start, near.first, near.last, c.start, c.end), aspect) }
}
