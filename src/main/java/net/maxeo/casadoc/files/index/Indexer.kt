package net.maxeo.casadoc.files.index

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.SQLException
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop as skip
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/** Perché l'indice sta fermo. */
enum class IndexPause { BATTERY, HEAT, SPACE }

/** A che punto è l'indice: letti [done] file su [total]; [photos] sono le immagini che aspettano il caricatore. */
data class IndexState(val busy: Boolean = false, val done: Int = 0, val total: Int = 0, val photos: Int = 0, val pause: IndexPause? = null)

/** Un file che contiene quello che si cerca. */
class TextHit(val entry: FileEntry, val snippet: Snippet)

/**
 * Tiene in pari l'indice del testo dei file del telefono, se lo si è acceso: con l'app aperta, un file per volta e a bassa priorità. Le
 * immagini, che costano molto di più, quasi tutte col telefono in carica, anche ad app chiusa ([IndexJob]). Niente di quello che legge
 * finisce nei registri.
 */
class Indexer(private val app: CasadocApp) {
    private val saved = app.getSharedPreferences("index", Context.MODE_PRIVATE)
    private val storage = PhoneStorage(app)

    // fuori da ogni copia di sicurezza, anche se un giorno l'app ne facesse
    private val file = File(app.noBackupFilesDir, "index/files.db")
    private val temporaries = WorkFiles.folder("index")
    private val longPdfs = AndroidLongPdfs(app)

    /** La funzione è accesa. */
    var on by mutableStateOf(saved.getBoolean("on", false))
        private set

    /** Anche il testo nelle immagini. */
    var photos by mutableStateOf(saved.getBoolean("photos", false))
        private set

    /** Nella ricerca si guarda anche dentro i file: spegnerlo lì non butta l'indice. */
    var looking by mutableStateOf(saved.getBoolean("looking", true))
        private set

    val state = MutableStateFlow(IndexState())

    /** Cresce quando ci sono testi nuovi da cercare, al più ogni qualche secondo. */
    val revision = MutableStateFlow(0)

    // un thread solo: due letture insieme non si sovrappongono mai
    private val scope = CoroutineScope(SupervisorJob() + Executors.newSingleThreadExecutor { Thread(null, it, "index", STACK) }.asCoroutineDispatcher())

    @Volatile private var index: TextIndex? = null
    @Volatile private var visible = false
    @Volatile private var job: IndexJob.Run? = null

    /** Cambia quando quello che si sta facendo non vale più: chi legge se ne accorge e smette. */
    @Volatile private var round = 0

    /** Il telefono è cambiato: finito un file si ricomincia dal confronto. */
    @Volatile private var stale = false
    @Volatile private var queued = false

    /** Cancellato a mano: si ricomincia alla prossima apertura. */
    @Volatile private var resting = false

    /** Quante immagini si possono ancora leggere senza caricatore, da quando si è aperta l'app. */
    private var spare = SPARE_PHOTOS

