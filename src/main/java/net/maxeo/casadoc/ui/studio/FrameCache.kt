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
import net.maxeo.casadoc.video.Pose
import java.io.File

/**
 * I fotogrammi piccoli della striscia, letti in disparte e tenuti in memoria. Chi li chiede li ha subito se ci sono; se no arrivano dopo e
 * [revision] cresce, così la striscia si ridisegna. Le richieste vecchie che nessuno guarda più si saltano.
 */
class FrameCache(private val side: Int) {
    private val frames = object : LruCache<String, ImageBitmap>(240) {}
    private val failed = HashSet<String>()
    private val wanted = LinkedHashSet<Triple<File, Long, Pose>>()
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

    private fun key(file: File, at: Long, pose: Pose) = "${file.path}|$at|${pose.turn}${pose.mirror}"

    /** Il fotogramma di [file] all'istante [at] (già arrotondato da chi chiede), messo dritto con [pose], o null finché non c'è. */
    fun get(file: File, at: Long, pose: Pose = Pose()): ImageBitmap? {
        val k = key(file, at, pose)
        frames.get(k)?.let { return it }
        if (k in failed) return null
        if (wanted.size > 60) wanted.remove(wanted.first())
        wanted += Triple(file, at, pose)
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
                val (file, at, pose) = next
                val k = key(file, at, pose)
                if (frames.get(k) != null || k in failed) continue
                val image = withContext(reader) { read(file, at, pose) }
                if (image == null) failed += k else frames.put(k, image)
                revision.intValue++
            }
            working = false
        }
    }

    private fun read(file: File, at: Long, pose: Pose): ImageBitmap? = try {
        if (Sources.isPhoto(file)) Sources.frame(file, 0, side * 16 / 9, side, pose)?.asImageBitmap()
        else {
            val r = readers.get(file.path) ?: MediaMetadataRetriever().also {
                it.setDataSource(file.path)
                readers.put(file.path, it)
            }
            r.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side * 2, side * 2)?.let { Sources.posed(shrink(it), pose) }?.asImageBitmap()
        }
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
