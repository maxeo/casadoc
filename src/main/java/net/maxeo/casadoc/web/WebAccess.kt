package net.maxeo.casadoc.web

import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.RemoteSecrets
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.Trashing
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.edit.pageWords
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.web.screen.PhoneScreens
import net.maxeo.casadoc.webedit.EditSite
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * «Dal computer»: accende e spegne il sito, e tiene le sue impostazioni. Si accende solo da [start], cioè da un tocco; si spegne da solo cambiando
 * rete o se nessuno lo usa. Dal thread principale, salvo dove è detto.
 */
class WebAccess(private val app: CasadocApp, /** Il telefono sa inquadrare un codice. */ private val scans: () -> Boolean) {
    /** Quello che la schermata mostra. */
    data class State(
        /** Come si entra. */
        val entry: Entry,
        val port: Int,
        val keepPort: Boolean,
        /** Null finché non la si legge ([load]). */
        val password: String? = null,
        /** L'indirizzo da scrivere, se è acceso. */
        val address: String? = null,
        val starting: Boolean = false,
        val guests: List<Guest> = emptyList(),
        val asking: List<Asking> = emptyList(),
        val shut: Boolean = false,
        /** Chi sta usando l'app dal suo schermo ([screens]). */
        val watching: Guest? = null,
        /** Perché non si è acceso, o si è spento da solo. */
        val problem: UiText? = null,
        /** La porta voluta è occupata: si propone questa. */
        val proposed: Int? = null,
    )

    private class Running(val server: HttpServer, val site: WebSite, val place: LocalAddress)

    private val saved = app.getSharedPreferences("web", Context.MODE_PRIVATE)
    private val secrets = RemoteSecrets(RemoteSecrets.phoneKey("web"))
    private val random = SecureRandom()
    private val storage = PhoneStorage(app)

    // più lunghi del sito: spento e riacceso, un caricamento a metà riprende
    private val uploads = Uploads(SystemClock::elapsedRealtime)
    @Volatile private var running: Running? = null

    /** L'app sullo schermo di un altro telefono. */
    internal val screens = PhoneScreens(app) { show() }
    @Volatile private var password: String? = null
    private var watching: Job? = null
    private var following: Job? = null
    private var files: ContentObserver? = null
    private var closing: Job? = null

    // cresce a ogni accensione e a ogni fine: chi si stava accendendo e intanto è stato fermato lo capisce da qui
    private var turn = 0
    private var listening: ConnectivityManager.NetworkCallback? = null

    private val access = Access({ entry }, { password }, SystemClock::elapsedRealtime, random) { app.scope.launch { show() } }

    // ---------------------------------------------------------------- impostazioni

    @Volatile private var wanted = Entry.entries.firstOrNull { it.name == saved.getString(ENTRY, null) } ?: Entry.CODE

    /** Come si entra. Senza un lettore di codici, al posto del codice c'è la password. */
    val entry: Entry get() = if (wanted == Entry.CODE && !scans()) Entry.PASSWORD else wanted

    val canScan: Boolean get() = scans()

    /** La prima volta è a caso, e poi resta quella. */
    var port: Int = saved.getInt(PORT, 0).takeIf(Ports::valid) ?: Ports.random(random).also { saved.edit().putInt(PORT, it).apply() }
        private set
    var keepPort: Boolean = saved.getBoolean(KEEP, true)
        private set

    private fun idle() = State(entry, port, keepPort, password)
    val state = MutableStateFlow(idle())

    /** Legge la password, che la schermata mostra; se non c'è o non si legge più se ne crea una. */
    suspend fun load() {
        if (password == null) withContext(Dispatchers.IO) { read() }
        again()
    }

    // il Keystore è lento
    private fun read(): String {
        password?.let { return it }
        return (saved.getString(PASSWORD, null)?.let { secrets.open(it, PASSWORD) } ?: Passwords.create(random).also(::save)).also { password = it }
    }

    private fun save(text: String) {
        saved.edit().putString(PASSWORD, secrets.seal(text, PASSWORD)).commit()
    }

