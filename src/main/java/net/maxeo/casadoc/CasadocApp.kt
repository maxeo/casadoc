package net.maxeo.casadoc

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.AudioPlayer
import net.maxeo.casadoc.audio.FileAudioPlayer
import net.maxeo.casadoc.audio.Recordings
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.audio.SpeechExport
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.backup.auto.AutoBackups
import net.maxeo.casadoc.books.AudioBook
import net.maxeo.casadoc.books.ShelfScan
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.CopyContent
import net.maxeo.casadoc.content.MemoryBudget
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.files.index.Indexer
import net.maxeo.casadoc.l10n.AndroidTexts
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.cloud.Remotes
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.MadeFiles
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.lock.AppLock
import net.maxeo.casadoc.media.Positions
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.files.FileJobs
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.web.CodeReader
import net.maxeo.casadoc.vault.Vault
import net.maxeo.casadoc.updates.Updates
import net.maxeo.casadoc.vault.VaultContent
import net.maxeo.casadoc.vault.VaultDisk
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.web.Visible
import net.maxeo.casadoc.web.WebAccess
import net.maxeo.casadoc.webedit.BrowserEditing
import net.maxeo.casadoc.webedit.Editors
import net.maxeo.casadoc.widget.Widgets
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Le cose che durano più di una schermata: la libreria, il lettore audio, le registrazioni, le operazioni sui file. */
class CasadocApp : Application() {
    /** Per i lavori da finire anche se la schermata si chiude (salvataggi, fine di una registrazione). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var library: Library
        private set
    lateinit var player: AudioPlayer
        private set
    lateinit var recordings: Recordings
        private set

    lateinit var settings: AppSettings
        private set

    /** Che cosa si apre solo con l'impronta o il blocco schermo. */
    lateinit var lock: AppLock
        private set

    /** I documenti cifrati, e le loro chiavi quando è aperta. */
    lateinit var vault: Vault
        private set

    /** A che punto si era rimasti nei video e negli audio lunghi. */
    val positions by lazy { Positions(File(filesDir, "positions.txt")) }

    /** Il lettore dei file audio ([player] è per le registrazioni dei documenti). */
    val fileAudio by lazy { FileAudioPlayer(this, scope, positions).also(widgets::follow) }

    /** Il testo riconosciuto nelle immagini. */
    val ocr by lazy { OcrStore(File(cacheDir, "ocr")) { settings.ocrScripts } }

    /** La voce che legge i testi. */
    val bookmarks by lazy { net.maxeo.casadoc.audio.Bookmarks(File(filesDir, "spoken.txt")) }
    val bookStore by lazy { net.maxeo.casadoc.books.BookStore(File(filesDir, "books.txt")) }
    lateinit var speech: SpeechReader
        private set

    /** Lo scaffale, il libro aperto nel lettore e il suo ascolto. */
    val books get() = sound.books

    /** Quello che si ascolta dal telefono; chi guarda da un browser ha il suo. */
    val sound = net.maxeo.casadoc.audio.WindowSound(this, null)

    /** Le operazioni lunghe sui file del telefono. */
    val files by lazy { FileJobs(this).also { widgets.follow(it.revision) } }

    /** Che cosa dei file del telefono si vede anche da un altro dispositivo. */
    val visible by lazy { PhoneStorage(this).let { s -> Visible({ if (s.granted()) s.volumes().map { it.root } else emptyList() }, Visible.ownFolders(this)) } }

    /** Il modello per scontornare le foto, e il suo scaricamento. */
    val cutout by lazy { CutoutDownload(noBackupFilesDir) { fetch -> (files.state.value == null).also { files.start(UiText(R.string.cutout_downloading), block = fetch) } } }

    /** I soggetti scontornati, nelle foto aperte. */
    val cutouts by lazy { Cutouts(this) }

    /** I file aperti di recente. */
    lateinit var recents: RecentFiles
        private set

    /** L'indice del testo dei file del telefono. */
    val indexer by lazy { Indexer(this) }