    /** Da chiamare all'avvio dell'app. */
    fun attach() {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var shown = 0

            override fun onActivityStarted(activity: Activity) {
                if (shown++ > 0) return
                visible = true
                resting = false
                spare = SPARE_PHOTOS
                wake()
            }

            override fun onActivityStopped(activity: Activity) {
                // girando lo schermo la finestra nuova arriva subito dopo
                if (--shown > 0 || activity.isChangingConfigurations) return
                visible = false
                if (on) IndexJob.schedule(app, photos)
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // attaccando il caricatore ad app aperta si continua con le immagini
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = wake()
        }, IntentFilter(Intent.ACTION_POWER_CONNECTED))
        // copiati, spostati, eliminati dall'app
        scope.launch { app.files.revision.skip(1).collect { wake() } }
    }

    fun turn(x: Boolean) {
        on = x
        // l'accensione vale anche per la ricerca, che se no sembrerebbe non fare niente
        looking = true
        saved.edit().putBoolean("on", x).putBoolean("looking", true).apply()
        resting = false
        if (x) wake() else erase()
    }

    fun readPhotos(x: Boolean) {
        photos = x
        saved.edit().putBoolean("photos", x).apply()
        spare = SPARE_PHOTOS
        round++
        wake()
    }

    fun look(x: Boolean) {
        looking = x
        saved.edit().putBoolean("looking", x).apply()
    }

    /** Butta tutto; se la funzione resta accesa si rilegge dalla prossima apertura. */
    fun erase() {
        resting = true
        round++
        IndexJob.schedule(app, false)
        scope.launch { drop() }
    }

    fun size() = TextIndex.size(file)

    private fun drop() {
        index?.close()
        index = null
        if (file.exists()) TextIndex.delete(file)
        state.value = IndexState()
        revision.value++
    }

    /** Controlla che cosa è cambiato e legge quello che manca. */
    fun wake() {
        stale = true
        if (queued) return
        queued = true
        scope.launch {
            queued = false
            work()
        }
    }

    private val going get() = on && !resting && (visible || job != null)

    private fun work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        try {
            when {
                // spenta, o tolto l'accesso ai file: quello che si era letto non deve restare
                !on || !storage.granted() -> if (index != null || file.exists()) drop()
                going -> {
                    PDFBoxResourceLoader.init(app)
                    temporaries.mkdirs()
                    while (going && pass());
                }
            }
        } catch (e: CancellationException) {
            // si è smesso a metà: alla prossima si riprende da qui
        } catch (e: SQLException) {
            // disco pieno o indice rovinato: è solo una copia, si rifà
            if (e is SQLiteDatabaseCorruptException) drop()
        } catch (e: Exception) {
            // l'indice non è mai un motivo per far cadere l'app: si riprova la prossima volta
        } catch (e: OutOfMemoryError) {
        } finally {
            temporaries.deleteRecursively()
            state.value = state.value.copy(busy = false)
            job?.let { it.done(state.value.photos > 0) }
            job = null
        }
    }

    private fun open() = index ?: (try {
        TextIndex(file)
    } catch (e: SQLException) {
        TextIndex.delete(file)
        TextIndex(file)
    }).also {
        it.recover(harmlessExit())
        index = it
    }

    /** L'ultima volta l'app non è caduta: l'ha chiusa qualcuno, o Android per fare posto. Prima di Android 11 non si può sapere. */
    private fun harmlessExit(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val last = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull() ?: return true
        return last.reason !in setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
    }

    /** Un confronto e la lettura di quello che manca; vero se intanto il telefono è cambiato e va rifatto. */
    private fun pass(): Boolean {
        val mine = round
        val withPhotos = photos
        val check = { if (round != mine || !going) throw CancellationException() }
        stale = false
        val index = open()
        val begun = System.nanoTime()
        if (state.value.total == 0) state.value = state.value.copy(busy = true)
        val roots = storage.volumes().map { it.root }
        val found = ArrayList<Found>()
        for (root in roots) IndexScan.walk(root, withPhotos, check) { found += it }
        val known = index.known()
        val changes = IndexScan.compare(found, known, roots, withPhotos)
        if (changes.moved.isNotEmpty()) index.move(changes.moved)
        if (changes.gone.isNotEmpty()) index.remove(changes.gone)
        var refreshed = System.nanoTime()
        revision.value++

        // una scansione già vista costa come le foto
        val (images, documents) = changes.read.partition { f -> f.photo || known[f.path]?.let { it.state == Known.State.SCANNED && it.size == f.size && it.modified == f.modified } == true }
        val queue = if (visible) documents + images else images
        var next = 0
        fun show(pause: IndexPause? = null, busy: Boolean = true) {
            state.value = IndexState(busy, changes.total - changes.read.size + next, changes.total, images.size - (next - (queue.size - images.size)).coerceAtLeast(0), pause)
        }
        val recognizer = if (withPhotos) lazy { ImageReader(app) } else null
        try {
            while (next < queue.size) {
                val image = next >= queue.size - images.size
                val charging = charging()
                if (image && !charging && spare <= 0) break
                rest(check) { show(it) }
                show()
                // le pagine di una scansione nuova aspettano il loro turno, con le altre immagini
                if (read(index, queue[next], if (image || charging) recognizer else null, check) && withPhotos) stale = true
                if (image && !charging) spare--
                next++
                val now = System.nanoTime()
                if (now - refreshed > REFRESH) {
                    refreshed = now
                    revision.value++
                }
                // il confronto costa qualche secondo con tanti file: non a ogni modifica
                if (stale && now - begun > AGAIN) return true
            }
        } finally {
            if (recognizer?.isInitialized() == true) recognizer.value.close()
            revision.value++
        }
        show(busy = false)
        return stale
    }

    /** Vero se il file ha pagine da riconoscere, e non lo si è fatto. */
    private fun read(index: TextIndex, f: Found, recognizer: Lazy<ImageReader>?, check: () -> Unit): Boolean {
        val id = index.start(f)
        val from = System.nanoTime()
        val text = try {
            FileTexts.read(File(f.path), temporaries, recognizer?.value, longPdfs, check)
        } catch (e: CancellationException) {
            index.remove(listOf(id))
            throw e
        } catch (e: Exception) {
            // rovinato, protetto, sparito: gli altri si leggono lo stesso
            null
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: StackOverflowError) {
            null
        }
        index.finish(id, text)
        // un respiro, perché chi sta usando l'app non se ne accorga
        if (visible) Thread.sleep(((System.nanoTime() - from) / 4_000_000).coerceAtMost(200))
        return text?.scanned == true
    }

    /** Aspetta finché il telefono non è in condizione di lavorare, e finché l'app non ha finito di copiare o spostare. */
    private fun rest(check: () -> Unit, show: (IndexPause?) -> Unit) {
        while (true) {
            check()
            val pause = pause()
            if (pause == null && app.files.state.value == null) return
            if (pause != null) show(pause)
            // a pezzi corti, per accorgersi subito se si esce
            repeat(if (pause != null) 20 else 1) {
                Thread.sleep(500)
                check()
            }
        }
    }

    private fun pause(): IndexPause? {
        val power = app.getSystemService(PowerManager::class.java)
        return when {
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> IndexPause.HEAT
            !charging() && (power.isPowerSaveMode || app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..LOW_BATTERY) -> IndexPause.BATTERY
            file.parentFile!!.usableSpace < FREE_SPACE -> IndexPause.SPACE
            else -> null
        }
    }

    private fun charging() = app.getSystemService(BatteryManager::class.java).isCharging

    // ---------------------------------------------------------------- lavoro in carica

    internal fun begin(run: IndexJob.Run) {
        job = run
        wake()
    }

    internal fun end(run: IndexJob.Run) {
        if (job === run) job = null
    }

    // ---------------------------------------------------------------- ricerca

    /** Se cercando si guarda anche dentro i file. */
    val searching get() = on && looking

    /** I file sotto [root] che contengono tutte le parole di [query], dai più recenti. Bloccante. */
    fun find(root: File, query: String, category: Category?, check: () -> Unit): List<TextHit> {
        val index = index ?: return emptyList()
        val match = IndexQuery.match(query) ?: return emptyList()
        return try {
            index.find(match, root, MAX_HITS) { category == null || Category.of(it.substringAfterLast('/')) == category }.mapNotNull { (id, path) ->
                check()
                val f = File(path)
                if (f.isFile) index.snippet(id, match)?.let { TextHit(FileEntry.quick(f), it) } else null
            }
        } catch (e: SQLException) {
            emptyList()
        } catch (e: IllegalStateException) {
            // l'indice si è chiuso in quel momento; anche una ricerca annullata passa di qui
            if (e is CancellationException) throw e
            emptyList()
        }
    }

    private companion object {
        const val STACK = 4L shl 20
        const val SPARE_PHOTOS = 20
        const val LOW_BATTERY = 20
        const val FREE_SPACE = 500_000_000L
        const val MAX_HITS = 200
        const val REFRESH = 3_000_000_000L
        const val AGAIN = 15_000_000_000L
    }
}
