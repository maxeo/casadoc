package net.maxeo.casadoc.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.decode.PsdPreview
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Come si fa un'anteprima da conservare, già piccola e compressa. Sul telefono la fa photo/, nelle prove una finta. */
interface ThumbnailMaker {
    /** Da un'immagine già pronta (JPEG, PNG, WebP); con [swapped] rosso e blu sono scambiati. null se non si legge. */
    fun fromImage(bytes: ByteArray, side: Int, swapped: Boolean = false): ByteArray?

    /** Da un file intero sul telefono: una foto o un PDF. */
    fun fromFile(file: File, side: Int): ByteArray?
}

/**
 * Le anteprime dei file dei collegamenti, in [folder]: `collegamento/impronta`, dove l'impronta è quella di [RemoteCache] più il lato. Oltre [limit]
 * byte vanno via quelle guardate da più tempo. Una voce senza versione né data e misura non si conserva: non si saprebbe quando è vecchia.
 *
 * Prima l'anteprima del servizio; se non ne fa, per foto e PDF il file intero ([WHOLE] al più, mai sulla rete a consumo, [metered]), o la copia
 * che c'è già in [copies]. Dei psd basta la miniatura che hanno in testa. Bloccante.
 */
class RemoteThumbnails(private val folder: File, private val maker: ThumbnailMaker, private val metered: () -> Boolean, private val copies: RemoteCache? = null, private val limit: Long = LIMIT) {
    private var used = -1L

    /** Se vale la pena chiederla: video e audio solo al servizio, che magari la fa. */
    fun wanted(e: RemoteEntry): Boolean = !e.folder && (e.converted || kindOf(e) in setOf(FileKind.PHOTO, FileKind.VIDEO, FileKind.PDF))

