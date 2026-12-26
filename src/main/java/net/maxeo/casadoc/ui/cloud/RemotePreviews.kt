package net.maxeo.casadoc.ui.cloud

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.cloud.RemoteThumbnailSession
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.ui.files.ThumbnailSource

/** Le miniature delle righe di una cartella remota: dalla memoria, dal disco o dal servizio, solo per quelle che si vedono. */
class RemotePreviews internal constructor(private val remote: RemoteFiles, private val account: String, private val session: RemoteThumbnailSession) : ThumbnailSource {
    override fun wants(e: FileEntry): Boolean = remote.entryOf(e)?.let(session::wanted) == true

    override fun ready(e: FileEntry): ImageBitmap? = remote.entryOf(e)?.let { memory.get(keyOf(it)) }?.asImageBitmap()

    override suspend fun load(e: FileEntry): ImageBitmap? {
        val entry = remote.entryOf(e) ?: return null
        val bytes = session.get(entry) ?: return null
        val b = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return null
        memory.put(keyOf(entry), b)
        return b.asImageBitmap()
    }

    private fun keyOf(e: net.maxeo.casadoc.cloud.RemoteEntry) = "$account/" + session.key(e)

    companion object {
        const val SIDE = 320
        private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt()) {
            override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
        }
    }
}
