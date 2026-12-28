package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.tools.PdfAccess
import net.maxeo.casadoc.pdf.tools.PdfPasswordException
import net.maxeo.casadoc.pdf.tools.PdfSource
import net.maxeo.casadoc.pdf.tools.PdfTools
import net.maxeo.casadoc.ui.files.FileJobs
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Un PDF protetto che si è aperto: [copy] è quella in chiaro, che legge solo il visore; [access] che cosa permette la [password] data. */
class UnlockedPdf(val copy: File, val password: String, val access: PdfAccess)

/** Un PDF protetto in un visore. Sta solo in memoria: se Android chiude l'app, la password si richiede. */
class PdfLock(val folder: File, known: Boolean) {
    /** Quella che si sta scrivendo. */
    var password by mutableStateOf("")

    /** Perché quella di prima non andava. */
    var problem by mutableStateOf<UiText?>(null)

    /** Perché non si apre nemmeno con la password. */
    var failed by mutableStateOf<UiText?>(null)

    /** La password c'è già, e non si chiede: è quella dell'originale di questa copia. */
    var known by mutableStateOf(known)

    /** A che punto è l'apertura, da 0 a 1; null se non si sta aprendo. */
    var fraction by mutableStateOf<Float?>(null)
    var open by mutableStateOf<UnlockedPdf?>(null)

    /** Il testo riconosciuto nelle sue pagine: degli altri PDF si conserva su disco, di questo no. */
    val recognized = ConcurrentHashMap<Int, PageText>()
    internal var job: Job? = null
    internal var progress = Progress()
}

/**
 * I PDF protetti aperti nei visori. Android fino al 14 non li apre: se ne decifra una copia, col nome a caso, nella cache privata, e si butta
 * quando il visore si chiude. Nella stessa cartella stanno gli appoggi di chi ci lavora: quello che resta di un'app caduta si butta all'avvio.
 */
class PdfLocks(private val app: CasadocApp, private val scope: CoroutineScope) {
    private val all = mutableStateMapOf<File, PdfLock>()

    /** Quelli che un visore sta mostrando adesso. */
    private val shown = HashSet<File>()

    fun of(file: File): PdfLock? = all[file]

    /** Android non apre [file]: ci vuole la password. */
    fun ask(file: File) {
        if (all[file] == null) all[file] = new(false)
    }

    private fun new(known: Boolean) = PdfLock(File(folder(), UUID.randomUUID().toString()), known)

    /** Prova ad aprirlo con la password scritta. */
    fun open(file: File) {
        val lock = all[file] ?: return
        if (lock.fraction != null || lock.open != null) return
        val password = lock.password
        lock.problem = null
        lock.fraction = 0f
        val progress = Progress { done, total, _ -> (done * 100 / total / 100f).let { if (it != lock.fraction) lock.fraction = it } }
        lock.progress = progress
        lock.job = scope.launch {
            try {
                lock.open = withContext(Dispatchers.IO) {
                    // la copia, e i pezzi d'appoggio di pdfbox
                    if (app.cacheDir.usableSpace < file.length() * 3 + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
                    PDFBoxResourceLoader.init(app)
                    lock.folder.mkdirs()
                    val copy = File(lock.folder, "${UUID.randomUUID()}.pdf")
                    UnlockedPdf(copy, password, PdfTools.read(PdfSource(file, password), copy, lock.folder, progress))
                }
                lock.password = ""
            } catch (e: PdfPasswordException) {
                lock.known = false
                lock.problem = e.text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lock.failed = FileJobs.explain(e)
            } finally {
                lock.fraction = null
            }
        }
    }

    /** [copy] è appena nata da [original] con la stessa password: si apre senza richiederla. */
    fun follow(original: File, copy: File) {
        val password = all[original]?.open?.password ?: return
        close(copy)
        all[copy] = new(true).also { it.password = password }
        open(copy)
    }

    fun show(file: File) {
        shown += file
    }

    /** Il visore di [file] se ne va: si chiude, a meno che la schermata si stia rifacendo ([turning]) o l'abbia coperta il blocco dell'app. */
    fun hide(file: File, turning: Boolean) {
        shown -= file
        if (!turning && !app.lock.covering) close(file)
    }

    /** Dopo un blocco, o una rotazione, i visori sono tornati: si chiude quello che nessuno guarda più. */
    fun tidy() = all.filter { (file, lock) -> file !in shown && lock.fraction == null }.keys.forEach(::close)

    /** Il file ha cambiato nome. */
    fun moved(before: File, now: File) {
        all.remove(before)?.let { all[now] = it }
    }

    fun close(file: File) {
        val lock = all.remove(file) ?: return
        lock.progress.cancel()
        // non prima che chi la sta scrivendo abbia smesso
        app.scope.launch(Dispatchers.IO) {
            lock.job?.join()
            lock.folder.deleteRecursively()
        }
    }

    fun closeAll() = all.keys.toList().forEach(::close)

    companion object {
        fun folder() = WorkFiles.folder("pdf-open")
    }
}
