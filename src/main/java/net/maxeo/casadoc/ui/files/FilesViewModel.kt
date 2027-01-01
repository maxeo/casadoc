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
import net.maxeo.casadoc.files.CreationDates
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.FileSearch
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.Space
import net.maxeo.casadoc.files.SpaceScan
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.files.TrashHeap
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.files.TrashPart
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.files.Waste
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.lock.WindowLock
import net.maxeo.casadoc.photo.similar.SimilarKind
import net.maxeo.casadoc.photo.similar.SimilarPhotos
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.ui.Viewer
import net.maxeo.casadoc.web.Visible
import net.maxeo.casadoc.ui.cloud.RemoteFiles
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Lo stato di «Telefono»: dove ci si trova, che cosa c'è, che cosa si è scelto. Le operazioni lunghe le fa [FileJobs]. Con [choice] è lo
 * stato del selettore di file: si vedono solo quelli adatti, e quello che si è scelto resta anche cambiando posto.
 */
class FilesViewModel @JvmOverloads constructor(application: Application, private val saved: SavedStateHandle, val choice: Choosing? = null, private val viewer: Viewer? = null) : AndroidViewModel(application) {
    private val app = application as CasadocApp
    val jobs = app.files
    val lock = WindowLock(app.lock, viewer)
    private val storage = PhoneStorage(application)

    /** Per chi guarda da un browser: gli stessi limiti di chi sta sulla pagina. Null sul telefono. */
    private val visible = if (viewer != null) app.visible else null
    private val own = application.getSharedPreferences("files", Context.MODE_PRIVATE)
    private val settings = choice?.settings ?: own

    var granted by mutableStateOf(storage.granted())
        private set
    var place by mutableStateOf(choice?.start ?: saved.get<String>(FOLDER)?.let { Place.Folder(File(it)) }?.takeIf(::allowed) ?: Place.Home)
        private set
    var home by mutableStateOf<PhoneHome?>(null)
        private set

    var cleanup by mutableStateOf<CleanupHome?>(null)
        private set
    var space by mutableStateOf<Space?>(null)
        private set

    /** Quanto si libera senza i doppioni e, dopo averle cercate, senza le foto simili; null se non si sa. */
    var waste by mutableStateOf<Waste?>(null)
        private set
    var similarWaste by mutableStateOf<Long?>(null)
        private set

    // le impronte dei file letti cercando i doppioni, e le ultime foto simili trovate
    private val read = ConcurrentHashMap<String, String>()
    private var likenesses: SimilarPhotos? = null

    private var heaped by mutableStateOf<List<TrashItem>?>(null)

    /** Gli id di quello che è arrivato nel cestino con l'ultima eliminazione, finché si resta in «Pulizia». */
    private var just by mutableStateOf(emptySet<String>())

    /** Il cestino da svuotare, da ricordare in «Pulizia» e, dopo un'eliminazione, negli elenchi che si aprono da lì. */
    val heap: TrashHeap? get() = when {
        place != Place.Cleanup && (!tidying || just.isEmpty()) -> null
        else -> heaped?.filter(::open)?.let { TrashHeap(it, just) }?.takeIf { it.size > 0 }
    }

    /** Quanto si è liberato svuotandolo da «Pulizia»; null se non è successo adesso. */
    var freed by mutableStateOf<Long?>(null)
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

    /** Le foto simili trovate finora; di quelle che si guardano, [similarKind], [entries] ha i file. */
    var similar by mutableStateOf<SimilarPhotos?>(null)
        private set
    var similarKind by mutableStateOf(SimilarKind.SHOTS)
        private set
    private var bins by mutableStateOf<List<TrashItem>?>(null)

    /** Quello che c'è nei cestini, senza i documenti che adesso sono bloccati. */
    val trashed get() = bins?.filter(::open)
    val trashLocked get() = bins?.any { !open(it) } == true
    private fun open(t: TrashItem) = !t.locked || !lock.engaged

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
    var hidden by mutableStateOf(viewer == null && settings.getBoolean("hidden", false))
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

    /** Quello che la ricerca trova dentro i file; nel selettore non c'è. */
    val inside = if (choice == null) InsideSearch(app.indexer, ::sees) else null

    /** Dove si era arrivati a scorrere in ogni cartella: tornando indietro ci si ritrova lì. */
    val scrolls = HashMap<Place, Pair<Int, Int>>()

