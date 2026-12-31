package net.maxeo.casadoc

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.apps.InstalledApp
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.media.HoldSpeed
import net.maxeo.casadoc.ocr.OcrScript
import net.maxeo.casadoc.ui.intro.introPending
import java.io.File

enum class AppTheme(@StringRes val label: Int, val mode: Int) {
    SYSTEM(R.string.settings_theme_system, UiModeManager.MODE_NIGHT_AUTO), LIGHT(R.string.settings_theme_light, UiModeManager.MODE_NIGHT_NO), DARK(R.string.settings_theme_dark, UiModeManager.MODE_NIGHT_YES)
}

/** Le parti dell'app, nell'ordine della barra. */
enum class Section(@StringRes val label: Int) { DOCUMENTS(R.string.common_documents), PHONE(R.string.common_phone), APPS(R.string.common_apps), TOOLS(R.string.tools_title) }

/** L'ordine dei documenti. */
enum class DocumentSort(@StringRes val label: Int, @StringRes val up: Int, @StringRes val down: Int, val descending: Boolean) {
    NAME(R.string.common_name, R.string.common_sort_a_to_z, R.string.common_sort_z_to_a, false), CHANGED(R.string.common_last_modified, R.string.common_sort_oldest, R.string.common_sort_newest, true),
    CREATED(R.string.common_creation, R.string.common_sort_oldest, R.string.common_sort_newest, true),
    DATE(R.string.library_document_date, R.string.common_sort_oldest, R.string.common_sort_newest, true), SIZE(R.string.common_size, R.string.common_sort_smallest, R.string.common_sort_largest, true),
    LENGTH(R.string.library_recordings_length, R.string.library_sort_shortest, R.string.library_sort_longest, true), KIND(R.string.common_type, R.string.common_sort_a_to_z, R.string.common_sort_z_to_a, false)
}

/** Le scelte della pagina «Impostazioni». Le schermate le leggono direttamente: cambiandole si aggiornano da sole. */
class AppSettings(private val context: Context) {
    private val saved = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var developer by mutableStateOf(saved.getBoolean("developer", false))
        private set

    fun showDeveloper(show: Boolean) {
        developer = show
        saved.edit().putBoolean("developer", show).apply()
        if (!show) DeveloperTools.clear()
    }

    var theme by mutableStateOf(AppTheme.entries.firstOrNull { it.name == saved.getString("theme", null) } ?: AppTheme.SYSTEM)
        private set

    /** Che cosa mostra all'apertura; fino alla 0.4.1 si salvava solo se era «Telefono». */
    var start by mutableStateOf(Section.entries.firstOrNull { it.name == saved.getString("start", null) } ?: if (saved.getBoolean("startOnPhone", false)) Section.PHONE else Section.DOCUMENTS)
        private set

    /** Chiede conferma prima di mandare dei file nel cestino. */
    var confirmTrash by mutableStateOf(saved.getBoolean("confirmTrash", true))
        private set

    /** Per quanti giorni il cestino di Casadoc tiene i file; quello di Android decide da sé. */
    var keepTrash by mutableStateOf(saved.getInt("keepTrash", Trash.KEEP_DAYS))
        private set

    /** I file aperti da un'altra app con «Apri con» finiscono anche fra i documenti. */
    var keepOpened by mutableStateOf(saved.getBoolean("keepOpened", false))
        private set

    /** In cima a Documenti ci sono gli ultimi file aperti; se no non si ricordano nemmeno. */
    var recentFiles by mutableStateOf(saved.getBoolean("recentFiles", true))
        private set

    /** Una volta al giorno si chiede se c'è una versione nuova ([net.maxeo.casadoc.updates.Updates]). */
    var updates by mutableStateOf(saved.getBoolean("updates", true))
        private set

    /** Fra le versioni nuove anche le beta, per chi non ha l'app dal Play Store. */
    var updateBeta by mutableStateOf(saved.getBoolean("updateBeta", false))
        private set

    /** Dopo quanti giorni senza aprirla un'app conta come non usata. */
    var unusedDays by mutableStateOf(saved.getInt("unusedDays", InstalledApp.UNUSED_DAYS))
        private set

    /** L'archivio che si crea con un tocco. */
    var quickFormat by mutableStateOf(ArchiveFormat.entries.firstOrNull { it.name == saved.getString("quickFormat", null) } ?: ArchiveFormat.ZIP)
        private set

    /** I PDF scorrono dall'alto in basso; se no si sfogliano di lato, una pagina alla volta. */
    var pdfDown by mutableStateOf(saved.getBoolean("pdfDown", true))
        private set

    /** Le pagine dei PDF che sono immagini si riconoscono da sole all'apertura; se no solo quando lo si chiede. */
    var readScans by mutableStateOf(saved.getBoolean("readScans", true))
        private set

    /** Le scritture da riconoscere accese a mano, oltre a quelle delle lingue in uso. */
    var ocrExtra by mutableStateOf(saved.getStringSet("ocrExtra", null).orEmpty().mapNotNull { n -> OcrScript.entries.firstOrNull { it.name == n } }.toSet())
        private set

    /** Quelle delle lingue dell'app e del telefono. */
    val ocrOwn get() = OcrScript.wanted(AppLanguage.used(context), emptySet())
    val ocrScripts get() = OcrScript.wanted(AppLanguage.used(context), ocrExtra)

    /** I video ripartono da dove si era rimasti. */
    var resumeVideo by mutableStateOf(saved.getBoolean("resumeVideo", true))
        private set

