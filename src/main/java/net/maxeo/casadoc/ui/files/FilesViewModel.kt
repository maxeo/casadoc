package net.maxeo.casadoc.ui.files

import android.app.Application
import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.Duplicates
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileSearch
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.Space
import net.maxeo.casadoc.files.SpaceScan
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.files.TrashPart
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.ui.Notice
import java.io.File
import java.io.IOException

/**
 * Lo stato di «Telefono»: dove ci si trova, che cosa c'è, che cosa si è scelto. Le operazioni lunghe le fa [FileJobs]. Con [choice] è lo
 * stato del selettore di file: si vedono solo quelli adatti, e quello che si è scelto resta anche cambiando posto.
 */
class FilesViewModel @JvmOverloads constructor(application: Application, private val saved: SavedStateHandle, val choice: Choosing? = null) : AndroidViewModel(application) {
    private val app = application as CasadocApp
    val jobs = app.files
    private val storage = PhoneStorage(application)
    private val own = application.getSharedPreferences("files", Context.MODE_PRIVATE)
    private val settings = choice?.settings ?: own

    var granted by mutableStateOf(storage.granted())
        private set
    var place by mutableStateOf(choice?.start ?: saved.get<String>(FOLDER)?.let { Place.Folder(File(it)) } ?: Place.Home)
        private set
    var home by mutableStateOf<PhoneHome?>(null)
        private set

    var cleanup by mutableStateOf<CleanupHome?>(null)
        private set
    var space by mutableStateOf<Space?>(null)
        private set

    /** I file del posto in cui ci si trova; null finché non si sono letti. */
    var entries by mutableStateOf<List<FileEntry>?>(null)
        private set

    /** Per ora [entries] ha solo i primi file: gli altri stanno arrivando. */
    var partial by mutableStateOf(false)
        private set

    /** Sta contando quanto occupano le cartelle, per metterle in ordine. */
    var weighing by mutableStateOf(false)
        private set
    private val seen = LruCache<Triple<File, SortOrder, Boolean>, List<FileEntry>>(8)

    /** Perché la cartella non si legge. */
    var problem by mutableStateOf<UiText?>(null)
        private set
    var groups by mutableStateOf<List<Duplicates>?>(null)
        private set
    var trashed by mutableStateOf<List<TrashItem>?>(null)
        private set

    /** La parte del cestino che si sta guardando; null è tutto. */
    var trashPart by mutableStateOf<TrashPart?>(null)
        private set
    val trashShown get() = trashed?.filter { trashPart?.holds(it) != false }

    /** Una ricerca lunga in corso: quanti file ha visto o che cosa sta leggendo. */
    var looking by mutableStateOf<FileJob?>(null)
        private set

    var selected by mutableStateOf(choice?.picked.orEmpty())
        private set
    var clipboard by mutableStateOf<Clipboard?>(null)
        private set
    var locked by mutableStateOf<Locked?>(null)

    // scegliendo si cerca quasi sempre qualcosa di recente
    var order by mutableStateOf(SortOrder(SortBy.entries.firstOrNull { it.name == settings.getString("order", null) } ?: if (choice == null) SortBy.NAME else SortBy.DATE, settings.getBoolean("descending", choice != null), settings.getBoolean("foldersFirst", true)))
        private set
    var grid by mutableStateOf(settings.getBoolean("grid", choice?.request?.kind?.media == true))
        private set
    var hidden by mutableStateOf(settings.getBoolean("hidden", false))
        private set

    /** La cartella in cui i file nascosti si vedono anche se di solito no. */
    private var uncovered by mutableStateOf<File?>(null)
    val hiddenShown get() = hidden || uncovered != null && (place as? Place.Folder)?.file == uncovered

    /** Quanti file nascosti ci sono in una cartella che altrimenti sembrerebbe vuota. */
    var covered by mutableIntStateOf(0)
        private set
    var favorites by mutableStateOf(own.getString("favorites", "").orEmpty().split('\n').filter { it.isNotEmpty() })
        private set

