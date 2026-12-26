package net.maxeo.casadoc.cloud

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.RemoteThumbnailMaker
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** I collegamenti dell'app: quelli salvati, quelli aperti adesso e i file scaricati. Finché nessuno ne usa uno non si connette a niente. */
class Remotes(private val context: Context, private val scope: CoroutineScope, dispose: (File) -> Unit, shown: () -> Set<File>) {
    private val accounts = RemoteAccounts(File(context.filesDir, "cloud/accounts.json"), RemoteSecrets())
    val cache = RemoteCache(File(context.cacheDir, FOLDER), dispose = dispose, open = shown)
    val thumbnails = RemoteThumbnails(File(context.cacheDir, "$FOLDER-thumbnails"), RemoteThumbnailMaker(context), ::metered, cache)

    /** Sulla rete a consumo i file interi non si scaricano per farne anteprime. Se non si sa, si fa come se lo fosse. */
    private fun metered(): Boolean = try {
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true
    } catch (_: SecurityException) {
        true
    }

    /** null finché non si sono letti. */
    val list = MutableStateFlow<List<SavedRemote>?>(null)

    /** Uno aperto; [users] lo stanno usando. */
    internal class Open(val store: RemoteStore) {
        var users = 0
        var turn = 0
        var retired = false
    }

    private val open = HashMap<String, Open>()

    /** Rilegge l'elenco. Bloccante, come tutto qui. */
    fun load() {
        list.value = accounts.list()
    }

    fun find(id: String): SavedRemote? = (list.value ?: accounts.list()).firstOrNull { it.account.id == id }

    @Synchronized fun save(account: RemoteAccount) {
        accounts.save(account)
        retire(account.id)
        load()
    }

    fun rename(id: String, name: String) {
        accounts.rename(id, name)
        load()
    }

    /** Toglie il collegamento e quello che se ne era scaricato; di là non cambia niente. */
    fun remove(id: String) {
        val gone = find(id)
        accounts.remove(id)
        // il permesso dato nella pagina del servizio si toglie anche di là, senza far aspettare
        if (gone != null && !gone.locked) RemoteStores.signIn(gone.account.kind)?.let { scope.launch(Dispatchers.IO) { it.revoke(gone.account) } }
        retire(id)
        cache.forget(id)
        thumbnails.forget(id)
        load()
    }

    /** Un collegamento preso in uso: va chiuso appena finito. */
    inner class Hold internal constructor(private val id: String, private val o: Open) : Closeable {
        val store: RemoteStore get() = o.store
        private var closed = false

        override fun close() {
            synchronized(open) {
                if (closed) return
                closed = true
                o.users--
                if (o.retired) {
                    if (o.users == 0) shut(o)
                    return
                }
                val turn = ++o.turn
                // passando da una cartella all'altra resta aperto; poi non deve restare niente acceso
                scope.launch {
                    delay(IDLE)
                    synchronized(open) { if (o.users == 0 && o.turn == turn && open[id] === o) open.remove(id)?.let(::shut) }
                }
            }
        }
    }

    fun hold(id: String): Hold {
        synchronized(open) { open[id]?.let { return take(id, it) } }
        val saved = find(id) ?: throw FileProblem(UiText(R.string.cloud_gone))
        if (saved.locked) throw FileProblem(UiText(R.string.cloud_locked))
        var used = saved.account
        val store = RemoteStores.open(used) { token -> renew(used, token)?.let { used = it } }
        // se intanto un altro lo ha aperto vale il suo: questo non si è ancora connesso
        return synchronized(open) { take(id, open.getOrPut(id) { Open(store) }) }
    }

    private fun take(id: String, o: Open): Hold {
        o.users++
        return Hold(id, o)
    }

    inline fun <T> use(id: String, block: (RemoteStore) -> T): T = hold(id).use { block(it.store) }

    private fun retire(id: String) = synchronized(open) {
        open.remove(id)?.let {
            it.retired = true
            if (it.users == 0) shut(it)
        }
    }

    private fun shut(o: Open) {
        scope.launch(Dispatchers.IO) { runCatching { o.store.close() } }
    }

    /** Conserva il token rinnovato di [used]; se intanto il collegamento è cambiato vale quello nuovo, e qui non si tocca niente. */
    @Synchronized private fun renew(used: RemoteAccount, token: String): RemoteAccount? {
        if (accounts.find(used.id)?.account != used) return null
        return used.copy(fields = used.fields + (RemoteField.TOKEN to token)).also {
            accounts.save(it)
            load()
        }
    }

    // ---------------------------------------------------------------- video e audio a pezzi

    /** Un file che si guarda senza scaricarlo. */
    class Stream(val account: String, val entry: RemoteEntry)

    /** Il nome con cui i lettori chiedono [entry]: non c'è un file vero, così nessuno può scambiarlo per una copia intera. */
    fun stream(account: String, entry: RemoteEntry): File =
        File(context.cacheDir, "$FOLDER-stream/${UUID.randomUUID()}/${FileNames.clean(entry.name)}").also { streams[it.path] = Stream(account, entry) }

    companion object {
        private const val FOLDER = "remote"
        private const val IDLE = 60_000L
        private val streams = ConcurrentHashMap<String, Stream>()

        fun streamOf(file: File): Stream? = streams[file.path]
    }
}