    /** Come si chiama nella memoria di chi la mostra. */
    fun key(account: String, e: RemoteEntry, side: Int): String =
        MessageDigest.getInstance("SHA-256").digest("${e.id}\n${e.version}\n${e.size}\n${e.modified}\n$side".toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private fun known(e: RemoteEntry) = e.version != null || e.modified != null && e.size != null

    private fun place(account: String, e: RemoteEntry, side: Int) = File(folder, "$account/${key(account, e, side)}")

    /** Quella su disco, senza chiedere niente a nessuno. */
    fun cached(account: String, e: RemoteEntry, side: Int): ByteArray? {
        if (!known(e)) return null
        val f = place(account, e, side)
        return try {
            f.readBytes().also { f.setLastModified(System.currentTimeMillis()) }
        } catch (_: IOException) {
            null
        }
    }

    /** L'anteprima di [e], fatta adesso se non c'è; null se non se ne può fare una. I guai della rete arrivano come [RemoteException]. */
    fun load(account: String, store: RemoteStore, e: RemoteEntry, side: Int): ByteArray? {
        cached(account, e, side)?.let { return it }
        if (!wanted(e)) return null
        val made = store.thumbnail(e, side)?.use { s -> capped(s, SERVICE)?.let { maker.fromImage(it, side) } } ?: fromContent(account, store, e, side)
        if (made != null && known(e)) save(place(account, e, side), made)
        return made
    }

    private fun fromContent(account: String, store: RemoteStore, e: RemoteEntry, side: Int): ByteArray? {
        val kind = kindOf(e)
        if (e.converted || kind != FileKind.PHOTO && kind != FileKind.PDF) return null
        copies?.copyOf(account, e)?.let { return maker.fromFile(it, side) }
        if (FileTypes.extensionOf(e.name) in PSD) {
            // la miniatura è in testa: basta leggere l'inizio, anche sulla rete a consumo
            store.read(e.id).use { PsdPreview.find(it) }?.let { found -> maker.fromImage(found.jpeg, side, found.swapped)?.let { return it } }
        }
        if ((e.size ?: 0) > WHOLE || metered()) return null
        val work = File(folder, ".work").also { it.mkdirs() }
        // il nome tiene l'estensione: dice ai lettori che cos'è
        val file = File(work, "${UUID.randomUUID()}.${FileTypes.extensionOf(e.name)}")
        try {
            val bytes = store.read(e.id).use { capped(it, WHOLE) } ?: return null
            file.writeBytes(bytes)
            return maker.fromFile(file, side)
        } finally {
            file.delete()
        }
    }

    /** Tutto lo stream se non supera [max] byte, se no null. */
    private fun capped(s: InputStream, max: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(65536)
        while (true) {
            val n = s.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            if (out.size() > max) return null
        }
    }

    private fun save(to: File, bytes: ByteArray) {
        val part = File(to.path + "-" + UUID.randomUUID())
        try {
            to.parentFile?.mkdirs()
            part.writeBytes(bytes)
            if (!part.renameTo(to)) part.delete()
            trim(to)
        } catch (_: IOException) {
            // disco pieno: l'anteprima si vede lo stesso, solo non resta
            part.delete()
        }
    }

    /** Passato il limite se ne vanno quelle non guardate da più tempo, fino a tre quarti. */
    @Synchronized private fun trim(added: File) {
        fun all() = folder.listFiles().orEmpty().filter { it.isDirectory && it.name != ".work" }.flatMap { it.listFiles().orEmpty().toList() }
        used = if (used < 0) all().sumOf { it.length() } else used + added.length()
        if (used <= limit) return
        val files = all().sortedBy { it.lastModified() }
        used = files.sumOf { it.length() }
        for (f in files) {
            if (used <= limit * 3 / 4) break
            used -= f.length()
            f.delete()
        }
    }

    /** Il collegamento è stato tolto: le sue anteprime vanno via con lui. */
    @Synchronized fun forget(account: String) {
        File(folder, account).deleteRecursively()
        used = -1
    }

    private fun kindOf(e: RemoteEntry) = FileTypes.of(e.name)?.kind

    companion object {
        const val LIMIT = 100L * 1024 * 1024
        /** Oltre, il file intero non si scarica per farne un'anteprima. */
        const val WHOLE = 10L * 1024 * 1024
        /** Un'anteprima del servizio più grande di così non è un'anteprima. */
        private const val SERVICE = 4L * 1024 * 1024
        private val PSD = setOf("psd", "psb")
    }
}

/**
 * Le anteprime di una cartella aperta, finché ci si resta. Al più [TURNS] richieste insieme; una che non riesce non si rifà, con BUSY ci si ferma
 * un po', con OFFLINE o AUTH si smette. [use] presta il collegamento; chi non vuole più un'anteprima annulla la coroutine, e la richiesta si ferma.
 */
class RemoteThumbnailSession(private val thumbnails: RemoteThumbnails, private val account: String, private val side: Int, private val use: ((RemoteStore) -> ByteArray?) -> ByteArray?) {
    private val turns = Semaphore(TURNS)
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var stopped = false
    @Volatile private var until = 0L

    fun wanted(e: RemoteEntry) = thumbnails.wanted(e)

    fun key(e: RemoteEntry) = thumbnails.key(account, e, side)

    suspend fun get(e: RemoteEntry): ByteArray? {
        if (!thumbnails.wanted(e)) return null
        // quelle su disco si vedono subito, anche senza rete
        withContext(Dispatchers.IO) { thumbnails.cached(account, e, side) }?.let { return it }
        val id = "${e.id}\n${e.version}"
        if (stopped || id in failed) return null
        return turns.withPermit { fetch(e, id) }
    }

    private suspend fun fetch(e: RemoteEntry, id: String): ByteArray? {
        repeat(3) {
            val wait = until - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            if (stopped || id in failed) return null
            try {
                return runInterruptible(Dispatchers.IO) { use { thumbnails.load(account, it, e, side) } }.also { if (it == null) failed += id }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                // annullata: non è un'anteprima che non c'è, se si torna a vederla si chiede ancora
                currentCoroutineContext().ensureActive()
                when ((x as? RemoteException)?.problem) {
                    RemoteProblem.BUSY -> {
                        until = System.currentTimeMillis() + pause
                        return@repeat
                    }
                    RemoteProblem.OFFLINE, RemoteProblem.AUTH, RemoteProblem.CERTIFICATE -> stopped = true
                    else -> {}
                }
                failed += id
                return null
            }
        }
        failed += id
        return null
    }

    companion object {
        const val TURNS = 3
        /** Quanto si aspetta quando il servizio dice di rallentare; le prove lo accorciano. */
        @Volatile internal var pause = 5_000L
    }
}
