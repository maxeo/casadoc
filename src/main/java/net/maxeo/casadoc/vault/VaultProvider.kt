package net.maxeo.casadoc.vault

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.nio.channels.SeekableByteChannel
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.descriptor

/**
 * I file della cassaforte dati a un'altra app, uno per uno. L'indirizzo è un numero a caso: il nome finirebbe nel registro di Android. Vivono
 * in memoria: se l'app muore, o dopo [end], che chiude il contenuto, non li legge più nessuno.
 */
object VaultShares {
    internal class Shared(val content: Content, val mime: String) {
        val reading = AtomicInteger()
        @Volatile var taken = false
    }

    private val all = ConcurrentHashMap<String, Shared>()

    private fun authority(context: Context) = "${context.packageName}.vault"

    fun isOurs(context: Context, uri: Uri?) = uri?.authority == authority(context)

    fun add(context: Context, content: Content, mime: String): Uri = Uri.Builder().scheme("content").authority(authority(context)).appendPath(put(content, mime)).build()

    // l'indirizzo senza Android, così si prova sul PC
    internal fun put(content: Content, mime: String): String = UUID.randomUUID().toString().also { all[it] = Shared(content, mime) }

    internal fun find(token: String): Shared? = all[token]

    internal fun find(uri: Uri): Shared? = token(uri)?.let(::find)

    private fun token(uri: Uri) = uri.pathSegments.singleOrNull()

    /**
     * Aspetta che chi li ha ricevuti li legga: uscendo da CasaDoc la cassaforte si chiude, ma l'app scelta comincia solo allora. Da aperta non c'è
     * fretta: si chiude da sola uscendo, e fermare prima chi legge taglierebbe un video o un documento lungo che si sta guardando.
     */
    suspend fun served(uri: Uri, open: () -> Boolean) = served(token(uri)!!, SystemClock::elapsedRealtime, open)

    // [now] va avanti anche col telefono addormentato: contando le attese i dieci minuti diventerebbero ore
    internal suspend fun served(token: String, now: () -> Long, open: () -> Boolean) {
        var closed: Long? = null
        while (true) {
            if (!open()) {
                val at = now()
                val waited = at - (closed ?: at.also { closed = it })
                val shares = listOfNotNull(find(token))
                if (waited >= LONGEST || shares.all { it.reading.get() == 0 && (it.taken || waited >= PATIENCE) }) return
            }
            delay(500)
        }
    }

    fun end(context: Context, uri: Uri) {
        token(uri)?.let(::drop)
        context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    internal fun drop(token: String) {
        (all.remove(token)?.content as? AutoCloseable)?.close()
    }

    // chi non l'ha ancora aperto dopo un minuto dalla chiusura non lo aprirà; chi legge ha dieci minuti
    private const val PATIENCE = 60_000
    private const val LONGEST = 600_000
}

/** Sa quando chi legge ha finito. */
private class Counted(private val shared: VaultShares.Shared) : Content by shared.content {
    override fun channel(): SeekableByteChannel {
        val base = shared.content.channel()
        shared.reading.incrementAndGet()
        shared.taken = true
        return object : SeekableByteChannel by base {
            private var closed = false
            override fun close() {
                if (!closed) shared.reading.decrementAndGet()
                closed = true
                base.close()
            }
        }
    }
}

/** Dà alle altre app i [VaultShares], in sola lettura e solo a chi ha il permesso per quell'indirizzo. */
class VaultProvider : ContentProvider() {
    override fun onCreate() = true

    // CasaDoc stesso non lo legge: un file della cassaforte rimandato qui diventerebbe una copia in chiaro
    private fun shared(uri: Uri): VaultShares.Shared {
        if (Binder.getCallingUid() == Process.myUid()) throw SecurityException()
        return VaultShares.find(uri) ?: throw FileNotFoundException()
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException()
        return try {
            Counted(shared(uri)).descriptor(context!!)
        } catch (e: java.io.IOException) {
            // il messaggio potrebbe dire di che file si tratta
            throw FileNotFoundException()
        }
    }

    override fun getType(uri: Uri): String? = runCatching { shared(uri).mime }.getOrNull()

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor {
        val s = shared(uri)
        val columns = (projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(), 1).apply { addRow(columns.map { if (it == OpenableColumns.SIZE) s.content.size else s.content.name }) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = throw UnsupportedOperationException()
}
