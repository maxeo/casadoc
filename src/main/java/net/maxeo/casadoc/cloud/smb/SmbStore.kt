package net.maxeo.casadoc.cloud.smb

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_DIRECTORY
import com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_REPARSE_POINT
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.share.DiskEntry
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File
import net.maxeo.casadoc.cloud.*
import java.io.InputStream
import java.util.EnumSet

/**
 * Una cartella condivisa di Windows, di un NAS o di Samba (SMB 2 e 3). Gli id sono percorsi dentro la condivisione, con «/». Un file si carica
 * con un nome provvisorio e prende il suo quando è intero; è il server a rifiutare un nome già preso. La versione è l'ora dell'ultima
 * scrittura, al decimo di microsecondo, con la grandezza.
 */
class SmbStore(account: RemoteAccount) : RemoteStore {
    private val link = SmbLink(account)

    // «condivisa/cartella» scritto nel campo della condivisione vale come cartella di partenza
    override val root = (segments(account.field(RemoteField.SHARE).replace('\\', '/')).drop(1) + segments(account.field(RemoteField.FOLDER).replace('\\', '/'))).joinToString("/")
    override val features = setOf(RemoteFeature.RANGE, RemoteFeature.MOVE, RemoteFeature.SPACE)

    override fun check() {
        list(root)
    }

    private fun <T> onShare(block: (DiskShare) -> T): T = remotely {
        val o = open()
        guarded(o) { block(o.share) }
    }

    private fun open() = try {
        link.get()
    } catch (e: SMBApiException) {
        throw said(e)
    }

    private fun said(e: SMBApiException) = RemoteException(problem(e.statusCode), "SMB ${"%08x".format(e.statusCode)}", e)

    /** Come [use], ma chiude davvero anche a thread interrotto: se no il file resterebbe aperto sul server, e nessuno potrebbe toccarlo. */
    private inline fun <T> DiskEntry.closing(block: (DiskEntry) -> T): T {
        val result = try {
            block(this)
        } catch (e: Throwable) {
            tidy { close() }
            throw e
        }
        close()
        return result
    }

    /**
     * L'interruzione sveglia da sé chi aspetta una risposta, e il collegamento resta buono per gli altri; solo se dopo un poco non è bastato
     * (rete ferma mentre si scrive) si chiude il socket.
     */
    private fun <T> guarded(o: SmbLink.Open, block: () -> T): T = try {
        var waited = 0
        abortable({ if (++waited > 10) o.cut() }, block)
    } catch (e: SMBApiException) {
        throw said(e)
    } catch (e: Exception) {
        val r = remote(e)
        if (r.problem == RemoteProblem.OFFLINE && !Thread.currentThread().isInterrupted) link.drop(o)
        throw r
    }

    private fun problem(status: Long) = when (status) {
        0xC000006D, 0xC000006E, 0xC0000064, 0xC000006A, 0xC000006F, 0xC0000070, 0xC0000071, 0xC0000072, 0xC0000193, 0xC0000224, 0xC0000234, 0xC000015B -> RemoteProblem.AUTH
        0xC0000022, 0xC0000061, 0xC00000A2 -> RemoteProblem.FORBIDDEN
        0xC0000034, 0xC000003A, 0xC000000F, 0xC0000225, 0xC00000CC, 0xC0000103, 0xC0000056 -> RemoteProblem.NOT_FOUND
        0xC0000035 -> RemoteProblem.EXISTS
        0xC0000043, 0xC0000054, 0xC00000D0, 0xC0000121 -> RemoteProblem.BUSY
        0xC000007F, 0xC0000044, 0xC0000802 -> RemoteProblem.FULL
        0xC0000033, 0xC00000BB, 0xC00000BA, 0xC00000D4 -> RemoteProblem.UNSUPPORTED
        0xC0000203, 0xC000035C, 0xC00000C9 -> RemoteProblem.OFFLINE
        else -> RemoteProblem.BROKEN
    }

    private fun win(id: String) = id.replace('/', '\\')

    private fun child(folder: String, name: String) = if (folder.isEmpty()) name else "$folder/$name"

    /** Windows non ammette questi caratteri; «\» e «:» indicherebbero un altro posto. */
    private fun named(name: String) = checkedName(name).also { n ->
        if (n.any { it < ' ' || it in "\\:*?\"<>|" }) throw RemoteException(RemoteProblem.UNSUPPORTED, "carattere non ammesso")
    }

    private fun entry(id: String, folder: Boolean, size: Long, time: com.hierynomus.msdtyp.FileTime) =
        RemoteEntry(id, id.substringAfterLast('/'), folder, if (folder) null else size, time.toEpochMillis(), if (folder) null else "${time.windowsTimeStamp}-$size")

    private fun get(s: DiskShare, id: String): RemoteEntry {
        if (id.isEmpty()) return RemoteEntry(id, "", true)
        val i = s.getFileInformation(win(id))
        return entry(id, i.standardInformation.isDirectory, i.standardInformation.endOfFile, i.basicInformation.lastWriteTime)
    }

    private fun getOrNull(s: DiskShare, id: String) = try {
        get(s, id)
    } catch (e: SMBApiException) {
        if (problem(e.statusCode) == RemoteProblem.NOT_FOUND) null else throw e
    }

    override fun list(folder: String, next: String?): RemotePage = onShare { s ->
        RemotePage(s.list(win(folder)).mapNotNull { f ->
            if (!isName(f.fileName) || '\\' in f.fileName) null else entry(child(folder, f.fileName), f.fileAttributes and FILE_ATTRIBUTE_DIRECTORY.value != 0L, f.endOfFile, f.lastWriteTime)
        }.also { if (it.size > MAX_ENTRIES) throw RemoteException(RemoteProblem.BROKEN, "elenco troppo lungo") })
    }