    /** Cambia la password; chi era collegato con quella vecchia esce. */
    suspend fun change(text: String) {
        withContext(Dispatchers.IO) { save(text) }
        password = text
        access.clear()
        again()
    }

    /** Le impostazioni nuove nella schermata, senza toccare il resto. */
    private fun again() {
        state.value = state.value.copy(entry = entry, port = port, keepPort = keepPort, password = password)
    }

    /** Un modo di entrare più stretto vale anche per chi c'è già. */
    fun choose(new: Entry) {
        if (new == wanted) return
        wanted = new
        saved.edit().putString(ENTRY, new.name).apply()
        access.clear()
        again()
    }

    fun keep(on: Boolean) {
        keepPort = on
        saved.edit().putBoolean(KEEP, on).apply()
        again()
    }

    /** Cambia la porta; se è acceso si riaccende lì, e chi era collegato esce. */
    fun move(new: Int) {
        require(Ports.valid(new))
        port = new
        saved.edit().putInt(PORT, new).apply()
        again()
        state.value = state.value.copy(proposed = null)
        if (running != null) {
            stop()
            start()
        }
    }

    fun refuse() {
        state.value = state.value.copy(proposed = null)
    }

    // ---------------------------------------------------------------- acceso e spento

    /** Accende. Chi chiama ha già chiesto lo sblocco, se serve. */
    fun start() {
        if (running != null || state.value.starting) return
        state.value = idle().copy(starting = true)
        val mine = ++turn
        app.scope.launch {
            try {
                // la porta di prima si libera solo adesso
                closing?.join()
                val place = withContext(Dispatchers.IO) { LocalAddress.now(away()) } ?: return@launch if (mine == turn) end(UiText(R.string.web_no_network)) else Unit
                if (entry == Entry.PASSWORD) withContext(Dispatchers.IO) { read() }
                access.clear()
                access.reopen()
                val made = withContext(Dispatchers.IO) { open(place) }
                if (mine != turn) {
                    withContext(Dispatchers.IO) { made?.server?.close() }
                    return@launch
                }
                if (made == null) {
                    state.value = idle().copy(proposed = Ports.random(random, port))
                    return@launch
                }
                running = made
                watch(made)
                follow(made)
                show()
                WebService.start(app)
            } catch (e: Exception) {
                AppLog.warning(TAG, LogEvent.WEB, e)
                if (mine == turn) end(UiText(R.string.web_failed))
            }
        }
    }

