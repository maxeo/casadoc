package net.maxeo.casadoc

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.tools.PageRanges
import net.maxeo.casadoc.pdf.tools.PdfPasswordException
import net.maxeo.casadoc.pdf.tools.PdfSource
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File
import java.io.IOException
import java.util.UUID

/** Il PDF [name] da cui si scelgono delle pagine; [file] è la copia fra i file della bozza. */
class PdfChoice(val name: String, val file: File) {
    /** Quante pagine ha; null finché non lo si è aperto. */
    var count by mutableStateOf<Int?>(null)
    var signed by mutableStateOf(false)

    /** Aspetta la password (o ne ha avuta una sbagliata, vedi [problem]). */
    var locked by mutableStateOf(false)

    /** Si è aperto con una password: la copia della bozza è in chiaro, come il PDF che ne uscirà. */
    var freed by mutableStateOf(false)
    var password by mutableStateOf("")
    var problem by mutableStateOf<UiText?>(null)

    /** Lo si sta leggendo o decifrando. */
    var busy by mutableStateOf(true)

    /** Le pagine scelte, scritte come «1-3, 7». */
    var pages by mutableStateOf("")

    /** Le pagine scelte, da 0; null se quello che si è scritto non va. */
    fun chosen(): List<Int>? = count?.let { PageRanges.parse(pages, it) }
}

/** «PDF» fra i modi di aggiungere pagine: copia il PDF nella bozza, lo apre, e dopo la scelta ne aggiunge le pagine. */
class PagesFromPdf(private val app: CasadocApp, private val making: PhotoPdfMaking, private val scope: CoroutineScope, private val say: (UiText) -> Unit) {
    var choice by mutableStateOf<PdfChoice?>(null)
        private set
    private var progress = Progress()

    fun open(uri: Uri, name: String) {
        close()
        val c = PdfChoice(name, making.fresh("pdf", WindowDrafts.origin(app, uri)))
        choice = c
        work(c) { step ->
            (app.contentResolver.openInputStream(uri) ?: throw IOException("$uri")).use { input ->
                c.file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        step.step(0, 0, "")
                        out.write(buffer, 0, n)
                    }
                }
            }
            read(c, step)
        }
    }

    fun unlock() {
        val c = choice?.takeIf { it.locked && !it.busy } ?: return
        c.problem = null
        work(c) { read(c, it) }
    }

    /** Aggiunge le pagine scelte in fondo alle altre. */
    fun take() {
        val c = choice ?: return
        val pages = c.chosen()?.takeIf { it.isNotEmpty() } ?: return
        choice = null
        making.addPdf(c.file, pages)
    }

    fun close() {
        val c = choice ?: return
        progress.cancel()
        choice = null
        app.scope.launch(Dispatchers.IO) { c.file.delete() }
    }

    private fun work(c: PdfChoice, block: (Progress) -> Unit) {
        val step = Progress().also { progress = it }
        c.busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block(step) }
            } catch (e: PdfPasswordException) {
                c.locked = true
                // la prima volta la si chiede e basta
                c.problem = e.text.takeIf { e.owner || e.wrong }
            } catch (e: CancellationException) {
                // chi l'ha chiuso non la aspetta più; la copia può essere stata ricreata dopo averla buttata
                withContext(Dispatchers.IO) { if (choice !== c) c.file.delete() }
            } catch (e: Exception) {
                if (choice === c) {
                    close()
                    say(FileJobs.explain(e))
                }
            } finally {
                c.busy = false
            }
        }
    }

    // un PDF protetto si decifra subito, come farà quello nuovo: così la bozza si riprende senza richiedere la password
    private fun read(c: PdfChoice, step: Progress) {
        val traits = PdfTools.traits(c.file)
        c.signed = traits.signed
        if (traits.locked) {
            if (app.cacheDir.roomLeft() < c.file.length() * 3 + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
            working { work ->
                val plain = File(work, "plain.pdf")
                PdfTools.unlock(PdfSource(c.file, c.password), plain, work, step)
                plain.copyTo(c.file, true)
            }
            c.freed = c.password.isNotEmpty()
            c.password = ""
            c.locked = false
        }
        // Android lo sa subito; quelli che non apre lui si provano con pdfbox, che dice anche perché non vanno
        val count = runCatching { PdfPages(c.file).use { it.count } }.getOrNull()?.takeIf { it > 0 } ?: working { PdfTools.pages(PdfSource(c.file), it, step) }
        step.step(1, 1, "")
        c.pages = PageRanges.format((0 until count).toList())
        c.count = count
    }

    private fun <T> working(block: (File) -> T): T {
        PDFBoxResourceLoader.init(app)
        val work = File(PdfTooling.folder(), UUID.randomUUID().toString()).also { it.mkdirs() }
        try {
            return block(work)
        } finally {
            work.deleteRecursively()
        }
    }
}