    /** I secondi che si saltano nei video. */
    var videoJump by mutableStateOf(saved.getInt("videoJump", 10))
        private set

    /** La velocità appena si tiene premuto un video. */
    var holdSpeed by mutableStateOf(saved.getFloat("holdSpeed", HoldSpeed.START))
        private set

    /** I file Markdown si aprono coi segni, come l'ultima volta che si è scelto; se no già impaginati. */
    var markdownCode by mutableStateOf(saved.getBoolean("markdownCode", false))
        private set

    /** Quello che si legge ad alta voce si vede come solo testo, invece che sul documento. */
    var readAsText by mutableStateOf(saved.getBoolean("readAsText", false))
        private set

    /** Nel codice le righe lunghe vanno a capo. */
    var wrapCode by mutableStateOf(saved.getBoolean("wrapCode", true))
        private set

    /**
     * La presentazione è ancora da vedere. Si decide al primo avvio: ogni versione, appena aperta, crea la cartella della libreria, e se
     * c'è già l'app è stata usata prima che la presentazione esistesse. Per questo le impostazioni nascono prima della libreria.
     */
    var introPending by mutableStateOf(introPending(if (saved.contains("introPending")) saved.getBoolean("introPending", false) else null, File(context.filesDir, "library").exists()))
        private set

    init {
        // subito sul disco: dal prossimo avvio la cartella c'è comunque
        if (!saved.contains("introPending")) saved.edit().putBoolean("introPending", introPending).commit()
    }

    /** Prima di Android 12 il tema di una sola app non si può scegliere. */
    val canChooseTheme get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun choose(x: AppTheme) {
        theme = x
        saved.edit().putString("theme", x.name).apply()
        // se lo ricorda Android, e vale anche per i visori fatti di pagine web
        if (canChooseTheme) context.getSystemService(UiModeManager::class.java).setApplicationNightMode(x.mode)
    }

    fun choose(x: Section) {
        start = x
        saved.edit().putString("start", x.name).apply()
    }

    fun confirmTrash(x: Boolean) {
        confirmTrash = x
        saved.edit().putBoolean("confirmTrash", x).apply()
    }

    fun keepTrash(x: Int) {
        keepTrash = x
        saved.edit().putInt("keepTrash", x).apply()
    }

    fun keepOpened(x: Boolean) {
        keepOpened = x
        saved.edit().putBoolean("keepOpened", x).apply()
    }

    fun recentFiles(x: Boolean) {
        recentFiles = x
        saved.edit().putBoolean("recentFiles", x).apply()
    }

    fun unusedDays(x: Int) {
        unusedDays = x
        saved.edit().putInt("unusedDays", x).apply()
    }

    fun choose(x: ArchiveFormat) {
        quickFormat = x
        saved.edit().putString("quickFormat", x.name).apply()
    }

    fun pdfDown(x: Boolean) {
        pdfDown = x
        saved.edit().putBoolean("pdfDown", x).apply()
    }

    fun readScans(x: Boolean) {
        readScans = x
        saved.edit().putBoolean("readScans", x).apply()
    }

    fun ocrExtra(x: OcrScript) {
        ocrExtra = if (x in ocrExtra) ocrExtra - x else ocrExtra + x
        saved.edit().putStringSet("ocrExtra", ocrExtra.map { it.name }.toSet()).apply()
    }

    /** Da [net.maxeo.casadoc.updates.Updates.turn], che mette in programma il controllo. */
    fun updates(x: Boolean) {
        updates = x
        saved.edit().putBoolean("updates", x).apply()
    }

    /** Da [net.maxeo.casadoc.updates.Updates.beta], che le cerca subito. */
    fun updateBeta(x: Boolean) {
        updateBeta = x
        saved.edit().putBoolean("updateBeta", x).apply()
    }

    fun resumeVideo(x: Boolean) {
        resumeVideo = x
        saved.edit().putBoolean("resumeVideo", x).apply()
    }

    fun videoJump(x: Int) {
        videoJump = x
        saved.edit().putInt("videoJump", x).apply()
    }

    fun holdSpeed(x: Float) {
        holdSpeed = x
        saved.edit().putFloat("holdSpeed", x).apply()
    }

    fun markdownCode(x: Boolean) {
        markdownCode = x
        saved.edit().putBoolean("markdownCode", x).apply()
    }

    fun readAsText(x: Boolean) {
        readAsText = x
        saved.edit().putBoolean("readAsText", x).apply()
    }

    fun wrapCode(x: Boolean) {
        wrapCode = x
        saved.edit().putBoolean("wrapCode", x).apply()
    }

    fun introSeen() {
        introPending = false
        saved.edit().putBoolean("introPending", false).apply()
    }

    /** La presentazione torna da vedere, al prossimo avvio. */
    fun introAgain() {
        introPending = true
        saved.edit().putBoolean("introPending", true).apply()
    }

    /** Di [permission] si è visto un rifiuto. */
    fun refused(permission: String) = saved.getBoolean("refused:$permission", false)

    fun refused(permission: String, x: Boolean) {
        if (x != refused(permission)) saved.edit().putBoolean("refused:$permission", x).apply()
    }

    companion object {
        val JUMPS = listOf(5, 10, 15, 30)
        val TRASH_DAYS = listOf(7, 30, 90)
        val UNUSED_DAYS = listOf(30, 60, 90)
        val HOLD_SPEEDS = listOf(1.5f, 2f, 3f)
    }
}
