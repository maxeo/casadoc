package net.maxeo.casadoc.ui.code

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.code.CodeMaking
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.PhotoShape
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.printPhoto
import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.view.card.barcode.Modules
import java.io.File

/**
 * Il codice creato che esce dalla schermata: file, stampa, nota. Si scrive solo quando lo si chiede, nelle copie di lavoro o in quelle per
 * condividere, che l'app butta da sé; il nome del file non dice che cosa c'è dentro.
 */
internal class CodeExport(private val model: AppViewModel) {
    private fun name(code: Barcode, svg: Boolean) = "${code.name.lowercase()}.${if (svg) "svg" else "png"}"

    private fun put(folder: File, code: Barcode, content: String, picture: Bitmap, svg: Boolean): File {
        folder.mkdirs()
        val file = File(folder, name(code, svg))
        if (svg) file.writeText(svg(code, content))
        else file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    /** Scrive il file, poi chiama [then] sullo schermo. */
    fun write(code: Barcode, content: String, picture: Bitmap, svg: Boolean, folder: () -> File = { WorkFiles.fresh("codes") }, then: (File) -> Unit) {
        model.task {
            val file = withContext(Dispatchers.IO) { put(folder(), code, content, picture, svg) }
            then(file)
        }
    }

    fun save(file: File, place: SavePlace) {
        model.copyTo(file, place, file.name) { file.parentFile?.deleteRecursively() }
    }

    fun share(code: Barcode, content: String, picture: Bitmap) =
        write(code, content, picture, false, { model.app.sharing(null) }) { model.shareFiles(listOf(it)) }

    fun print(context: Context, code: Barcode, content: String, picture: Bitmap) = write(code, content, picture, false) {
        if (!printPhoto(context, it, tr(R.string.codes_note_title, CodeMaking.label(code)), PhotoShape(picture.width, picture.height, 1)))
            model.say(UiText(R.string.document_no_app))
    }

    /** Una nota nuova, col codice allegato. */
    fun note(code: Barcode, content: String, picture: Bitmap) = write(code, content, picture, false) { file ->
        model.viewModelScope.launch {
            if (model.closed(model.folder) && !model.app.lock.ask()) return@launch
            model.task {
                val library = model.app.library
                val id = withContext(Dispatchers.IO) {
                    library.create(tr(R.string.codes_note_title, CodeMaking.label(code)), model.folder).also { id ->
                        try {
                            file.inputStream().use { library.addAttachment(id, it, tr(R.string.codes_note_title, CodeMaking.label(code)) + ".png", "image/png") }
                        } catch (e: Exception) {
                            library.delete(id)
                            throw e
                        } finally {
                            file.parentFile?.deleteRecursively()
                        }
                    }
                }
                model.app.changed()
                model.codes.close()
                model.show(id)
            }
        }
    }

    companion object {
        // quanto è largo almeno il disegno, in punti
        private const val WIDE = 1024

        private fun scale(width: Int) = maxOf(1, (WIDE + width - 1) / width)

        /** Nero su bianco, ogni quadretto un numero intero di punti: niente sfumature ai bordi. */
        fun bitmap(modules: Modules, code: Barcode): Bitmap {
            val width = modules.width + 2 * code.quiet
            val height = modules.height * code.rowHeight + 2 * code.quiet
            val scale = scale(width)
            val picture = Bitmap.createBitmap(width * scale, height * scale, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            canvas.drawColor(Color.WHITE)
            val ink = Paint().apply { color = Color.BLACK }
            for (y in 0 until modules.height) for (x in 0 until modules.width) if (modules[x, y]) {
                val left = ((x + code.quiet) * scale).toFloat()
                val top = ((y * code.rowHeight + code.quiet) * scale).toFloat()
                canvas.drawRect(left, top, left + scale, top + code.rowHeight * scale, ink)
            }
            return picture
        }

        /** Il disegno dei biglietti, con le misure che servono a un file da solo. */
        fun svg(code: Barcode, content: String): String {
            val drawn = checkNotNull(code.svg(checkNotNull(CodeMaking.bytes(code, content))))
            val (width, height) = checkNotNull(Regex("viewBox=\"0 0 (\\d+) (\\d+)\"").find(drawn)).destructured.toList().map { it.toInt() }
            val scale = scale(width)
            return drawn.replaceFirst("<svg ", "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${width * scale}\" height=\"${height * scale}\" ")
        }
    }
}