    private var loading: Job? = null
    private var finding: Progress? = null
    private var observer: FolderObserver? = null
    private var stirred: Job? = null

    @Volatile private var volumes: List<Volume> = emptyList()
    private val operations = FileOperations(::volumeOf)

    /** I collegamenti e la loro cartella aperta; null per chi guarda da un browser, che non ne vede, non ne apre e non ne aggiunge. */
    val remote = if (viewer == null) RemoteFiles(app, viewModelScope, operations, storage::scan) else null

    init {
        viewModelScope.launch { jobs.revision.drop(1).collectLatest { refresh() } }
        // un documento eliminato arriva nel cestino
        viewModelScope.launch { getApplication<CasadocApp>().revision.drop(1).collectLatest { if (place == Place.Home || place == Place.Bin || place == Place.Cleanup) refresh() } }
        // intanto l'indice va avanti: quello che trova si aggiunge
        if (inside != null) viewModelScope.launch { app.indexer.revision.drop(1).collectLatest { insideChanged() } }
        // per salvare il selettore si apre anche senza l'accesso ai file: restano Download e i collegamenti
        if (granted || choice?.request?.save != null) enter()
    }

    // ---------------------------------------------------------------- permesso e memorie

    /** Tornando sull'app: il permesso può essere appena arrivato, e intanto altri possono aver cambiato i file. */
    fun resumed() {
        val now = storage.granted()
        val arrived = now && !granted
        granted = now
        // un posto in rete si rilegge solo se lo si chiede
        if (arrived) enter() else if (place !is Place.Remote) refresh()
    }

