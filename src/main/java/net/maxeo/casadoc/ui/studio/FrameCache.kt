package net.maxeo.casadoc.ui.studio

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.ZonePictures
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.ZoneTimes
import java.io.File

/**
 * I fotogrammi piccoli della striscia, letti in disparte e tenuti in memoria. Chi li chiede li ha subito se ci sono; se no arrivano dopo e
 * [revision] cresce, così la striscia si ridisegna. Le richieste vecchie che nessuno guarda più si saltano.
 */
class FrameCache(private val side: Int, private val aspectOf: (File) -> Float? = { null }) {
    private val frames = object : LruCache<Wanted, ImageBitmap>(240) {}
    private val failed = HashSet<Wanted>()
    private val wanted = LinkedHashSet<Wanted>()

    /** Quelli dei pezzi con le zone nascoste, ancora scoperti, coi loro istanti: spostando una zona non si rileggono. Non escono da qui. */
    private val bare = LruCache<Pair<File, Long>, Pair<Bitmap, LongRange>>(80)

    /**
     * Le zone nascoste di un pezzo che del file fa vedere il tratto da [from] a [until]. [offset] è quanto i tempi del file da cui si legge sono più avanti di quelli delle zone; di una
     * foto ([still]) conta solo l'istante chiesto.
     */
    data class Hidden(val zones: List<HiddenZone>, val from: Long, val until: Long, val offset: Long = 0, val still: Boolean = false)

    private data class Wanted(val file: File, val at: Long, val pose: Pose, val hidden: Hidden?)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val reader = Dispatchers.IO.limitedParallelism(1)
    private var working = false
    private val readers = object : LruCache<String, MediaMetadataRetriever>(3) {
        override fun entryRemoved(evicted: Boolean, key: String, old: MediaMetadataRetriever, new: MediaMetadataRetriever?) {
            runCatching { old.release() }
        }
    }

    val revision = mutableIntStateOf(0)

    /** Il fotogramma di [file] all'istante [at] (già arrotondato da chi chiede), messo dritto con [pose] e con le zone di [hidden] già coperte, o null finché non c'è. */
    fun get(file: File, at: Long, pose: Pose = Pose(), hidden: Hidden? = null): ImageBitmap? {
        val k = Wanted(file, at, pose, hidden)
        frames.get(k)?.let { return it }
        if (k in failed) return null
        if (wanted.size > 60) wanted.remove(wanted.first())
        wanted += k
        if (!working) work()
        return null
    }

    private fun work() {
        working = true
        scope.launch {
            while (wanted.isNotEmpty()) {
                // prima gli ultimi chiesti: sono quelli che si guardano adesso
                val next = wanted.last()
                wanted.remove(next)
                if (frames.get(next) != null || next in failed) continue
                val image = withContext(reader) { if (next.hidden == null) read(next.file, next.at, next.pose) else covered(next, next.hidden) }
                if (image == null) failed += next else frames.put(next, image)
                revision.intValue++
            }
            working = false
        }
    }

    /** Il fotogramma più vicino di tutti e non il più comodo da leggere: di quello non si saprebbe l'istante, e quindi dove sono le zone. */
    private fun covered(w: Wanted, h: Hidden): ImageBitmap? = try {
        val time = w.at - h.offset
        val (picture, near) = if (h.still) Sources.frame(w.file, 0, side * 16 / 9, side, w.pose)?.let { it to time..time } ?: return null
        else (bare.get(w.file to w.at) ?: reader(w.file).getScaledFrameAtTime(w.at, MediaMetadataRetriever.OPTION_CLOSEST, side * 2, side * 2)?.let { shrink(it) to Sources.near(w.file, w.at) }?.also { bare.put(w.file to w.at, it) } ?: return null)
            .let { (b, r) -> Sources.posed(b, w.pose) to r.first - h.offset..r.last - h.offset }
        ZonePictures.shade(picture, ZoneTimes.around(h.zones, time, near.first, near.last, h.from, h.until), w.pose.aspect(aspectOf(w.file))).asImageBitmap()
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun reader(file: File) = readers.get(file.path) ?: MediaMetadataRetriever().also {
        it.setDataSource(file.path)
        readers.put(file.path, it)
    }

    private fun read(file: File, at: Long, pose: Pose): ImageBitmap? = try {
        if (Sources.isPhoto(file)) Sources.frame(file, 0, side * 16 / 9, side, pose)?.asImageBitmap()
        else reader(file).getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side * 2, side * 2)?.let { Sources.posed(shrink(it), pose) }?.asImageBitmap()
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun shrink(b: Bitmap): Bitmap {
        val scale = side.toFloat() / minOf(b.width, b.height)
        return if (scale >= 1) b else Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
    }

    fun close() {
        scope.cancel()
        CoroutineScope(reader).launch { readers.evictAll() }
    }
}