    var query by mutableStateOf("")
        private set
    var filter by mutableStateOf<Category?>(null)
        private set

    /** Dove si era arrivati a scorrere in ogni cartella: tornando indietro ci si ritrova lì. */
    val scrolls = HashMap<Place, Pair<Int, Int>>()

    private var loading: Job? = null
    private var finding: Progress? = null
    private var observer: FolderObserver? = null
    private var stirred: Job? = null

    @Volatile private var volumes: List<Volume> = emptyList()
    private val operations = FileOperations(::volumeOf)

    init {
        viewModelScope.launch { jobs.revision.drop(1).collectLatest { refresh() } }
        // un documento eliminato arriva nel cestino
        viewModelScope.launch { getApplication<CasadocApp>().revision.drop(1).collectLatest { if (place == Place.Home || place == Place.Bin || place == Place.Cleanup) refresh() } }
        if (granted) enter()
    }

    // ---------------------------------------------------------------- permesso e memorie

    /** Tornando sull'app: il permesso può essere appena arrivato, e intanto altri possono aver cambiato i file. */
    fun resumed() {
        val now = storage.granted()
        val arrived = now && !granted
        granted = now
        if (arrived) enter() else refresh()
    }

    private fun enter() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                volumes = storage.volumes()
                if (choice == null) for (v in volumes) {
                    if (jobs.state.value == null) FileOperations.clean(v.root)
                    Trash(v.root).tidy(getApplication<CasadocApp>().settings.keepTrash)
                }
            }
            choice?.let { it.places = withContext(Dispatchers.IO) { it.read(volumes, storage.primary, favorites) } }
            load()
        }
    }

    /** La cima della memoria in cui sta [file]. */
    fun volumeOf(file: File): File = volumes.map { it.root }.filter { file.startsWith(it) }.maxByOrNull { it.path.length } ?: storage.primary

    /** La cartella di un file come si legge: «DCIM/Camera», o il nome della memoria. */
    fun pathText(e: FileEntry): String = e.file.parentFile?.let { parent ->
        val top = volumeOf(parent)
        val inside = parent.path.removePrefix(top.path).trim('/')
        listOfNotNull(volumeName(top).takeIf { top != storage.primary || inside.isEmpty() }, inside.takeIf { it.isNotEmpty() }).joinToString("/")
    }.orEmpty()

    fun volumeName(root: File) = volumes.firstOrNull { it.root == root }?.name?.toString() ?: root.name

    // ---------------------------------------------------------------- dove ci si trova

    fun go(to: Place) {
        if (to == place) return
        scrolls.remove(to)
        move(to)
    }

    /** Apre il cestino, già su [part] se c'è. */
    fun openTrash(part: TrashPart?) {
        go(Place.Bin)
        showTrash(part)
    }

    /** Mostra solo [part], o tutto. */
    fun showTrash(part: TrashPart?) {
        trashPart = part
        selected = emptySet()
    }

    /** Va a una delle proposte di «Pulizia»: tornando indietro si ritrova quella pagina. */
    fun clean(to: Place) {
        go(to)
        cleaning = true
    }

    private var cleaning = false

    /** Torna in una cartella di sopra, dove si era arrivati a scorrere. */
    fun up(to: File) = move(Place.Folder(to))

    /** Apre la cartella di [file], già scelto; se è nascosto, lì i nascosti si vedono. */
    fun reveal(file: File) {
        val folder = file.parentFile ?: return
        if (file.name.startsWith('.')) uncovered = folder
        go(Place.Folder(folder))
        selected = setOf(file.path)
    }

    /** «Telefono» è la parte sullo schermo. */
    var onScreen = false

    /** Da un avviso si sta andando a un file: si passa a «Telefono». */
    var arriving by mutableStateOf(false)

    /** Vero se la cartella di [file] si può aprire e non è quella che si sta guardando. */
    fun canVisit(file: File) = storage.granted() && !(onScreen && (place as? Place.Folder)?.file == file.parentFile)

    /** Come [reveal], da qualunque parte dell'app. */
    fun visit(file: File) {
        // lì ci si può essere già stati, prima che il file ci fosse
        place.takeIf { it is Place.Folder && it.file == file.parentFile }?.let {
            scrolls.remove(it)
            move(it)
        }
        reveal(file)
        arriving = true
    }

    private fun move(to: Place) {
        if (to is Place.Search && place !is Place.Search) {
            query = ""
            filter = null
        }
        choice?.moved(place, to, (to as? Place.Folder)?.let { volumeOf(it.file) })
        cleaning = false
        partial = false
        place = to
        saved[FOLDER] = (to as? Place.Folder)?.file?.path
        if (choice == null) selected = emptySet()
        entries = null
        groups = null
        trashed = null
        trashPart = null
        problem = null
        load()
    }

    /** Nel selettore: apre un accesso rapido, da cui «indietro» non torna più su. */
    fun enter(quick: Place) {
        if (quick is Place.Folder) choice?.trail?.base = quick.file
        go(quick)
    }

    fun back() {
        if (choice != null) {
            choice.trail.up(place)?.let(::move)
            return
        }
        if (selected.isNotEmpty()) {
            selected = emptySet()
            return
        }
        when (val p = place) {
            is Place.Folder -> {
                val top = volumeOf(p.file)
                move(if (cleaning) Place.Cleanup else if (p.file == top || p.file.parentFile == null || !p.file.startsWith(top)) Place.Home else Place.Folder(p.file.parentFile!!))
            }
            is Place.Search -> move(Place.Folder(p.root))
            else -> move(if (cleaning) Place.Cleanup else Place.Home)
        }
    }

    /** Rilegge dopo una modifica; i giri lunghi non si rifanno: si toglie quello che non c'è più. */
    private fun refresh() {
        if (!readable) return
        when (place) {
            Place.Largest, Place.Same, is Place.Search -> {
                val before = entries
                val same = groups
                if (looking != null || before == null && same == null) return
                viewModelScope.launch {
                    val (e, g) = withContext(Dispatchers.IO) {
                        before?.filter { it.file.exists() } to same?.map { Duplicates(it.sha256, it.files.filter(::unchanged)) }?.filter { it.files.size > 1 }
                    }
                    // intanto si può essere andati altrove
                    if (entries === before && groups === same) {
                        entries = e
                        groups = g
                        keepSelected()
                        // se l'originale è sparito fra le copie scelte ce ne deve restare una
                        g?.forEach { d -> if (d.files.all { it.path in selected }) selected = selected - d.files.first().path }
                    }
                }
            }
            else -> load()
        }
    }

    // un file cambiato dopo il confronto non è più una copia
    private fun unchanged(e: FileEntry) = FileEntry.of(e.file).let { it.size == e.size && it.modified / 1000 == e.modified / 1000 } && e.file.exists()

    private fun keepSelected() {
        if (choice != null) return
        val here = (entries.orEmpty().asSequence() + groups.orEmpty().asSequence().flatMap { it.files }).map { it.path }.toSet()
        selected = selected.filter { it in here || trashed?.any { t -> t.id == it } == true }.toSet()
    }

    /** Si sta ricaricando perché lo si è chiesto trascinando. */
    var refreshing by mutableStateOf(false)
        private set

    /** I giri lunghi su tutta la memoria non si rifanno trascinando. */
    val canReload get() = place != Place.Largest && place != Place.Same && place !is Place.Search

    fun reload() {
        if (refreshing) return
        refreshing = true
        load()
        val job = loading
        viewModelScope.launch {
            // una cartella si rilegge in un attimo: l'animazione si deve vedere
            delay(500)
            job?.join()
            refreshing = false
        }
    }

    // senza l'accesso ai file si legge solo il cestino, coi documenti eliminati
    private val readable get() = granted || place == Place.Bin

    // nel selettore solo i file adatti
    private fun fitting(all: List<FileEntry>) = if (choice == null) all else all.filter(choice.request.kind::shows)

    private fun load() {
        if (!readable) return
        loading?.cancel()
        finding?.cancel()
        looking = null
        weighing = false
        observe((place as? Place.Folder)?.file)
        val p = place
        loading = viewModelScope.launch {
            try {
                when (p) {
                    Place.Home -> home = withContext(Dispatchers.IO) { readHome() }
                    is Place.Folder -> {
                        val shown = hiddenShown
                        val key = Triple(p.file, order, shown)
                        // una cartella già vista ricompare subito, e intanto si rilegge
                        if (entries == null) entries = seen[key]
                        // le cartelle già misurate tengono la loro misura finché non si ricontano
                        val weights = if (order.by == SortBy.SIZE) entries.orEmpty().filter { it.folder && it.size > 0 }.associate { it.path to it.size } else emptyMap()
                        val all = async(Dispatchers.IO) {
                            val list = FileList.list(p.file, order, shown)?.let(::fitting)
                            when {
                                list == null -> null
                                order.by == SortBy.ADDED -> storage.added(p.file).let { arrivals -> FileList.sort(list.map { it.copy(added = arrivals[it.path] ?: 0) }, order) }
                                weights.isNotEmpty() -> FileList.sort(list.map { it.copy(size = weights[it.path] ?: it.size) }, order)
                                else -> list
                            }
                        }
                        if (entries == null) {
                            withTimeoutOrNull(150) { all.join() }
                            if (!all.isCompleted) {
                                val from = selected.singleOrNull()?.let(::File)
                                val some = withContext(Dispatchers.IO) { fitting(storage.first(p.file, order, shown, from, 120)) }
                                if (some.isNotEmpty() && !all.isCompleted) {
                                    partial = true
                                    entries = some
                                }
                            }
                        }
                        val (list, others) = withContext(Dispatchers.IO) {
                            val list = all.await()
                            list to if (shown || list?.isEmpty() != true) 0 else fitting(FileList.list(p.file, order, true).orEmpty()).size
                        }
                        covered = others
                        problem = if (list != null) null else if (FileTree.isReserved(p.file)) RESERVED else if (p.file.exists()) UiText(R.string.files_folder_unreadable) else UiText(R.string.files_folder_gone)
                        entries = list.orEmpty()
                        partial = false
                        if (list != null) seen.put(key, list)
                        if (order.by == SortBy.SIZE && list != null && list.any { it.folder }) {
                            weighing = true
                            val weighed = withContext(Dispatchers.IO) { FileList.sort(list.map { if (it.folder) it.copy(size = weigh(it.file) { ensureActive() }) else it }, order) }
                            weighing = false
                            entries = weighed
                            seen.put(key, weighed)
                        }
                    }
                    is Place.Kind -> entries = withContext(Dispatchers.IO) { storage.of(p.category).let { if (choice == null) it else FileList.sort(it, order) } }
                    Place.Recent -> entries = withContext(Dispatchers.IO) { if (choice == null) storage.recent() else storage.recent(100, choice.request.kind::accepts) }
                    Place.Bin -> {
                        val all = withContext(Dispatchers.IO) { bin().sortedByDescending { it.deleted } }
                        // le cartelle grandi si misurano con calma: intanto l'elenco c'è già
                        if (trashed == null) trashed = all
                        weighing = all.any { it.entry.folder && it.document == null }
                        trashed = withContext(Dispatchers.IO) { weighed(all) { ensureActive() } }
                        weighing = false
                        // svuotata la parte che si guardava si torna a tutto
                        if (trashShown.isNullOrEmpty()) trashPart = null
                    }
                    is Place.Old -> entries = withContext(Dispatchers.IO) { storage.old(p.kind) }
                    Place.Cleanup -> cleanup = withContext(Dispatchers.IO) {
                        fun amount(all: List<FileEntry>) = Amount(all.size, all.sumOf { it.size })
                        CleanupHome(amount(weighed(bin()) { ensureActive() }.map { it.entry }), OldFiles.entries.associateWith { amount(storage.old(it)) }, storage.volumes().first().let { it.total - it.free }, storage.system())
                    }.also {
                        // il giro lungo riempie il resto della pagina quando finisce
                        cleanup = it
                        space = long { progress -> SpaceScan.of(volumes.take(1).map { v -> v.root }, 6, progress) }
                    }
                    Place.Largest -> entries = long { FileSearch.largest(volumes.map { v -> v.root }, 100, it) }
                    Place.Same -> groups = long { FileSearch.duplicates(volumes.map { v -> v.root }, it) }
                    is Place.Search -> find(p.root)
                }
                keepSelected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = FileJobs.explain(e)
                if (choice == null) jobs.say(why) else choice.notice = why
            }
        }
    }

    private fun weigh(folder: File, step: () -> Unit) = try {
        FileTree.measure(folder, step = step).bytes
    } catch (e: IOException) {
        0
    }

    private fun readHome(): PhoneHome {
        volumes = storage.volumes()
        return PhoneHome(volumes, storage.shortcuts(), favorites.map(::File).filter { it.exists() }.map(FileEntry::of), storage.recent(), bin().size)
    }

    val trashDays get() = getApplication<CasadocApp>().settings.keepTrash

    private fun bin() = (if (storage.granted()) volumes.flatMap { Trash(it.root).list() } + storage.trashed() else emptyList()) + getApplication<CasadocApp>().library.trashed().map { d ->
        val folder = d.documents != null
        val file = File(File(d.from), d.title.replace('/', '-') + if (folder || d.file) "" else ".casadoc")
        TrashItem(File("documents", d.id), file, file, d.deleted, document = d.id, entry = FileEntry(file, folder, d.size, d.deleted), documents = d.documents)
    }

    // un elenco non dice quanto pesano le cartelle; quelle dei documenti si sanno già
    private fun weighed(all: List<TrashItem>, step: () -> Unit) = all.map {
        if (!it.entry.folder || it.document != null) it else TrashItem(it.home, it.file, it.origin, it.deleted, it.uri, it.document, it.entry.copy(size = weigh(it.file, step)), it.documents)
    }

    // un giro su tutta la memoria: si ferma andando via
    private suspend fun <T> long(block: (Progress) -> T): T {
        var shown = 0L
        val own = Progress { done, total, name ->
            val now = System.nanoTime()
            if (now - shown > 200_000_000) {
                shown = now
                looking = FileJob(UiText.plain(""), name, done, total)
            }
        }
        finding = own
        looking = FileJob(UiText.plain(""))
        try {
            return withContext(Dispatchers.IO) { block(own) }
        } finally {
            own.cancel()
            if (finding === own) looking = null
        }
    }

    private fun observe(folder: File?) {
        observer?.stopWatching()
        observer = if (folder == null || !granted) null else FolderObserver(folder) {
            viewModelScope.launch {
                // tante modifiche in fila sono una rilettura sola
                if (stirred?.isActive == true) return@launch
                stirred = viewModelScope.launch {
                    delay(400)
                    // se i file arrivano di continuo, annullando quella in corso non si finirebbe mai
                    loading?.join()
                    if ((place as? Place.Folder)?.file == folder) load()
                }
            }
        }.also { it.startWatching() }
    }

    override fun onCleared() {
        observer?.stopWatching()
        finding?.cancel()
    }

    // ---------------------------------------------------------------- ricerca

    fun search(text: String, category: Category? = filter) {
        query = text
        filter = category
        if (choice == null) selected = emptySet()
        load()
    }

    private suspend fun find(root: File) {
        if (query.isBlank() && filter == null) {
            entries = null
            return
        }
        entries = emptyList()
        delay(250)
        val found = ArrayList<FileEntry>()
        var shown = 0L
        var enough = false
        try {
            long { progress ->
                FileSearch.find(root, query, filter, hidden, progress) {
                    if (choice == null || choice.request.kind.shows(it)) found += it
                    val now = System.nanoTime()
                    if (now - shown > 300_000_000) {
                        shown = now
                        val some = found.toList()
                        viewModelScope.launch { if (finding === progress && looking != null) entries = some }
                    }
                    // oltre, l'elenco non serve più a trovare niente
                    if (found.size >= MAX_FOUND) {
                        enough = true
                        progress.cancel()
                    }
                }
            }
        } catch (e: CancellationException) {
            if (!enough) throw e
        }
        entries = withContext(Dispatchers.Default) { FileList.sort(found, order) }
    }

    // ---------------------------------------------------------------- come si vede

    /** Un altro tocco sullo stesso ordine lo inverte. */
    fun sort(by: SortBy) = arrange(if (order.by == by) order.copy(descending = !order.descending) else order.copy(by = by, descending = by == SortBy.DATE || by == SortBy.ADDED || by == SortBy.SIZE))

    fun arrange(x: SortOrder) {
        order = x
        settings.edit().putString("order", x.by.name).putBoolean("descending", x.descending).putBoolean("foldersFirst", x.foldersFirst).apply()
        // queste cose l'elenco non le ha ancora
        if (place is Place.Folder && (x.by == SortBy.ADDED || x.by == SortBy.SIZE)) load()
        val here = entries ?: return
        if (place is Place.Folder || place is Place.Search || choice != null && place is Place.Kind) entries = FileList.sort(here, order)
    }

    fun toggleGrid() {
        grid = !grid
        settings.edit().putBoolean("grid", grid).apply()
    }

    /** Mostra i file nascosti solo nella cartella in cui ci si trova. */
    fun uncover() {
        uncovered = (place as? Place.Folder)?.file
        load()
    }

    /** Dal menu di una cartella: conta quello che si vede lì. */
    fun toggleHiddenHere() {
        if (hidden || !hiddenShown) return toggleHidden()
        uncovered = null
        load()
    }

    fun toggleHidden() {
        hidden = !hidden
        uncovered = null
        settings.edit().putBoolean("hidden", hidden).apply()
        load()
    }

    private fun favorites(all: List<String>) {
        favorites = all
        own.edit().putString("favorites", all.joinToString("\n")).apply()
    }

    fun toggleFavorites(files: List<File>) {
        val paths = files.map { it.path }
        val add = paths.any { it !in favorites }
        favorites(if (add) favorites + (paths - favorites.toSet()) else favorites - paths.toSet())
        selected = emptySet()
        jobs.say(if (add) UiText(R.string.files_favorite_added) else UiText(R.string.files_favorite_removed))
        if (place == Place.Home) load()
    }

    // ---------------------------------------------------------------- scelta

    fun toggle(path: String) = select(if (path in selected) selected - path else selected + path)

    fun select(paths: Collection<String>) {
        val limit = choice?.request?.limit
        if (limit != null && paths.size > limit) choice?.notice = UiText(R.string.files_pick_limit, limit)
        selected = if (limit == null) paths.toSet() else paths.take(limit).toSet()
        choice?.keep(selected)
    }

    /** Si può mettere fra gli scelti: nel selettore le cartelle si aprono soltanto. */
    fun selectable(e: FileEntry) = choice == null || choice.request.multiple && !e.folder

    // ---------------------------------------------------------------- operazioni

    fun pick(files: List<File>, mode: PasteMode) {
        clipboard = Clipboard(files, mode)
        selected = emptySet()
    }

    fun forgetClipboard() { clipboard = null }

    fun paste() {
        val c = clipboard ?: return
        val folder = (place as? Place.Folder)?.file ?: return
        if (jobs.state.value != null) return jobs.say(UiText(R.string.files_busy))
        clipboard = null
        if (c.mode == PasteMode.EXTRACT) return extract(c.files.first(), folder)
        val move = c.mode == PasteMode.MOVE

        val count = c.files.size
        val label = if (count == 1) UiText(if (move) R.string.files_job_moving_named else R.string.files_job_copying_named, c.files[0].name.take(40))
        else UiText.plural(if (move) R.plurals.files_job_moving_many else R.plurals.files_job_copying_many, count, count)
        jobs.start(label) { progress ->
            val o = operations.transfer(c.files, folder, move, progress) { jobs.ask(it, c.files.size > 1 || it.folders || it.source.parentFile != c.files[0].parentFile) }
            storage.scan(o.changed)
            Notice(FileJobs.summary(o, if (move) R.plurals.files_items_moved else R.plurals.files_items_copied), o.changed.firstOrNull { it.parentFile == folder })
        }
    }

    // le cose che durano un attimo: niente finestre, solo l'eventuale errore
    private fun quick(block: () -> UiText?) {
        selected = emptySet()
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }?.let(jobs::say)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                jobs.say(FileJobs.explain(e))
            }
            jobs.changed()
        }
    }

    fun newFolder(name: String) {
        val folder = (place as? Place.Folder)?.file ?: return
        quick {
            operations.newFolder(folder, name)
            null
        }
    }

    fun rename(file: File, name: String) = quick {
        val new = operations.rename(file, name)
        storage.scan(listOf(file, new))
        app.scope.launch { if (file.path in favorites) favorites(favorites.map { if (it == file.path) new.path else it }) }
        null
    }

    /** I file che si sta chiedendo se eliminare, e che cosa fare appena detto di sì. */
    class Removal(val files: List<File>, val confirmed: () -> Unit)

    var removal by mutableStateOf<Removal?>(null)
        private set

    /** Manda nel cestino, chiedendo prima se così dicono le impostazioni; [then] quando è deciso. */
    fun remove(files: List<File>, then: () -> Unit = {}) {
        val go = {
            then()
            trash(files)
        }
        if (getApplication<CasadocApp>().settings.confirmTrash) removal = Removal(files, go) else go()
    }

    fun dismissRemoval() {
        removal = null
    }

    // pochi si fanno in un attimo, con tanti si vede a che punto si è e si può annullare
    private fun several(count: Int, label: UiText, block: (Progress) -> UiText?) {
        if (count <= FEW) return quick { block(Progress()) }
        if (jobs.state.value == null) selected = emptySet()
        jobs.start(label) { progress -> block(progress)?.let(::Notice) }
    }

    private fun trash(files: List<File>) = several(files.size, UiText.plural(R.plurals.files_job_trashing, files.size, files.size)) { progress ->
        val all = FileOperations.topmost(files)
        val result = Trashing(::volumeOf, storage.primary, storage.systemTrash).put(all, progress)
        storage.scan(result.moved)
        val refused = result.refused
        when {
            result.cancelled -> if (result.done == 0) UiText(R.string.common_cancelled) else UiText.plural(R.plurals.files_trash_stopped, result.done, result.done)
            refused != null -> FileJobs.explain(refused).let { why ->
                when (result.done) {
                    0 -> why
                    1 -> UiText.plain("$why ${tr(R.string.files_other_trashed)}")
                    else -> UiText.plain("$why ${trCount(R.plurals.files_others_trashed, result.done, result.done)}")
                }
            }
            all.size == 1 -> UiText(R.string.files_trashed_one, all[0].name.take(40))
            else -> UiText.plural(R.plurals.files_trashed_many, result.done, result.done)
        }
    }

    private fun trashOf(item: TrashItem) = Trash(volumeOf(item.origin))

    fun restore(items: List<TrashItem>) = several(items.size, UiText.plural(R.plurals.files_job_restoring, items.size, items.size)) { progress ->
        val library = getApplication<CasadocApp>().library
        val back = ArrayList<File>()
        var documents = 0
        var cancelled = false
        try {
            for (i in items) {
                progress.step((back.size + documents).toLong(), items.size.toLong(), i.origin.name)
                if (i.document != null) {
                    library.restore(i.document)
                    documents++
                } else back += if (i.uri != null) storage.untrash(i) else trashOf(i).restore(i)
            }
        } catch (e: CancellationException) {
            cancelled = true
        } finally {
            storage.scan(back)
            if (documents > 0) getApplication<CasadocApp>().changed()
        }
        val total = back.size + documents
        when {
            cancelled -> UiText.plural(R.plurals.files_restore_stopped, total, total)
            documents == items.size && (documents == 1 || items.all { it.documents == null }) -> UiText.plural(R.plurals.files_documents_restored, documents, documents)
            items.size == 1 -> UiText(R.string.files_restored_in, back[0].parentFile?.let { if (it == volumeOf(it)) volumeName(it) else it.name }.orEmpty())
            else -> UiText.plural(R.plurals.files_restored_many, total, total)
        }
    }

    fun deleteForever(items: List<TrashItem>) {
        selected = emptySet()
        jobs.start(if (items.size == 1) UiText(R.string.files_job_deleting_named, items[0].origin.name.take(40)) else UiText.plural(R.plurals.files_job_deleting_many, items.size, items.size)) { progress ->
            items.forEachIndexed { i, item ->
                val step = { name: String -> progress.step(i.toLong(), if (items.size > 1) items.size.toLong() else 0, name) }
                if (item.document != null) getApplication<CasadocApp>().library.deleteTrashed(item.document)
                else if (item.uri == null) trashOf(item).delete(item, step)
                else {
                    step(item.origin.name)
                    storage.erase(item)
                }
            }
            Notice(UiText.plural(R.plurals.files_deleted_forever, items.size, items.size))
        }
    }

    /** Un archivio normale, senza chiedere niente. */
    fun compress(files: List<File>, format: ArchiveFormat) = compress(files, archiveName(files), format, CompressionLevel.NORMAL, null)

    /** Il nome che si propone: quello del file, o della cartella in cui stanno. */
    fun archiveName(files: List<File>): String {
        val first = files.first()
        return if (files.size == 1) FileNames.split(first.name, first.isDirectory).first else first.parentFile?.takeIf { it != volumeOf(it) }?.name ?: tr(R.string.archive_default_name)
    }

    fun compress(files: List<File>, name: String, format: ArchiveFormat, level: CompressionLevel, password: String?) {
        selected = emptySet()
        val folder = (place as? Place.Folder)?.file ?: files.first().parentFile ?: return
        val full = "$name.${format.extension}"
        FileNames.problem(full)?.let { return jobs.say(it) }
        jobs.start(UiText(R.string.files_creating, full.take(50))) { progress ->
            val target = operations.create(folder, full, false) { Archives.create(FileOperations.topmost(files), it, format, password, progress, level) }
            storage.scan(listOf(target))
            Notice(UiText(R.string.files_created, target.name.take(50)), target)
        }
    }

    /** Estrae in una cartella nuova, col nome dell'archivio, dentro [folder]. */
    fun extract(archive: File, folder: File, password: String? = null) {
        selected = emptySet()
        locked = null
        val name = FileNames.split(archive.name, false).first
        jobs.start(UiText(R.string.files_extracting, archive.name.take(50))) { progress ->
            try {
                var partial = false
                val target = operations.create(folder, name, true) { into ->
                    Archives.open(archive, password).use {
                        partial = it.truncated
                        it.extractAll("", into, progress)
                    }
                }
                storage.scan(listOf(target))
                Notice(UiText(if (partial) R.string.files_extracted_partly else R.string.files_extracted, target.name.take(50)), target)
            } catch (e: PasswordException) {
                app.scope.launch { locked = Locked(archive, folder, e.wrong) }
                null
            }
        }
    }

    private companion object {
        const val FOLDER = "folder"
        const val MAX_FOUND = 5_000
        val RESERVED = UiText(R.string.files_reserved)

        /** Fino a quanti file si eliminano o si ripristinano senza mostrare l'avanzamento. */
        const val FEW = 20
    }
}