    /** Chi salva quella lettura in un file audio. */
    lateinit var speechExport: SpeechExport
        private set

    /** I collegamenti ai posti in rete. */
    val remotes by lazy { Remotes(this, scope, ::dispose) { shown } }

    private val serving = lazy { WebAccess(this) { CodeReader.scans(this) } }

    /** «Dal computer»: la pagina che si apre dal browser, sulla stessa rete. */
    val web by serving

    /** Lo stesso, se è già servito a qualcosa. */
    val webOrNull get() = if (serving.isInitialized()) web else null

    /** Le copie di sicurezza che si fanno da sole. */
    val autoBackups by lazy { AutoBackups(this) }

    /** Le versioni nuove di CasaDoc. */
    val updates by lazy { Updates(this) }

    /** Dove stanno le cassaforti. */
    val vaults by lazy { VaultPlace(File(filesDir, "vault"), VaultDisk(filesDir::roomLeft)) }

    /** Dove passano i file da un collegamento a un altro. */
    fun remoteWork() = WorkFiles.folder("remote")

    /** I file aperti adesso nei visori: la loro copia non si butta. */
    val shown: Set<File> get() = showing.values.flatMapTo(HashSet()) { it }
    private val showing = java.util.concurrent.ConcurrentHashMap<Any, Set<File>>()

    /** La finestra di [model] mostra [files], e non più quelli di prima. */
    fun shows(model: Any, files: Set<File>) {
        if (files.isEmpty()) showing.remove(model) else showing[model] = files
    }

    /** I widget della schermata iniziale. */
    lateinit var widgets: Widgets
        private set

    /** Le immagini che l'editor video fa per i progetti. */
    val made by lazy { MadeFiles(library) }

    /** Le immagini e i montaggi che si stanno modificando, sul telefono o in un browser. */
    val photoDesk by lazy { PhotoDesk(this) }
    val montageDesk by lazy { MontageDesk(this) }
    val soundDesk by lazy { SoundDesk(this) }

    /** Le miniature e gli ascolti preparati, che se ne vanno coi loro file. */
    val traces by lazy { CacheTraces(this) }

    /** Chi sta modificando che cosa, fra il telefono e i browser. */
    val editors = Editors()
    private val browsing = lazy { BrowserEditing(this) }
    val browserEditing by browsing

    /** Il documento che si sta scrivendo: chi lo cambia da fuori passa da lì ([DocumentSession.outside]). */
    var writing: DocumentSession? = null

    /** Per ogni finestra dell'app, le voci di Documenti che ha aperte ([AppViewModel.inHand]). Dal thread principale. */
    val inHand = LinkedHashSet<() -> List<String>>()

