package net.maxeo.casadoc.ui.apps

import net.maxeo.casadoc.ui.files.WindowJobs
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppArchiver
import net.maxeo.casadoc.apps.AppCache
import net.maxeo.casadoc.apps.AppDetails
import net.maxeo.casadoc.apps.AppExtractor
import net.maxeo.casadoc.apps.InstalledApp
import net.maxeo.casadoc.apps.InstalledApps
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.ui.files.PhoneStorage
import java.io.File
import java.util.UUID

enum class AppFilter(@StringRes val label: Int) {
    MINE(R.string.apps_filter_installed), UNUSED(R.string.apps_filter_unused), SYSTEM(R.string.apps_filter_system), DISABLED(R.string.apps_filter_disabled), ARCHIVED(R.string.apps_filter_archived);

    /** Le archiviate stanno solo nel loro; [unused] sono quelle che non si usano. */
    fun shows(a: InstalledApp, unused: Set<String>) = if (a.archived != null) this == ARCHIVED else when (this) {
        MINE -> !a.system
        UNUSED -> a.id in unused
        SYSTEM -> a.system
        DISABLED -> !a.enabled
        ARCHIVED -> false
    }

    companion object {
        /** Archiviare si può solo da Android 15. */
        fun available(archives: Boolean) = entries.filter { it != ARCHIVED || archives }
    }
}

/** L'ordine delle app; per l'ultimo uso serve l'accesso ai dati di utilizzo. */
enum class AppSort(@StringRes val label: Int, @StringRes val up: Int, @StringRes val down: Int, val descending: Boolean) {
    NAME(R.string.common_name, R.string.common_sort_a_to_z, R.string.common_sort_z_to_a, false),
    SIZE(R.string.common_size, R.string.apps_sort_smallest, R.string.apps_sort_largest, true),
    UPDATED(R.string.apps_sort_updated, R.string.apps_sort_oldest, R.string.apps_sort_newest, true),
    INSTALLED(R.string.apps_sort_installed, R.string.apps_sort_oldest, R.string.apps_sort_newest, true),
    UNUSED(R.string.apps_last_used, R.string.apps_sort_unused, R.string.apps_sort_used, false),
    CODE(R.string.apps_sort_code, R.string.apps_sort_smallest, R.string.apps_sort_largest, true),
    DATA(R.string.apps_data, R.string.apps_sort_least_data, R.string.apps_sort_most_data, true),
    CACHE(R.string.apps_cache, R.string.apps_sort_least_cache, R.string.apps_sort_most_cache, true);

    /** Vale solo con l'accesso ai dati di utilizzo. */
    val needsUsage get() = this >= UNUSED

    /** Si sceglie dal riepilogo in cima all'elenco, non dal menu. */
    val part get() = this >= CODE

    /** Quello che di un'app conta per quest'ordine: tutto lo spazio, se non è una parte. */
    fun sizeOf(a: InstalledApp): Long = when (this) {
        CODE -> a.usage?.code ?: a.apkSize
        DATA -> a.usage?.own ?: 0
        CACHE -> a.usage?.cache ?: 0
        else -> a.size
    }
}

/** Lo svuotamento della cache di tutte le app: com'era e com'è, null finché non si è ricontata. */
class CacheCleared(val before: AppCache, val after: AppCache?) {
    /** L'animazione si è già vista. */
    var shown = false
}

/** Lo stato di «Applicazioni»: l'elenco, che cosa si cerca, quella aperta. */
class AppsViewModel @JvmOverloads constructor(application: Application, private val saved: SavedStateHandle, private val viewer: Viewer? = null) : AndroidViewModel(application) {
    private val app = application as CasadocApp
    private val installed = InstalledApps(application)
    private val archiver = AppArchiver(application)
    private val settings = application.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val jobs = WindowJobs(app.files, viewer, viewModelScope)
    private val storage = PhoneStorage(application)
    private val operations = FileOperations({ Environment.getExternalStorageDirectory() })

    /** Tutte; null finché non si sono lette. */
    var all by mutableStateOf<List<InstalledApp>?>(null)
        private set

