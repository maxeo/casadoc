package net.maxeo.casadoc.smoke

import android.Manifest
import android.os.Build
import android.os.Environment
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.developer.DeveloperTool
import net.maxeo.casadoc.developer.DeveloperTools
import org.junit.After
import org.junit.Before
import java.io.File
import java.util.UUID

/**
 * Quello che ogni prova di fumo prepara e rimette a posto: l'app chiusa, la presentazione già vista, l'accesso ai file. Si eliminano solo i
 * documenti e i file nati qui, così le prove girano anche dove c'è già qualcosa, da sole e in qualunque ordine.
 */
abstract class SmokeBase {
    internal val screen = Screen()
    internal val app = screen.app
    private val documents = ArrayList<String>()
    private val files = ArrayList<File>()
    private val folder = File(app.cacheDir, "smoke-${UUID.randomUUID()}").also { it.mkdirs() }
    private val intro = app.settings.introPending
    private val developer = app.settings.developer
    private var keptBefore = emptySet<String>()

    /** Un nome che non può esserci già. */
    internal val tag = "Prova${UUID.randomUUID().toString().take(6)}"

    @Before fun prepare() {
        keptBefore = app.library.list().map { it.id }.toSet()
        screen.close()
        giveAccess()
        introPending(false)
        // -e lowMemory true: l'opzione sviluppatore che ripete l'avviso di Android, accesa per tutta la prova
        if (InstrumentationRegistry.getArguments().getString("lowMemory") == "true") screen.instrumentation.runOnMainSync {
            app.settings.showDeveloper(true)
            DeveloperTools.set(DeveloperTool.LOW_MEMORY, true)
        }
    }

    @After fun tidy() {
        runCatching { screen.close() }
        screen.instrumentation.runOnMainSync {
            DeveloperTools.set(DeveloperTool.LOW_MEMORY, false)
            app.settings.showDeveloper(developer)
        }
        introPending(intro)
        // anche quelli nati dalle schermate, che portano il nome della prova
        documents += app.library.list().filter { it.id !in keptBefore && it.title.contains(tag) }.map { it.id }
        documents.distinct().forEach {
            app.library.delete(it)
            app.library.deleteTrashed(it)
        }
        files.forEach { it.delete() }
        folder.deleteRecursively()
    }

    /** La presentazione si decide al primo avvio dell'app: per rivederla da nuovi si rimette il valore, che da fuori non si tocca. */
    internal fun introPending(on: Boolean) = screen.instrumentation.runOnMainSync {
        app.settings.javaClass.getDeclaredMethod("setIntroPending", Boolean::class.java).apply { isAccessible = true }.invoke(app.settings, on)
        app.getSharedPreferences("settings", 0).edit().putBoolean("introPending", on).commit()
    }

    private fun giveAccess() {
        if (Build.VERSION.SDK_INT < 30) for (p in listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            screen.instrumentation.uiAutomation.grantRuntimePermission(app.packageName, p)
        } else if (!Environment.isExternalStorageManager()) {
            screen.shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
            screen.wait("l'accesso ai file") { true.takeIf { Environment.isExternalStorageManager() } }
        }
    }

    /** Mette in Documenti il file che fa [make], e dà il titolo con cui si vede nell'elenco; [more] va in fondo al nome. */
    internal fun document(extension: String, make: (File) -> File): String = document(extension, "", make)

    internal fun document(extension: String, more: String, make: (File) -> File): String {
        val id = app.library.createFile(make(File(folder, "$tag$more.$extension")), "$tag$more.$extension", null).also(documents::add)
        app.changed()
        return app.library.list().single { it.id == id }.title
    }

    /** Un file di testo in Download; [more] va in fondo al nome. */
    @Suppress("DEPRECATION")
    internal fun download(text: String, more: String = ""): File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }, "$tag$more.txt").also {
        files += it
        it.writeText(text)
    }

    /** Le voci della barra: dove c'è poco posto «Applicazioni» si chiama «App». */
    internal fun tabs(): Map<Section, String> {
        val long = Section.entries.associateWith { screen.text(it.label) }
        return if (screen.tab(long.getValue(Section.APPS), long.values.toList()) != null) long else long + (Section.APPS to screen.text(R.string.common_app))
    }

    private fun tab(section: Section) = tabs().let { screen.tab(it.getValue(section), it.values.toList()) }

    /** Aspetta di vedere la barra con [section] scelta. */
    internal fun on(section: Section) { screen.wait("la scheda $section scelta") { true.takeIf { tab(section)?.isSelected == true } } }

    internal fun go(section: Section) {
        screen.press("la scheda $section") { tab(section) }
        on(section)
    }

    /** Apre l'app su Documenti e poi il documento [title]; prima si guarda che di [color] non ce ne sia già. */
    internal fun open(title: String, color: Int? = null) {
        screen.launch()
        screen.reach(title)
        if (color != null) check(screen.share(color) < SEEN / 2) { "il colore da cercare c'è già: ${screen.share(color)}" }
        screen.press(title)
    }

    internal fun drawn(what: String, color: Int) { screen.wait("$what, col suo colore") { true.takeIf { screen.share(color) > SEEN } } }

    internal companion object {
        /** La parte di schermo che basta a dire che si è disegnato: le miniature dell'elenco ne occupano molto meno. */
        const val SEEN = 0.08f
    }
}