    override fun entry(id: String): RemoteEntry = onShare { get(it, id) }

    private val everyone = EnumSet.allOf(SMB2ShareAccess::class.java)

    override fun read(id: String, from: Long): InputStream = remotely {
        val o = open()
        guarded(o) {
            val file = o.share.openFile(win(id), EnumSet.of(AccessMask.GENERIC_READ), null, everyone, SMB2CreateDisposition.FILE_OPEN, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE))
            val left = try {
                maxOf(0, file.length - from)
            } catch (e: Exception) {
                tidy { file.close() }
                throw e
            }
            RemoteInput(Content(o, file, from), left, {})
        }
    }

    /** Legge a blocchi da 1 MB: una richiesta per ogni piccola lettura sarebbe lentissima. */
    private inner class Content(private val o: SmbLink.Open, private val file: File, private var at: Long) : InputStream() {
        private val buffer = ByteArray(1024 * 1024)
        private var pos = 0
        private var end = 0

        override fun read() = throw UnsupportedOperationException()

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos == end) {
                val n = guarded(o) { file.read(buffer, at) }
                if (n <= 0) return -1
                at += n
                pos = 0
                end = n
            }
            val n = minOf(len, end - pos)
            buffer.copyInto(b, off, pos, pos + n)
            pos += n
            return n
        }

        override fun close() {
            if (o.alive) tidy { abortable(o::cut) { file.close() } }
        }
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        val id = replacing?.id ?: child(folder, named(name))
        val part = child(id.substringBeforeLast('/', ""), partName())
        val data = ExactSource(source, size)
        var made = false
        try {
            return onShare { s ->
                ready(s, id, replacing)
                s.openFile(win(part), EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), null, EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_CREATE, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).also { made = true }.closing { f ->
                    f as File
                    var at = 0L
                    while (data.left > 0) {
                        val chunk = data.chunk(1024 * 1024)
                        if (f.write(chunk, at) != chunk.size.toLong()) throw RemoteException(RemoteProblem.BROKEN, "scrittura incompleta")
                        at += chunk.size
                    }
                }
                ready(s, id, replacing)
                rename(s, part, id, replacing != null)
                made = false
                get(s, id)
            }
        } catch (e: RemoteException) {
            if (made) tidy { onShare { remove(it, part, false) } }
            throw e
        }
    }

    private fun ready(s: DiskShare, id: String, replacing: RemoteEntry?) {
        val now = getOrNull(s, id)
        if (replacing == null) {
            if (now != null) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        } else if (now == null || now.folder || changed(replacing, now)) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
    }

    private fun open(s: DiskShare, id: String, vararg options: SMB2CreateOptions): DiskEntry =
        s.open(win(id), EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES), null, everyone, SMB2CreateDisposition.FILE_OPEN, options.toSet())

    private fun rename(s: DiskShare, from: String, to: String, replace: Boolean) = open(s, from).closing { it.rename(win(to), replace) }

    override fun createFolder(folder: String, name: String): RemoteEntry = onShare { s ->
        val id = child(folder, named(name))
        s.mkdir(win(id))
        get(s, id)
    }

    override fun rename(entry: RemoteEntry, name: String) = relocate(entry, child(entry.id.substringBeforeLast('/', ""), named(name)))

    override fun move(entry: RemoteEntry, folder: String) = relocate(entry, child(folder, entry.name))

    private fun relocate(entry: RemoteEntry, id: String): RemoteEntry {
        if (entry.folder && id != entry.id) checkNotInside(entry.id, id)
        return onShare { s ->
            if (id != entry.id) rename(s, entry.id, id, false)
            get(s, id)
        }
    }

    override fun delete(entry: RemoteEntry) {
        if (entry.id == root) throw RemoteException(RemoteProblem.UNSUPPORTED, "la cartella di partenza non si cancella")
        onShare { s -> if (entry.folder) empty(s, entry.id, 0) else remove(s, entry.id, false) }
    }

    private fun empty(s: DiskShare, folder: String, depth: Int) {
        if (depth > 200) throw RemoteException(RemoteProblem.UNSUPPORTED, "cartelle troppo profonde")
        for (f in s.list(win(folder))) {
            if (f.fileName == "." || f.fileName == "..") continue
            if (!isName(f.fileName) || '\\' in f.fileName) throw RemoteException(RemoteProblem.BROKEN, "nome non ammesso")
            val isFolder = f.fileAttributes and FILE_ATTRIBUTE_DIRECTORY.value != 0L
            // di un collegamento si toglie solo quello, mai la cartella a cui porta
            if (isFolder && f.fileAttributes and FILE_ATTRIBUTE_REPARSE_POINT.value == 0L) empty(s, child(folder, f.fileName), depth + 1) else remove(s, child(folder, f.fileName), isFolder)
        }
        remove(s, folder, true)
    }

    private fun remove(s: DiskShare, id: String, folder: Boolean) =
        open(s, id, SMB2CreateOptions.FILE_OPEN_REPARSE_POINT, if (folder) SMB2CreateOptions.FILE_DIRECTORY_FILE else SMB2CreateOptions.FILE_NON_DIRECTORY_FILE).closing { it.deleteOnClose() }

    override fun space(): RemoteSpace? = onShare { s -> s.shareInformation.let { RemoteSpace(it.totalSpace - it.freeSpace, it.totalSpace - it.freeSpace + it.callerFreeSpace) } }

    override fun close() = link.close()
}
