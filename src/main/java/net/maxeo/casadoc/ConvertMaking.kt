package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.convert.ConvertOptions
import net.maxeo.casadoc.convert.ConvertRun
import net.maxeo.casadoc.convert.Converted
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.files.WindowJobs
import java.io.File
import java.util.concurrent.CancellationException

/** «Converti»: i file scelti e com'è andata. La conversione la porta avanti [FileJobs], anche se intanto si va altrove. */
class ConvertMaking(private val app: CasadocApp, private val jobs: WindowJobs, private val saved: SavedStateHandle) {
    /** I file da convertire; null se non se ne sta convertendo nessuno. */
    var files by mutableStateOf(saved.get<ArrayList<String>>(FILES)?.map(::File))
        private set
    var results by mutableStateOf<List<Converted>?>(null)
        private set

    /** L'archivio che aspetta la password. */
    var locked by mutableStateOf<Asking?>(null)
        private set
    var running by mutableStateOf(false)
        private set

    /** Un archivio con la password; [wrong] se quella scritta non era giusta. */
    class Asking(val file: File, val wrong: Boolean, internal val go: (String?) -> Unit)

    // la conversione che riguarda la schermata aperta: quella di una già chiusa finisce con un avviso
    private var current: Any? = null

    fun start(files: List<File>) {
        close()
        saved[FILES] = ArrayList(files.map { it.path })
        this.files = files
    }

    fun close() {
        saved[FILES] = null
        files = null
        again()
    }

    /** Di nuovo alla scelta del formato. */
    fun again() {
        current = null
        results = null
        locked = null
        running = false
    }

    fun convert(target: Target, options: ConvertOptions) = files?.let { run(it, target, options, emptyList()) }

    /** La password scritta, o null per lasciar perdere quell'archivio. */
    fun unlock(password: String?) {
        val asking = locked ?: return
        locked = null
        asking.go(password)
    }

    private fun run(todo: List<File>, target: Target, options: ConvertOptions, before: List<Converted>) {
        if (jobs.busy) return jobs.say(UiText(R.string.files_busy))
        val mine = Any()
        current = mine
        running = true
        val label = if (todo.size == 1) UiText(R.string.convert_job_named, todo[0].name.take(40)) else UiText.plural(R.plurals.convert_job_many, todo.size, todo.size)
        jobs.start(label) { progress ->
            val done = ArrayList(before)
            val runner = ConvertRun(app)
            try {
                for ((i, file) in todo.withIndex()) try {
                    progress.step(0, 0, file.name)
                    done += runner.convert(file, target, options, progress)
                    AppLog.info("CasadocConvert", LogEvent.CONVERTED)
                } catch (e: CancellationException) {
                    if (current === mine && done.isNotEmpty()) results = done
                    throw e
                } catch (e: PasswordException) {
                    if (current !== mine) done += failed(file, e) else {
                        locked = Asking(file, e.wrong) { password ->
                            if (password != null) run(todo.drop(i), target, options.with(password), done)
                            else (done + failed(file, e)).let { if (i == todo.lastIndex) results = it else run(todo.drop(i + 1), target, options, it) }
                        }
                        return@start null
                    }
                } catch (e: Exception) {
                    AppLog.error("CasadocConvert", LogEvent.CONVERSION, e)
                    done += failed(file, e)
                }
            } finally {
                if (current === mine) running = false
            }
            if (current !== mine) return@start notice(done)
            results = done
            null
        }
    }

    private fun failed(file: File, e: Exception) = Converted(file, emptyList(), emptyList(), FileJobs.explain(e))

    private fun notice(done: List<Converted>): Notice {
        val made = done.flatMap { it.files }
        val first = made.firstOrNull() ?: return Notice(done.first().problem!!)
        val text = if (made.size == 1) UiText(R.string.convert_done_named, first.name.take(50)) else UiText.plural(R.plurals.convert_done_many, made.size, made.size)
        return Notice(text, first)
    }

    private companion object {
        const val FILES = "convertFiles"
    }
}
