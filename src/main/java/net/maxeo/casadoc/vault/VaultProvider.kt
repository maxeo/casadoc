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
 * in memoria: se l'app muore, o dopo [end], non li legge più nessuno.
 */
object VaultShares {
    internal class Shared(val content: Content, val mime: String) {
        val reading = AtomicInteger()
        @Volatile var taken = false
    }

    private val all = ConcurrentHashMap<String, Shared>()

    private fun authority(context: Context) = "${context.packageName}.vault"

    fun isOurs(context: Context, uri: Uri?) = uri?.authority == authority(context)

    fun add(context: Context, content: Content, mime: String): Uri {
        val token = UUID.randomUUID().toString()
        all[token] = Shared(content, mime)
        return Uri.Builder().scheme("content").authority(authority(context)).appendPath(token).build()
    }

    internal fun find(uri: Uri): Shared? = uri.pathSegments.singleOrNull()?.let(all::get)

    /** Aspetta che chi li ha ricevuti li legga: uscendo da CasaDoc la cassaforte si chiude, ma l'app scelta comincia solo allora. */
    suspend fun served(uris: List<Uri>, open: () -> Boolean) {
        var waited = 0
        while (waited < LONGEST) {
            val shares = uris.mapNotNull(::find)
            if (!open() && (shares.all { it.taken && it.reading.get() == 0 } || waited >= PATIENCE && shares.all { it.reading.get() == 0 })) return
            delay(500)
            // da aperta non c'è fretta
            if (!open()) waited += 500
        }
    }

    fun end(context: Context, uris: List<Uri>) {
        for (uri in uris) {
            uri.pathSegments.singleOrNull()?.let(all::remove)
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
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