    // un operatore può dare un indirizzo che sembra di casa, su un'interfaccia dal nome mai visto: lì non si ascolta
    @Suppress("DEPRECATION")
    private fun away(): Set<String> {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return manager.allNetworks.filter { n -> manager.getNetworkCapabilities(n)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
            .mapNotNullTo(HashSet()) { manager.getLinkProperties(it)?.interfaceName }
    }

    /** Null se la porta scelta è occupata. Quella che cambia ogni volta se ne cerca un'altra da sé. */
    private fun open(place: LocalAddress): Running? {
        repeat(if (keepPort) 1 else 10) {
            val p = if (keepPort) port else Ports.random(random)
            try {
                return serve(place, p)
            } catch (e: java.net.BindException) {
                // occupata
            }
        }
        // l'indirizzo può essere sparito proprio adesso: anche quello è un BindException
        if (!place.alive()) throw IOException("rete cambiata")
        return null
    }

    private fun serve(place: LocalAddress, port: Int): Running {
        val host = "${place.address.hostAddress}:$port"
        val shelves = listOf(DocumentShelf(app.library, ::held, ::documentsChanged, { app.lock.on && app.lock.isLocked(it) }) { app.recordings.state.value?.document == it }, phone())
        val site = WebSite({ host }, access, shelves, { entry }, scans, { name -> app.assets.open("web-access/$name").use { it.readBytes() } },
            ::webTexts, ::code, ::picture, SystemClock::elapsedRealtime, uploads, Frames({ asset("viewer/$it") }, { asset("editor/$it") }, { asset("web-access/frame/$it")!! }), { pageWords(tr(R.string.common_text)) }, ::leaves,
            screens, EditSite(app.browserEditing, shelves, SystemClock::elapsedRealtime))
        return Running(HttpServer(place.address, port, allowed = place::near, framed = { it.startsWith(Openings.WAY) }, handle = site::handle), site, place)
    }

    private fun asset(path: String): ByteArray? = try {
        app.assets.open(path).use { it.readBytes() }
    } catch (e: IOException) {
        null
    }

    private fun leaves(file: File): Leaves? = try {
        val pages = PdfPages(file)
        object : Leaves {
            override val count = pages.count
            override fun size(index: Int) = pages.size(index)?.let { it.width to it.height }
            override fun image(index: Int, side: Int) = pages.render(index, side)?.let(Thumbnails::encode)
            override fun close() = pages.close()
        }
    } catch (e: Exception) {
        // rovinato, o chiuso con una password
        AppLog.warning(TAG, LogEvent.WEB, e)
        null
    }

    /** Spegne, e chi era dentro è fuori. */
    fun stop() = end(null)

    private fun end(why: UiText?) {
        val r = running
        running = null
        turn++
        watching?.cancel()
        listening?.let { runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        listening = null
        following?.cancel()
        files?.let(app.contentResolver::unregisterContentObserver)
        files = null
        screens.clear()
        access.clear()
        state.value = idle().copy(problem = why)
        if (r == null) return
        // chiudere un collegamento tocca la rete
        closing = app.scope.launch(Dispatchers.IO) {
            r.server.close()
            r.site.close()
        }
        if (why != null) WebService.tell(app, why)
    }

    private fun show() {
        val r = running ?: return
        // chi è stato scollegato non lascia lo schermo acceso
        if (screens.shown?.guest?.inside == false) return screens.end()
        state.value = idle().copy(address = "http://${r.server.host}", watching = screens.shown?.guest, guests = access.guests, asking = access.asking, shut = access.shut)
    }

    private fun watch(r: Running) {
        val changed = { if (running === r) end(UiText(R.string.web_network_changed)) }
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val seen = ConcurrentHashMap<Network, Boolean>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, links: LinkProperties) {
                val ours = links.linkAddresses.any { it.address == r.place.address }
                if (seen.put(network, ours) == true && !ours) app.scope.launch { changed() }
            }

            // un'altra rete può dare lo stesso indirizzo: conta la rete, non il numero
            override fun onLost(network: Network) {
                if (seen.remove(network) == true) app.scope.launch { changed() }
            }
        }
        try {
            manager.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            listening = callback
        } catch (e: RuntimeException) {
            // ce ne sono troppi: resta il controllo qui sotto
            AppLog.warning(TAG, LogEvent.WEB, e)
        }
        watching = app.scope.launch {
            while (true) {
                delay(EVERY)
                // l'hotspot del telefono per Android non è una rete, e lì nessuno avvisa
                if (!withContext(Dispatchers.IO) { r.place.alive() }) return@launch changed()
                withContext(Dispatchers.IO) {
                    r.site.tidy()
                    uploads.tidy()
                }
                if (r.site.quiet > UNUSED && access.asking.isEmpty()) return@launch end(UiText(R.string.web_idle_stopped))
                show()
            }
        }
    }

    /** Le pagine aperte sanno subito che qualcosa è cambiato: dall'app, o da un'altra app che tocca i file del telefono. */
    private fun follow(r: Running) {
        following = app.scope.launch { merge(app.revision, app.files.revision).collect { r.site.moved() } }
        val observer = object : ContentObserver(null) {
            override fun onChange(self: Boolean) = r.site.moved()
        }
        try {
            app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
            files = observer
        } catch (e: RuntimeException) {
            // restano i cambiamenti fatti da qui
            AppLog.warning(TAG, LogEvent.WEB, e)
        }
    }

    // ---------------------------------------------------------------- chi entra