    /** Cresce a ogni modifica della libreria: chi mostra qualcosa rilegge. */
    val revision = MutableStateFlow(0)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        MemoryBudget.heapMb = getSystemService(ActivityManager::class.java).memoryClass
        WorkFiles.start(cacheDir)
        net.maxeo.casadoc.log.AppLog.start(this)
        Texts.current = AndroidTexts(this)
        // se Android chiude l'app mentre lo scanner di Google è davanti, la prima a rinascere è la sua schermata, che senza cade
        OcrEngine.initialize(this)
        // subito: nate mentre la schermata si compone, un'altra parte dell'app non le potrebbe ancora leggere
        settings = AppSettings(this)
        DeveloperTools.start(this) { settings }
        library = File(filesDir, "library").let { Library(it, freeSpace = it::roomLeft, dispose = ::dispose, vaults = vaults, projects = ProjectPlace(filesDir), moved = ::moved) }
        lock = AppLock(this)
        // subito, e prima di Vault.start che può dimenticare: nato alla prima lettura da un altro thread, la schermata che si stava
        // componendo non poteva leggerne l'elenco e l'app si chiudeva. Dal disco non legge ancora niente
        recents = RecentFiles(this)
        vault = Vault(this).also {
            it.forget = VaultTraces(this)::forget
            it.start()
        }
        player = AudioPlayer(this, scope)
        recordings = Recordings(this)
        widgets = Widgets(this).also { it.start() }
        // subito, come [recents]: le copie di sicurezza leggono i segnalibri da un altro thread
        speech = SpeechReader(this).also(widgets::follow)
        speechExport = SpeechExport(this, scope)
        indexer.attach()
        autoBackups.attach()
        updates.attach()
        lock.start()
        // chi suona un file della cassaforte smette quando si chiude; in Comoda, finché si ascolta, resta aperta
        vault.listening = { player.state.value.run { playing && !traces } || fileAudio.state.value.run { playing && content.isVault } }
        vault.onClose += {
            if (player.state.value.run { key != null && !traces }) player.stop()
            if (fileAudio.state.value.content.isVault) fileAudio.close()
        }
        scope.launch {
            withContext(Dispatchers.IO) {
                shareFolder().deleteRecursively()
                Thumbnails.tidy(this@CasadocApp)
                SeekableAudio.tidy(File(cacheDir, "audio"))
                ShelfScan.tidy(File(cacheDir, "books"))
                // quello che si stava facendo quando l'app è caduta
                WorkFiles.tidy()
                CameraMaking.tidy(this@CasadocApp)
                library.tidyTrash(settings.keepTrash)
                made.tidy()
            }
            soundDesk.follow()
            traces.follow()
            recordings.recover()
        }
    }

    private val Content?.isVault get() = this is VaultContent || this is CopyContent

    // un file per volta, e chi elimina non aspetta
    private val disposal = Executors.newSingleThreadExecutor()

    /** Chi ascoltava quei file, che entrano in cassaforte, smette e se ne dimentica. Sul thread principale; all'avvio non c'è ancora nessuno. */
    fun forgetListening(paths: Set<String>) {
        if (::speech.isInitialized) speech.forget(paths)
        if (::widgets.isInitialized) widgets.listening.forget(paths)
    }

    /** Butta quello che è stato eliminato, dopo il testo riconosciuto dalle sue immagini: può contenere dati sanitari. */
    private fun dispose(gone: File) = disposal.execute {
        ocr.forget(gone)
        gone.deleteRecursively()
    }

    /** Un audiolibro si riconosce dal nome, e il suo punto lo segue; quello che esce da un casadoc non ci lascia miniature e copie. */
    private fun moved(from: File, to: File) {
        if (AudioBook.isAudio(from.name) || AudioBook.isAudio(to.name)) bookStore.follow(from, to)
        if (Library.ownerIn(from.path) == Library.ownerIn(to.path)) return
        Thumbnails.forget(this, from)
        SeekableAudio.forget(from, File(cacheDir, "audio"))
    }

    // cambiata la lingua o la grandezza del testo: i widget hanno ancora i testi di prima
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val now = newConfig.locales to newConfig.fontScale
        if (now != textLook) widgets.refresh()
        textLook = now
    }

    private var textLook: Pair<LocaleList, Float>? = null

    /** Le impostazioni sono state riscritte da un ripristino. */
    fun reloadSettings() {
        settings = AppSettings(this)
        updates.attach()
    }

    fun changed() {
        revision.value++
    }

    /** I file preparati per la condivisione: si buttano al prossimo avvio (chi li riceve può leggerli con calma). */
    fun shareFolder() = File(cacheDir, "share")

    /** Una cartella nuova lì, già fatta, per qualcosa di [document]: ha il suo nome, e se entra in cassaforte se ne va anche lei. */
    fun sharing(document: String?) = File(shareFolder(), listOfNotNull(document, UUID.randomUUID()).joinToString("_")).also { it.mkdirs() }

    /** Il documento di cui è [file], anche se è una copia aperta da dentro un suo archivio. */
    fun documentOf(file: File): String? = library.ownerOf(file) ?: shareFolder().let { s ->
        if (file.startsWith(s)) file.relativeTo(s).invariantSeparatorsPath.substringBefore('/').substringBefore('_', "").ifEmpty { null } else null
    }
}
