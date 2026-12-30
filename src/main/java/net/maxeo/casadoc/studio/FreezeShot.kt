package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.inspector.FrameExtractor
import net.maxeo.casadoc.library.MadeFiles
import net.maxeo.casadoc.video.ExportPlan
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * La foto di un fermo immagine: il fotogramma com'è nel file, alla sua misura, senza niente sopra. Lo legge la strada di Media3, la stessa
 * del video esportato: da `MediaMetadataRetriever` i colori possono uscire diversi, e accanto alla ripresa si vede.
 */
@OptIn(UnstableApi::class)
object FreezeShot {
    private const val QUALITY = 95
    private const val WAIT_SECONDS = 30L

    /**
     * Il fotogramma di [file] che si vede all'istante [at], messo fra i file fatti; dritto come lo dichiara il file e non oltre il 4K. Null se non si
     * legge. Bloccante.
     */
    fun take(context: Context, sources: Sources, made: MadeFiles, file: File, at: Long): File? {
        // l'istante di partenza del fotogramma, in millesimi: il primo da lì in poi è lui
        val frame = sources.frameAt(file, at) / 1000
        val picture = runCatching {
            FrameExtractor.Builder(context, MediaItem.fromUri(Uri.fromFile(file))).setSeekParameters(SeekParameters.EXACT).build().use {
                it.getFrame(frame).get(WAIT_SECONDS, TimeUnit.SECONDS).bitmap
            }
        }.getOrNull() ?: return null
        val scale = minOf(1f, ExportPlan.PHOTO_SHORT_SIDE.toFloat() / minOf(picture.width, picture.height), ExportPlan.PHOTO_LONG_SIDE.toFloat() / maxOf(picture.width, picture.height))
        val sized = if (scale < 1) Bitmap.createScaledBitmap(picture, (picture.width * scale).roundToInt(), (picture.height * scale).roundToInt(), true) else picture
        return made.make("jpg") { out -> out.outputStream().use { check(sized.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) } }
    }
}