    /** Il telefono ha inquadrato [text]. Null se non è un codice nostro, o è scaduto. */
    fun scanned(text: String): Guest? = if (running == null) null else access.scanned(text)

    fun answer(asking: Asking, allow: Boolean) = access.answer(asking.id, allow)

    fun disconnect(guest: Guest) = access.disconnect(guest)

    fun reopen() = access.reopen()

    /** Che cosa succede dopo troppe password sbagliate; il codice si nomina solo se il telefono lo sa inquadrare. */
    val shutText: List<Int> get() = listOfNotNull(R.string.web_shut, R.string.web_shut_code.takeIf { scans() })

    // ---------------------------------------------------------------- per il resto dell'app

    /** Si sta caricando, scaricando o spostando qualcosa. Da qualunque thread. */
    val busy: Boolean get() = running?.site?.busy == true

    /** [files] entrano in cassaforte. Da qualunque thread. */
    fun forget(files: Collection<File>) {
        running?.site?.forget(files)
    }

    // ---------------------------------------------------------------- quello che si vede

    private fun phone(): PhoneShelf {
        val operations = FileOperations(::volumeOf)
        val own = listOfNotNull(app.dataDir, app.filesDir, app.cacheDir, app.noBackupFilesDir) + app.getExternalFilesDirs(null).filterNotNull().mapNotNull { it.parentFile } +
            app.externalCacheDirs.filterNotNull() + app.externalMediaDirs.orEmpty().filterNotNull()
        return PhoneShelf({ if (storage.granted()) storage.volumes().map { Memory(it.root, it.name.toString()) } else emptyList() }, own, operations,
            { Trashing(::volumeOf, storage.primary, storage.systemTrash) }, { files ->
                storage.scan(files)
                app.scope.launch { app.files.changed() }
            }, storage::trashed, storage::untrash, ::usual)
    }

    private fun usual() = storage.shortcuts().map { Usual(it.folder, tr(it.label), false) } +
        app.getSharedPreferences("files", Context.MODE_PRIVATE).getString("favorites", "").orEmpty().split('\n').filter { it.isNotEmpty() }.map(::File).map { Usual(it, it.name, true) }

    private fun volumeOf(file: File): File = storage.volumes().map { it.root }.filter { file.startsWith(it) }.maxByOrNull { it.path.length } ?: storage.primary

    /** Quello che è aperto sul telefono, in qualunque editor o visore, o in cui si sta registrando, non si toglie da sotto le mani. Non dal thread principale. */
    private fun held(ids: Set<String>): UiText? {
        app.recordings.state.value?.document?.let { if (it in ids) return UiText(R.string.library_stop_recording_first) }
        // le schermate dicono che cosa hanno aperto solo dal loro thread
        val open = runBlocking(Dispatchers.Main) { listOfNotNull(app.writing?.id) + app.inHand.flatMap { it() } }.firstOrNull { it in ids } ?: return null
        return UiText(R.string.web_held, app.library.summaryOf(open)?.title.orEmpty())
    }

    private fun documentsChanged() {
        app.scope.launch { app.changed() }
    }

    private fun code(text: String): List<String>? = Barcode.QR.modules(text.toByteArray())?.let { m -> (0 until m.height).map { y -> (0 until m.width).joinToString("") { x -> if (m[x, y]) "1" else "0" } } }

    private fun picture(file: File, side: Int): ByteArray? {
        val bitmap = if (side <= SMALL) runBlocking { Thumbnails.of(app, file, side) } else Thumbnails.make(app, file, side)
        // entrato in cassaforte mentre la si faceva: non ne deve restare niente
        if (!file.exists()) {
            Thumbnails.forget(app, file)
            return null
        }
        return bitmap?.let(Thumbnails::encode)
    }

    private companion object {
        const val TAG = "CasadocWeb"
        const val ENTRY = "entry"
        const val PORT = "port"
        const val KEEP = "keepPort"
        const val PASSWORD = "password"
        const val SMALL = 320
        const val EVERY = 5_000L
        const val UNUSED = 15 * 60_000L
    }
}
