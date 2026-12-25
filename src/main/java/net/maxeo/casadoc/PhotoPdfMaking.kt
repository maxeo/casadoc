package net.maxeo.casadoc

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pdf.PhotoPdf
import java.io.File
import java.util.UUID

/** Un «PDF da foto» che si sta preparando: le foto scelte, copiate nella cache, nell'ordine delle pagine. */
class PhotoPdfMaking(private val app: CasadocApp, private val saved: SavedStateHandle, private val scope: CoroutineScope, private val say: (UiText) -> Unit) {
    /** Il nome del documento; null se non se ne sta facendo nessuno. */
    var name by mutableStateOf(saved.get<String>(NAME))
        private set
    val photos = mutableStateListOf<File>().apply { addAll(saved.get<ArrayList<String>>(PHOTOS).orEmpty().map(::File).filter { it.isFile }) }

    /** Si stanno copiando delle foto. */
    var adding by mutableStateOf(false)
        private set

    // sotto camera/, l'unica cartella in cui la fotocamera può scrivere
    private val folder = File(app.cacheDir, "camera/pdf")

    /** Dove finirà. */
    val place: NewPlace get() = NewPlace.decode(saved.get<ArrayList<String>>(PLACE)!!)

    fun start(name: String, place: NewPlace) {
        clear()
        saved[NAME] = name
        saved[PLACE] = place.encoded()
        this.name = name
    }

    fun close() {
        clear()
        saved[NAME] = null
        name = null
    }

    private fun clear() {
        val old = folder.listFiles().orEmpty().toList()
        photos.clear()
        keep()
        app.scope.launch(Dispatchers.IO) { old.forEach { it.delete() } }
    }

    private fun keep() {
        saved[PHOTOS] = ArrayList(photos.map { it.path })
    }

    private fun new(extension: String) = File(folder.also { it.mkdirs() }, "${UUID.randomUUID()}.$extension")

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        adding = true
        scope.launch {
            var lost = 0
            try {
                for (uri in uris) {
                    val copy = withContext(Dispatchers.IO) {
                        val file = new(app.contentResolver.getType(uri)?.let { t -> FileTypes.all.firstOrNull { t in it.mimes }?.extension } ?: "jpg")
                        runCatching { app.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } } }.map { file }.getOrElse {
                            file.delete()
                            null
                        }
                    }
                    if (copy == null) lost++ else photos += copy
                    keep()
                }
            } finally {
                adding = false
            }
            if (lost > 0) say(UiText.plural(R.plurals.edit_photos_lost, lost, lost))
        }
    }

    /** Il file in cui la fotocamera scrive il prossimo scatto. */
    fun shot(): File = new("jpg").also { saved[SHOT] = it.path }

    fun addShot(taken: Boolean) {
        val file = saved.get<String>(SHOT)?.let(::File) ?: return
        saved[SHOT] = null
        if (taken && file.length() > 0) {
            photos += file
            keep()
        } else file.delete()
    }

    fun move(photo: File, by: Int) {
        val from = photos.indexOf(photo)
        val to = from + by
        if (from < 0 || to !in photos.indices) return
        photos.add(to, photos.removeAt(from))
        keep()
    }

    fun remove(photo: File) {
        photos.remove(photo)
        keep()
        photo.delete()
    }

    /** Fa il PDF e lo dà a [keep], che lo mette al suo posto. Bloccante. */
    fun <T> make(photos: List<File>, progress: Progress, keep: (File) -> T): T {
        val work = File(app.cacheDir, "photo-pdf/${UUID.randomUUID()}").also { it.mkdirs() }
        try {
            val pdf = File(work, "photos.pdf")
            PhotoPdf.write(photos, pdf, work) { progress.step(it.toLong(), photos.size.toLong(), "") }
            return keep(pdf)
        } finally {
            work.deleteRecursively()
        }
    }

    private companion object {
        const val NAME = "photoPdfName"
        const val PLACE = "photoPdfPlace"
        const val PHOTOS = "photoPdfPhotos"
        const val SHOT = "photoPdfShot"
    }
}