    /** Le archiviate, che non sono in [all]: negli altri conti non entrano. */
    var archived by mutableStateOf<List<InstalledApp>>(emptyList())
        private set
    var seesUsage by mutableStateOf(installed.seesUsage())
        private set

    /** Vero finché di [all] si conoscono solo gli apk e il resto sta arrivando. */
    var measuring by mutableStateOf(false)
        private set

    /** Com'è andato l'ultimo svuotamento della cache; null se non ce n'è uno da raccontare. */
    var cleared by mutableStateOf<CacheCleared?>(null)
        private set
    var query by mutableStateOf("")
    var filter by mutableStateOf(AppFilter.MINE)
    var sort by mutableStateOf(AppSort.entries.firstOrNull { it.name == settings.getString("sort", null) } ?: AppSort.NAME)
        private set
    var descending by mutableStateOf(settings.getBoolean("descending", sort.descending))
        private set

    /** L'ordine che vale: senza l'accesso ai dati di utilizzo le parti non si conoscono. */
    val order get() = if (sort.part && (!seesUsage || filter == AppFilter.ARCHIVED)) AppSort.SIZE else sort
    var selected by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Il nome del pacchetto dell'app aperta. */
    var open by mutableStateOf(saved.get<String>(OPEN))
        private set
    var details by mutableStateOf<AppDetails?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    private var loading: Job? = null

    /** Tornando sull'app: intanto si può aver tolto qualcosa o dato l'accesso ai dati di utilizzo. */
    fun load() {
        loading?.cancel()
        loading = viewModelScope.launch {
            seesUsage = installed.seesUsage()
            // spazio e uso si chiedono app per app: intanto l'elenco si vede
            if (all == null && seesUsage) {
                all = withContext(Dispatchers.IO) { installed.list(usage = false) }
                measuring = true
            }
            // dopo aver svuotato la cache cambiano solo le app che ne avevano da svuotare: l'esito non aspetta le altre
            val before = all
            cleared?.takeIf { it.after == null && it.before.shared != null && before != null }?.let { c ->
                val now = withContext(Dispatchers.IO) { before.orEmpty().map { if ((it.usage?.shared ?: 0) > 0) installed.measured(it) else it } }
                all = now
                cleared = AppCache.of(now)?.let { CacheCleared(c.before, it) }
            }
            val list = withContext(Dispatchers.IO) { installed.list() }
            val away = withContext(Dispatchers.IO) { installed.archived() }
            all = list
            archived = away
            measuring = false
            cleared?.takeIf { it.after == null }?.let { c -> cleared = AppCache.of(list)?.let { CacheCleared(c.before, it) } }
            val ids = (list + away).map { it.id }.toSet()
            selected = selected intersect ids
            open?.let { id -> if (id in ids) details = withContext(Dispatchers.IO) { installed.details(id) } else show(null) }
        }
    }

