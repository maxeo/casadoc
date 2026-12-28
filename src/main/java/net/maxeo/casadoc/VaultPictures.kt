package net.maxeo.casadoc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.VaultDocuments
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultSummary

/** Le miniature della cassaforte: cifrate accanto al loro file, e in Massima solo in memoria. */
internal class VaultPictures(private val app: CasadocApp) {
    private val made = object : LruCache<String, Bitmap>(24 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    // quelli che non ne hanno una: non si riprova a ogni scorrimento
    private val without = HashSet<String>()
    private var turn = 0
    private val drawing = Semaphore(2)

    private fun paints(name: String) = FileTypes.of(name)?.kind.let { it?.media == true || it == FileKind.PDF || it == FileKind.AUDIO }

    /** Quella di [d], già pronta o fatta adesso. */
    suspend fun of(x: OpenVault, d: VaultSummary, content: () -> Content?): Bitmap? {
        val key = "${d.id}|${d.size}|${d.path}"
        made.get(key)?.let { return it }
        if (!paints(d.title) || key in without) return null
        val now = turn
        val picture = withContext(Dispatchers.IO) {
            drawing.withPermit {
                try {
                    val documents = VaultDocuments(x.store, app.library)
                    val maximum = x.keys.level == VaultLevel.MAXIMUM
                    (if (maximum) null else documents.picture(d.id))?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                        ?: content()?.let { Thumbnails.make(app, it, SIDE) }?.also { if (!maximum) documents.savePicture(d.id, Thumbnails.encode(it)) { x.keys.level != VaultLevel.MAXIMUM } }
                } catch (e: IOException) {
                    null
                }
            }
        }
        // intanto si è chiusa: in memoria non deve restare
        if (turn != now) return null
        if (picture == null) without += key else made.put(key, picture)
        return picture
    }

    fun clear() {
        turn++
        made.evictAll()
        without.clear()
    }

    private companion object {
        const val SIDE = 256
    }
}