    private fun enter() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                volumes = if (granted) storage.volumes() else emptyList()
                if (choice == null) for (v in volumes) {
                    if (jobs.state.value == null && getApplication<CasadocApp>().webOrNull?.busy != true) FileOperations.clean(v.root)
                    Trash(v.root).tidy(getApplication<CasadocApp>().settings.keepTrash)
                }
            }
            choice?.let {
                it.places = withContext(Dispatchers.IO) {
                    remote?.read()
                    it.read(volumes, storage.primary, favorites, remote?.list?.value.orEmpty(), granted)
                }
                // appena dato l'accesso, Download si vede com'è
                if (granted && place == Place.Downloads) return@launch move(Place.Folder(File(storage.primary, android.os.Environment.DIRECTORY_DOWNLOADS)))
            }
            load()
        }
    }

    /** La cima della memoria in cui sta [file]. */
    fun volumeOf(file: File): File = volumes.map { it.root }.filter { file.startsWith(it) }.maxByOrNull { it.path.length } ?: storage.primary

    /** La cartella di un file come si legge: «DCIM/Camera», o il nome della memoria. */
    fun pathText(e: FileEntry): String = pathText(e.file)

    fun pathText(file: File): String = file.parentFile?.let { parent ->
        val top = volumeOf(parent)
        val inside = parent.path.removePrefix(top.path).trim('/')
        listOfNotNull(volumeName(top).takeIf { top != storage.primary || inside.isEmpty() }, inside.takeIf { it.isNotEmpty() }).joinToString("/")
    }.orEmpty()

    fun volumeName(root: File) = volumes.firstOrNull { it.root == root }?.name?.toString() ?: root.name

    // ---------------------------------------------------------------- che cosa si vede da un browser

    private fun sees(e: FileEntry) = visible?.shown(e.file, volumes.map { it.root }) != false

    private fun allowed(to: Place) = visible == null || when (to) {
        is Place.Folder -> visible.reaches(to.file)
        is Place.Search -> to.root == null || visible.reaches(to.root)
        is Place.Remote, is Place.Connect -> false
        else -> true
    }

    // ---------------------------------------------------------------- dove ci si trova

    fun go(to: Place) {
        if (to == place) return
        if (!allowed(to)) return viewer!!.refused()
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

    // in «Pulizia» o in un elenco aperto da lì, dove del cestino si dice sempre quanto occupa
    private val tidying get() = place == Place.Cleanup || cleaning && place != Place.Bin

    /** Torna in una cartella di sopra, dove si era arrivati a scorrere. */
    fun up(to: File) = move(Place.Folder(to))

    fun up(to: Place.Remote) = move(to)

    /** Apre la cartella di [file], già scelto; se è nascosto, lì i nascosti si vedono. */
    fun reveal(file: File) {
        val folder = file.parentFile ?: return
        if (viewer == null && file.name.startsWith('.')) uncovered = folder
        go(Place.Folder(folder))
        selected = setOf(file.path)
    }

    /** «Telefono» è la parte sullo schermo. */
    var onScreen = false

    /** Da un avviso si sta andando a un file: si passa a «Telefono». */
    var arriving by mutableStateOf(false)

    /** Vero se la cartella di [file] si può aprire e non è quella che si sta guardando. */
    fun canVisit(file: File) = storage.granted() && visible?.reaches(file) != false && !(onScreen && (place as? Place.Folder)?.file == file.parentFile)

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
            // può essere arrivato qualcosa da altre app
            app.indexer.wake()
        }
        if (similar != null && looking == null) likenesses = similar
        // finita la pulizia, quello che si è eliminato è cestino come il resto
        if (place == Place.Cleanup && to == Place.Home) {
            just = emptySet()
            freed = null
        }
        choice?.moved(place, to, (to as? Place.Folder)?.let { volumeOf(it.file) })
        cleaning = false
        partial = false
        place = to
        saved[FOLDER] = (to as? Place.Folder)?.file?.path
        if (choice == null) selected = emptySet()
        entries = null
        groups = null
        similar = null
        similarKind = SimilarKind.SHOTS
        bins = null
        trashPart = null
        problem = null
        remote?.moved(to)
        load()
    }

    /** Riprova ad aprire una cartella che non si è aperta. */
    fun retry() {
        problem = null
        load()
    }

    /** Cerca fra i file della cartella di un collegamento che si vede; null chiude la ricerca. */
    fun searchRemote(text: String?) {
        val remote = remote ?: return
        remote.query = text
        selected = emptySet()
        if (entries != null) entries = remote.shown(order)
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
            is Place.Search -> move(p.root?.let(Place::Folder) ?: Place.Home)
            is Place.Remote -> if (remote?.query != null) searchRemote(null) else move(if (p.steps.size > 1) p.copy(steps = p.steps.dropLast(1)) else Place.Home)
            is Place.Connect -> if (remote?.form?.back() != true) move(Place.Home)
            else -> move(if (cleaning) Place.Cleanup else Place.Home)
        }
    }

    /** Rilegge dopo una modifica; i giri lunghi non si rifanno: si toglie quello che non c'è più. */
    private fun refresh() {
        if (!readable) return
        when (place) {
            // qui i gruppi arrivano man mano, e si elimina anche mentre si cerca
            Place.Similar -> viewModelScope.launch {
                while (true) {
                    val before = similar ?: return@launch
                    val now = withContext(Dispatchers.IO) { before.keeping(::unchanged) }
                    // intanto possono essere arrivati altri gruppi
                    if (similar !== before) continue
                    showSimilar(now)
                    break
                }
            }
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

    /** Mostra le foto simili di un altro tipo: la scelta non passa da uno all'altro. */
    fun showSimilar(kind: SimilarKind) {
        if (kind == similarKind) return
        similarKind = kind
        selected = emptySet()
        scrolls.remove(Place.Similar)
        entries = similar?.entries(kind)
    }

    private fun showSimilar(found: SimilarPhotos) {
        similar = found
        entries = found.entries(similarKind)
        keepSelected()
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
    val canReload get() = place != Place.Largest && place != Place.Same && place != Place.Similar && place !is Place.Search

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
    private val readable get() = granted || place == Place.Bin || place is Place.Remote || place == Place.Downloads

    // nel selettore solo i file adatti, e da un browser solo quelli che si vedono anche dalla pagina
    private fun fitting(all: List<FileEntry>) = if (choice == null && visible == null) all else all.filter { choice?.shows(it) != false && sees(it) }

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
                    Place.Home -> home = withContext(Dispatchers.IO) {
                        remote?.read()
                        readHome()
                    }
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
                                // le date di creazione si leggono solo per quest'ordine, e restano per la volta dopo
                                order.by == SortBy.CREATED -> FileList.sort(CreationDates.shared.fill(list, storage.taken(p.file)), order)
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
                            list to if (shown || list?.isEmpty() != true) 0 else if (viewer != null) 0 else fitting(FileList.list(p.file, order, true).orEmpty()).size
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
                    is Place.Kind -> entries = withContext(Dispatchers.IO) { fitting(storage.of(p.category)).let { if (choice == null) it else FileList.sort(dated(it), order) } }
                    Place.Recent -> entries = withContext(Dispatchers.IO) { if (choice == null) fitting(storage.recent()) else storage.recent(100, choice::accepts) }
                    Place.Bin -> {
                        val all = withContext(Dispatchers.IO) { bin().sortedByDescending { it.deleted } }
                        // le cartelle grandi si misurano con calma: intanto l'elenco c'è già
                        if (bins == null) bins = all
                        weighing = all.any { it.entry.folder && it.document == null }
                        bins = withContext(Dispatchers.IO) { weighed(all) { ensureActive() } }
                        weighing = false
                        // svuotata la parte che si guardava si torna a tutto
                        if (trashShown.isNullOrEmpty()) trashPart = null
                    }
                    is Place.Old -> entries = withContext(Dispatchers.IO) { fitting(storage.old(p.kind)) }
                    Place.Cleanup -> cleanup = withContext(Dispatchers.IO) {
                        fun amount(all: List<FileEntry>) = Amount(all.size, all.sumOf { it.size })
                        val bin = weighed(bin()) { ensureActive() }
                        withContext(Dispatchers.Main) { heaped = bin }
                        CleanupHome(amount(bin.map { it.entry }), OldFiles.entries.associateWith { amount(fitting(storage.old(it))) }, storage.volumes().first().let { it.total - it.free }, storage.system())
                    }.also {
                        // il giro lungo riempie il resto della pagina quando finisce
                        cleanup = it
                        space = long { progress -> SpaceScan.of(volumes.take(1).map { v -> v.root }, 6, progress, volumes.drop(1).map { v -> v.root }) }.let { s -> if (visible == null) s else Space(s.kinds, s.folders.filter { (f) -> visible.reaches(f) }, s.largest) }
                        similarWaste = likenesses?.let { found -> withContext(Dispatchers.IO) { found.keeping(::unchanged).waste } }
                        waste = long { progress -> FileSearch.waste(volumes.map { v -> v.root }, read, READ_LIMIT, progress) }
                    }
                    Place.Largest -> entries = fitting(long { FileSearch.largest(volumes.map { v -> v.root }, 100, it) })
                    Place.Same -> groups = long { FileSearch.duplicates(volumes.map { v -> v.root }, it, read) }.let { all -> if (visible == null) all else all.map { Duplicates(it.sha256, fitting(it.files)) }.filter { it.files.size > 1 } }
                    Place.Similar -> showSimilar(long { progress ->
                        similarSearch(getApplication()).run(volumes.map { v -> v.root }, progress) { some ->
                            viewModelScope.launch { if (finding === progress && looking != null) showSimilar(some.keeping(::sees).after(similar)) }
                        }
                    }.keeping(::sees).after(similar))
                    is Place.Search -> find(rootsOf(p))
                    Place.Downloads -> entries = emptyList()
                    is Place.Remote -> if (remote != null) try {
                        remote.load(p) { more ->
                            entries = fitting(remote.shown(order))
                            partial = more
                            problem = null
                        }
                    } catch (e: Exception) {
                        ensureActive()
                        partial = false
                        // con l'elenco di prima davanti basta un avviso
                        if (entries != null) throw e
                        problem = remote.explain(e)
                    }
                    is Place.Connect -> {}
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
        return PhoneHome(volumes, storage.shortcuts().filter { visible?.reaches(it.folder) != false }, fitting(favorites.map(::File).filter { it.exists() }.map(FileEntry::of)), fitting(storage.recent()), bin().count(::open))
    }

    val trashDays get() = getApplication<CasadocApp>().settings.keepTrash

    private fun bin() = (if (storage.granted()) volumes.flatMap { Trash(it.root).list() } + storage.trashed() else emptyList()).filter { t -> visible?.binned(t, volumes.map { it.root }) != false } + getApplication<CasadocApp>().library.run { trashed().filter { viewer == null || Visible.binned(this, it) } }.map { d ->
        val folder = d.documents != null
        val file = File(File(d.from), d.title.replace('/', '-') + if (folder || d.file) "" else ".casadoc")
        TrashItem(File("documents", d.id), file, file, d.deleted, document = d.id, entry = FileEntry(file, folder, d.size, d.deleted), documents = d.documents, locked = app.lock.isLocked(d.id), inside = d.document)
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

    private var insideFinding: Job? = null

    /** Rifà solo la ricerca dentro i file. */
    fun insideChanged() {
        val at = place as? Place.Search ?: return
        val asked = query
        insideFinding?.cancel()
        if (inside != null && asked.isNotBlank() && entries != null) insideFinding = viewModelScope.launch {
            inside.find(rootsOf(at), asked, filter)
            // intanto si può aver scritto altro
            if (query == asked && place == at) entries = entries?.let { inside.after(it.filterNot(inside::isOnlyInside), order) }
        }
    }

    private fun rootsOf(p: Place.Search) = p.root?.let(::listOf) ?: volumes.map { it.root }

    /** A quanti risultati si è fermata la ricerca per nome e tipo, se ce ne sono altri; quelli trovati dentro i file non contano. */
    var stoppedAt by mutableStateOf<Int?>(null)
        private set

    private suspend fun find(roots: List<File>) {
        inside?.clear()
        stoppedAt = null
        if (query.isBlank() && filter == null) {
            entries = null
            return
        }
        entries = emptyList()
        delay(250)
        insideChanged()
        val found = ArrayList<FileEntry>()
        var shown = 0L
        // oltre MAX_FOUND l'elenco non serve più a trovare niente
        val more = long { progress ->
            FileSearch.find(roots, query, filter, hidden, MAX_FOUND, progress, { choice?.shows(it) != false && sees(it) }) {
                found += it
                val now = System.nanoTime()
                if (now - shown > 300_000_000) {
                    shown = now
                    val some = found.toList()
                    viewModelScope.launch { if (finding === progress && looking != null) entries = inside?.after(some, order) ?: some }
                }
            }
        }
        val sorted = withContext(Dispatchers.IO) { FileList.sort(dated(found), order) }
        entries = inside?.after(sorted, order) ?: sorted
        if (more) stoppedAt = MAX_FOUND
    }

    // ---------------------------------------------------------------- come si vede

    /** Un altro tocco sullo stesso ordine lo inverte. */
    fun sort(by: SortBy) = arrange(if (order.by == by) order.copy(descending = !order.descending) else order.copy(by = by, descending = by == SortBy.DATE || by == SortBy.CREATED || by == SortBy.ADDED || by == SortBy.SIZE))

    // con l'ordine per creazione, [list] con le date
    private suspend fun dated(list: List<FileEntry>) = if (order.by == SortBy.CREATED) CreationDates.shared.fill(list) else list

    fun arrange(x: SortOrder) {
        order = x
        settings.edit().putString("order", x.by.name).putBoolean("descending", x.descending).putBoolean("foldersFirst", x.foldersFirst).apply()
        // queste cose l'elenco non le ha ancora
        if (place is Place.Folder && (x.by == SortBy.ADDED || x.by == SortBy.SIZE || x.by == SortBy.CREATED)) load()
        if (!(place is Place.Folder || place is Place.Search || place is Place.Remote || choice != null && place is Place.Kind)) return
        // la data di creazione si vede solo nel suo ordine
        val here = (entries ?: return).let { all -> if (x.by != SortBy.CREATED && all.any { it.created != 0L }) all.map { it.copy(created = 0) } else all }
        fun sorted(list: List<FileEntry>) = if (place is Place.Search && inside != null) inside.after(FileList.sort(list.filterNot(inside::isOnlyInside), order), order) else FileList.sort(list, order)
        when {
            // la cartella si rilegge già con le date; altrove si leggono fuori dal thread dell'interfaccia
            x.by != SortBy.CREATED || place is Place.Remote -> entries = sorted(here)
            place !is Place.Folder -> viewModelScope.launch {
                val dated = withContext(Dispatchers.IO) { CreationDates.shared.fill(here) }
                if (order == x && entries?.size == here.size) entries = sorted(dated)
            }
        }
    }

    fun toggleGrid() {
        grid = !grid
        settings.edit().putBoolean("grid", grid).apply()
    }

    /** Mostra i file nascosti solo nella cartella in cui ci si trova. */
    fun uncover() {
        viewer?.let { return it.refused() }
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
        viewer?.let { return it.refused() }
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
        readPastePlaces()
    }

    fun pick(from: RemotePick, mode: PasteMode) {
        clipboard = clipboardOf(from, mode)
        selected = emptySet()
        readPastePlaces()
    }

    private fun clipboardOf(from: RemotePick, mode: PasteMode) = Clipboard(from.entries.map { File(it.name.replace('/', '_')) }, mode, from)

    /** Gli accessi rapidi sopra l'elenco mentre si incolla: gli stessi del selettore, così un collegamento è a un tocco. */
    var pastePlaces by mutableStateOf<List<QuickPlace>>(emptyList())
        private set

    private fun readPastePlaces() {
        viewModelScope.launch {
            pastePlaces = withContext(Dispatchers.IO) {
                remote?.read()
                savePlaces(true, volumes.ifEmpty { storage.volumes() }, storage.primary, favorites, remote?.list?.value.orEmpty())
            }
        }
    }

    /** Si può incollare qui quello che si è scelto? Un archivio si estrae solo sul telefono. */
    val canPaste get() = place is Place.Folder || (place as? Place.Remote)?.isShared == false && clipboard?.mode != PasteMode.EXTRACT

    fun forgetClipboard() { clipboard = null }

    fun paste() {
        val c = clipboard ?: return
        if (canPaste && transfer(c, place)) clipboard = null
    }

    /** Quello che si sposta appena si è scelto dove, e che cosa fare allora. */
    private class Moving(val what: Clipboard, val then: () -> Unit)

    private var moving: Moving? = null

    /** C'è da aprire il selettore per scegliere dove spostare: lo fa [MovePicker]. */
    var movePicking by mutableStateOf(false)

    /** Fa scegliere una cartella e ci sposta [files]; [then] quando si comincia. */
    fun move(files: List<File>, then: () -> Unit = {}) = move(Moving(Clipboard(files, PasteMode.MOVE), then))

    fun move(from: RemotePick) = move(Moving(clipboardOf(from, PasteMode.MOVE)) { })

    private fun move(what: Moving) {
        moving = what
        // mentre si sceglie Android può chiudere l'app: i file del telefono si ritrovano dal percorso
        saved[MOVING] = what.what.files.takeIf { what.what.from == null && it.size <= PickRequest.MAX_FILES }?.let { ArrayList(it.map(File::getPath)) }
        movePicking = true
    }

    /** Si è scelto dove spostare; null se si è annullato. */
    fun moveTo(to: SavePlace?) {
        val m = moving ?: saved.get<ArrayList<String>>(MOVING)?.let { Moving(Clipboard(it.map(::File), PasteMode.MOVE)) { } }
        moving = null
        saved[MOVING] = null
        if (to == null) return
        if (m == null) return jobs.say(UiText(R.string.common_cancelled))
        val place = if (to == SavePlace.Downloads) Place.Folder(File(storage.primary, android.os.Environment.DIRECTORY_DOWNLOADS)) else to.place()
        if (!transfer(m.what, place)) return
        selected = emptySet()
        m.then()
    }

    /** Falso se non si comincia nemmeno; allora ha già detto perché. */
    private fun transfer(c: Clipboard, to: Place): Boolean {
        val folder = (to as? Place.Folder)?.file
        val move = c.mode == PasteMode.MOVE
        val refused = if (jobs.state.value != null) R.string.files_busy
        else if (move && c.from == null && folder != null && c.files.all { it.parentFile == folder }) R.string.files_already_here else null
        if (refused != null) {
            jobs.say(UiText(refused))
            return false
        }
        if (c.from != null || folder == null) (remote ?: return false.also { viewer?.refused() }).transfer(c, to)
        else if (c.mode == PasteMode.EXTRACT) extract(c.files.first(), folder)
        else transfer(c, folder, move)
        return true
    }

    private fun transfer(c: Clipboard, folder: File, move: Boolean) {
        val count = c.files.size
        val label = if (count == 1) UiText(if (move) R.string.files_job_moving_named else R.string.files_job_copying_named, c.files[0].name.take(40))
        else UiText.plural(if (move) R.plurals.files_job_moving_many else R.plurals.files_job_copying_many, count, count)
        jobs.start(label) { progress ->
            visible?.free(c.files, progress)
            visible?.reach(folder)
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
            visible?.run { named(name); reach(folder) }
            operations.newFolder(folder, name)
            null
        }
    }

    /** [then] riceve il file col nome nuovo. */
    fun rename(file: File, name: String, then: (File) -> Unit = {}) = quick {
        visible?.run { named(name); free(listOf(file)) }
        val new = operations.rename(file, name)
        storage.scan(listOf(file, new))
        app.scope.launch {
            if (file.path in favorites) favorites(favorites.map { if (it == file.path) new.path else it })
            then(new)
        }
        null
    }

    /**
     * I file che si sta chiedendo se eliminare, di quanti gruppi di foto simili ([wiped]) o di file uguali ([copies]) non resterebbe
     * niente, e che cosa fare appena detto di sì; [keepOne] elimina il resto, lasciando una copia per gruppo.
     */
    class Removal(val files: List<File>, val wiped: Int, val copies: Int, val keepOne: (() -> Unit)?, val confirmed: () -> Unit)

    var removal by mutableStateOf<Removal?>(null)
        private set

    /** Manda nel cestino, chiedendo prima se così dicono le impostazioni; [then] quando è deciso. */
    fun remove(files: List<File>, then: () -> Unit = {}) {
        val same = groups ?: return remove(files, emptyList(), then)
        // un secondo tocco mentre si guarda che cosa resta
        if (checking?.isActive == true) return
        checking = viewModelScope.launch {
            val paths = files.map { it.path }.toSet()
            remove(files, withContext(Dispatchers.IO) { Duplicates.lastOnes(same, paths) { it.path !in leaving && unchanged(it) } }, then)
        }
    }

    private var checking: Job? = null

    /** I file che stanno andando nel cestino: ci sono ancora, ma non sono copie che restano. */
    private val leaving = ConcurrentHashMap.newKeySet<String>()

    // [last] sono le ultime copie di un file, una per gruppo
    private fun remove(files: List<File>, last: List<FileEntry>, then: () -> Unit) {
        fun go(what: List<File>) = {
            then()
            trash(what)
        }
        // di tutto un gruppo si avvisa anche chi non vuole domande
        val wiped = similar?.wiped(files.map { it.path }.toSet()) ?: 0
        if (wiped == 0 && last.isEmpty() && !getApplication<CasadocApp>().settings.confirmTrash) return go(files)()
        val kept = last.map { it.path }.toSet()
        val others = files.filter { it.path !in kept }
        removal = Removal(files, wiped, last.size, if (last.isEmpty() || others.isEmpty()) null else go(others), go(files))
    }

    fun dismissRemoval() {
        removal = null
    }

    // pochi si fanno in un attimo, con tanti si vede a che punto si è e si può annullare
    private fun several(count: Int, label: UiText, secret: Boolean = false, block: (Progress) -> UiText?) {
        if (count <= FEW) return quick { block(Progress()) }
        if (jobs.state.value == null) selected = emptySet()
        jobs.start(label, secret) { progress -> block(progress)?.let(::Notice) }
    }

    // rilegge il cestino e quanto pesa: [before] è quello che c'era prima di eliminare altro, [emptied] quello che si voleva togliere
    private suspend fun weighHeap(before: Set<String>? = null, emptied: List<TrashItem>? = null) {
        val now = try {
            withContext(Dispatchers.IO) { weighed(bin()) { ensureActive() } }
        } catch (e: RuntimeException) {
            // annullato, o l'indice di Android non risponde: lo si rilegge tornando in «Pulizia»
            if (e is CancellationException) throw e
            return
        }
        val left = now.map { it.id }.toSet()
        heaped = now
        // anche nella riga «Cestino», senza aspettare che si rifaccia il conto
        cleanup = cleanup?.run { CleanupHome(Amount(now.size, now.sumOf { it.entry.size }), old, used, system) }
        if (before != null) just = left - before
        freed = emptied?.filter { it.id !in left }?.sumOf { it.entry.size }?.takeIf { it > 0 }
    }

    private fun trash(files: List<File>) = several(files.size, UiText.plural(R.plurals.files_job_trashing, files.size, files.size)) { progress ->
        val before = if (tidying) bin().map { it.id }.toSet() else null
        val all = FileOperations.topmost(files)
        visible?.free(all, progress)
        val paths = all.map { it.path }.toSet()
        leaving += paths
        val result = try {
            Trashing(::volumeOf, storage.primary, storage.systemTrash).put(all, progress)
        } finally {
            leaving -= paths
        }
        storage.scan(result.moved)
        if (before != null) viewModelScope.launch { weighHeap(before) }
        val refused = result.refused
        when {
            result.cancelled -> if (result.done == 0) UiText(R.string.common_cancelled) else UiText.plural(R.plurals.files_trash_stopped, result.done, result.done)
            refused != null -> FileJobs.explain(refused).let { why ->
                when (result.done) {
                    0 -> why
                    1 -> UiText.plain(Formats.join(listOf("$why", tr(R.string.files_other_trashed))))
                    else -> UiText.plain(Formats.join(listOf("$why", trCount(R.plurals.files_others_trashed, result.done, result.done))))
                }
            }
            // lo dice già il riquadro del cestino, con quanto occupa
            before != null && tidying -> null
            all.size == 1 -> UiText(R.string.files_trashed_one, all[0].name.take(40))
            else -> UiText.plural(R.plurals.files_trashed_many, result.done, result.done)
        }
    }

    private fun trashOf(item: TrashItem) = Trash(volumeOf(item.origin))

    fun restore(items: List<TrashItem>) = several(items.size, UiText.plural(R.plurals.files_job_restoring, items.size, items.size), items.any { it.locked }) { progress ->
        val library = getApplication<CasadocApp>().library
        val back = ArrayList<File>()
        var documents = 0
        val into = HashSet<String>()
        var cancelled = false
        try {
            // prima i casadoc: le loro registrazioni e i loro allegati ci tornano dentro
            for (i in items.sortedBy { it.inside != null }) {
                progress.step((back.size + documents).toLong(), items.size.toLong(), i.origin.name)
                if (i.document != null) {
                    library.restore(i.document)?.let(into::add)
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
            into.size == 1 && items.all { it.inside != null } -> UiText(R.string.files_restored_in, into.first().take(40))
            documents == items.size && into.isEmpty() && (documents == 1 || items.all { it.documents == null }) -> UiText.plural(R.plurals.files_documents_restored, documents, documents)
            items.size == 1 -> UiText(R.string.files_restored_in, back[0].parentFile?.let { if (it == volumeOf(it)) volumeName(it) else it.name }.orEmpty())
            else -> UiText.plural(R.plurals.files_restored_many, total, total)
        }
    }

    fun deleteForever(items: List<TrashItem>) {
        selected = emptySet()
        jobs.start(if (items.size == 1) UiText(R.string.files_job_deleting_named, items[0].origin.name.take(40)) else UiText.plural(R.plurals.files_job_deleting_many, items.size, items.size), items.any { it.locked }) { progress ->
            items.firstOrNull { it.document == null && visible?.holdsBackup(it.file, progress) == true }?.let { throw FileProblem(UiText(R.string.web_backup_inside, it.origin.name)) }
            try {
                items.forEachIndexed { i, item ->
                    val step = { name: String -> progress.step(i.toLong(), if (items.size > 1) items.size.toLong() else 0, name) }
                    if (item.document != null) getApplication<CasadocApp>().library.deleteTrashed(item.document)
                    else if (item.uri == null) trashOf(item).delete(item, step)
                    else {
                        step(item.origin.name)
                        storage.erase(item)
                    }
                }
            } finally {
                // anche fermandosi a metà qualcosa si è liberato
                if (tidying) viewModelScope.launch { weighHeap(emptied = items) }
            }
            // in «Pulizia» lo dice il riquadro, con quanto si è liberato
            if (tidying) null else Notice(UiText.plural(R.plurals.files_deleted_forever, items.size, items.size))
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
            visible?.run { named(full); free(files, progress); reach(folder) }
            val target = operations.create(folder, full, false) { Archives.create(FileOperations.topmost(files), it, format, password, progress, level) { f -> visible?.shown(f) != false } }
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
            visible?.run { open(archive); reach(folder) }
            try {
                var partial = false
                val target = operations.create(folder, name, true) { into ->
                    Archives.open(archive, password).use {
                        partial = !it.extractAll("", into, progress)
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
        const val MOVING = "moving"
        const val MAX_FOUND = 5_000
        val RESERVED = UiText(R.string.files_reserved)

        /** Fino a quanti file si eliminano o si ripristinano senza mostrare l'avanzamento. */
        const val FEW = 20

        /** Quanto si legge, aprendo «Pulizia», per dire quanto pesano i doppioni: pochi secondi. */
        const val READ_LIMIT = 200_000_000L
    }
}