    // un'app che arriva o se ne va mentre si guarda l'elenco, per esempio quando lo store finisce di ripristinarla
    private val changes = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (all != null) load()
        }
    }

    init {
        ContextCompat.registerReceiver(app, changes, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onCleared() {
        app.unregisterReceiver(changes)
        archiver.close()
    }

    fun reload() {
        if (refreshing) return
        refreshing = true
        load()
        val job = loading
        viewModelScope.launch {
            // l'animazione si deve vedere
            delay(500)
            job?.join()
            refreshing = false
        }
    }

    /** Un altro tocco sullo stesso ordine lo inverte. */
    fun sort(x: AppSort) = arrange(x, if (x == sort) !descending else x.descending)

    fun arrange(x: AppSort, down: Boolean) {
        sort = x
        descending = down
        settings.edit().putString("sort", x.name).putBoolean("descending", down).apply()
    }

    fun shown(): List<InstalledApp>? {
        val words = query.trim()
        val unused = if (filter == AppFilter.UNUSED) unused().map { it.id }.toSet() else emptySet()
        return all?.let { it + archived }?.filter { a ->
            filter.shows(a, unused) && (words.isEmpty() || a.name.contains(words, true) || a.id.contains(words, true))
        }?.let {
            val by: Comparator<InstalledApp> = when (order) {
                AppSort.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { a -> a.name }
                AppSort.SIZE, AppSort.CODE, AppSort.DATA, AppSort.CACHE -> compareBy { a -> order.sizeOf(a) }
                AppSort.UPDATED -> compareBy { a -> a.updated }
                AppSort.INSTALLED -> compareBy { a -> a.installed }
                AppSort.UNUSED -> compareBy { a -> a.usage?.opened ?: 0 }
            }
            // fra quelle che non si usano, se non si è scelto altro, conta lo spazio
            it.sortedWith(if (filter == AppFilter.UNUSED && sort == AppSort.NAME) compareByDescending { a -> a.size } else if (descending) by.reversed() else by)
        }
    }

    val unusedDays get() = app.settings.unusedDays

    /** Quelle che non si usano da un po', dalla più grande. */
    fun unused(): List<InstalledApp> = System.currentTimeMillis().let { now -> all.orEmpty().filter { it.unused(now, unusedDays) && it.id != app.packageName }.sortedByDescending { it.size } }

    /** Va all'elenco di quelle che non si usano. */
    fun showUnused() {
        home()
        filter = AppFilter.UNUSED
    }

    /** Va all'elenco, da quella che occupa di più secondo [by]. */
    fun showLargest(by: AppSort = AppSort.SIZE) {
        home()
        arrange(by, true)
    }

    fun show(id: String?) {
        open = id
        saved[OPEN] = id
        details = null
        if (id != null) viewModelScope.launch {
            val d = withContext(Dispatchers.IO) { installed.details(id) }
            if (open == id) details = d
        }
    }

    /** Torna all'elenco com'è all'inizio. */
    fun home() {
        show(null)
        query = ""
        filter = AppFilter.MINE
        selected = emptySet()
    }

    fun toggle(id: String) {
        selected = if (id in selected) selected - id else selected + id
    }

    fun select(ids: Collection<String>) {
        selected = ids.toSet()
    }

    // ---------------------------------------------------------------- azioni

    /** Mette in Download gli apk di [apps]. */
    fun extract(apps: List<InstalledApp>) {
        selected = emptySet()
        if (!storage.granted()) return jobs.say(UiText(R.string.apps_extract_needs_access))
        val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        jobs.start(if (apps.size == 1) UiText(R.string.files_extracting, apps[0].name.take(40)) else UiText.plural(R.plurals.apps_extracting_many, apps.size, apps.size)) { progress ->
            folder.mkdirs()
            val done = apps.map { a -> operations.create(folder, nameOf(a), false) { AppExtractor.write(a.parts, it, progress) } }
            storage.scan(done)
            Notice(if (done.size == 1) UiText(R.string.apps_extracted_one, done[0].name) else UiText.plural(R.plurals.apps_extracted_many, done.size, done.size), done.first())
        }
    }

    /** Una copia da condividere. */
    fun copy(a: InstalledApp, progress: Progress): File {
        app.shareFolder().listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.deleteRecursively() }
        val folder = File(app.shareFolder(), UUID.randomUUID().toString()).also { it.mkdirs() }
        return File(folder, nameOf(a)).also { AppExtractor.write(a.parts, it, progress) }
    }

    private fun nameOf(a: InstalledApp) = AppExtractor.nameOf(a.name, a.version, a.parts.size)

    fun launch(id: String) = start(getApplication<Application>().packageManager.getLaunchIntentForPackage(id), UiText(R.string.apps_cannot_launch))

    fun openStore(id: String, store: String) = start(installed.storePage(id, store), UiText(R.string.common_no_app_for_link_short))

    /** Le app da disinstallare una dopo l'altra: per ognuna la conferma la chiede Android. */
    var leaving by mutableStateOf<List<String>>(emptyList())
        private set

    fun uninstall(ids: List<String>) {
        selected = emptySet()
        leaving = ids
    }

    /** Com'è andata con la prima di [leaving]; dicendo di no a una ci si ferma. */
    fun answered(done: Boolean) {
        // il riconteggio prende qualche secondo: quella tolta sparisce subito
        leaving.firstOrNull()?.takeIf { done }?.let { id ->
            all = all?.filter { it.id != id }
            archived = archived.filter { it.id != id }
            if (open == id) show(null)
        }
        leaving = if (done) leaving.drop(1) else emptyList()
    }

    fun refused() {
        leaving = emptyList()
        jobs.say(UiText(R.string.apps_cannot_uninstall))
    }

    /** Archivia [apps] una dopo l'altra: Android può chiedere conferma per ognuna, e dicendo di no a una ci si ferma. */
    fun archive(apps: List<InstalledApp>, done: Int = 0) {
        viewer?.let { return it.refused() }
        if (!InstalledApps.ARCHIVES) return
        selected = emptySet()
        val a = apps.getOrNull(done) ?: return jobs.say(if (apps.size == 1) UiText(R.string.apps_archived_one, apps[0].name.take(40)) else UiText.plural(R.plurals.apps_archived_many, apps.size, apps.size))
        archiver.archive(a.id) { status ->
            if (status == PackageInstaller.STATUS_SUCCESS) archive(apps, done + 1)
            else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) jobs.say(UiText(R.string.apps_archive_failed, a.name.take(40)))
            load()
        }
    }

    /** Fa riscaricare [apps] allo store che le ha installate, una dopo l'altra; l'elenco si aggiorna quando arrivano. */
    fun restore(apps: List<InstalledApp>, done: Int = 0) {
        viewer?.let { return it.refused() }
        if (!InstalledApps.ARCHIVES) return
        selected = emptySet()
        val a = apps.getOrNull(done) ?: return jobs.say(if (apps.size == 1) UiText(R.string.apps_restoring_one, apps[0].name.take(40)) else UiText.plural(R.plurals.apps_restoring_many, apps.size, apps.size))
        archiver.restore(a.id) { status ->
            when (status) {
                PackageInstaller.UNARCHIVAL_OK -> restore(apps, done + 1)
                PackageInstaller.UNARCHIVAL_ERROR_INSUFFICIENT_STORAGE -> jobs.say(UiText(R.string.common_no_space_on_phone))
                PackageInstaller.UNARCHIVAL_ERROR_NO_CONNECTIVITY -> jobs.say(UiText(R.string.apps_restore_offline, a.name.take(40)))
                PackageInstaller.UNARCHIVAL_ERROR_INSTALLER_DISABLED, PackageInstaller.UNARCHIVAL_ERROR_INSTALLER_UNINSTALLED -> jobs.say(UiText(R.string.apps_restore_store_gone, a.name.take(40)))
                else -> jobs.say(UiText(R.string.apps_restore_failed, a.name.take(40)))
            }
        }
    }

    /** Android sta per chiedere se svuotare la cache: intanto la si riconta, perché il confronto sia con adesso. */
    fun clearing() {
        cleared = null
        load()
    }

    /** Che cosa ha risposto Android; quanto si è liberato davvero si sa solo ricontando. */
    fun clearingAnswered(result: Int) {
        val before = all?.let { AppCache.of(it) }
        if (result == Activity.RESULT_CANCELED || before == null) return
        cleared = CacheCleared(before, null)
        load()
    }

    /** L'esito si è letto. */
    fun forgetCleared() {
        if (cleared?.after != null) cleared = null
    }

    fun systemPage(id: String) = start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", id, null)), UiText(R.string.apps_android_page_failed))

    fun askUsage() {
        viewer?.let { return it.refused() }
        // su alcuni telefoni si apre solo l'elenco, senza andare all'app
        val own = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", app.packageName, null))
        if (runCatching { app.startActivity(own.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) start(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), UiText(R.string.apps_android_page_failed))
    }

    private fun start(intent: Intent?, otherwise: UiText) {
        viewer?.let { return it.refused() }
        if (intent == null || runCatching { app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isFailure) jobs.say(otherwise)
    }

    private companion object {
        const val OPEN = "app"
    }
}
