package net.maxeo.casadoc.cloud.sftp

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import net.maxeo.casadoc.cloud.*
import java.io.InputStream

/**
 * SFTP. Gli id sono percorsi assoluti sul server. Un file si carica con un nome provvisorio e prende il suo solo quando è intero. Il
 * protocollo non ha versioni: valgono data (al secondo) e grandezza, ricontrollate subito prima di rinominare.
 */
class SftpStore(private val account: RemoteAccount) : RemoteStore {
    private val links = SftpLinks(account)

    /** «.» è la cartella dell'utente, che si sa solo collegandosi. */
    override val root = "."
    override val features = setOf(RemoteFeature.RANGE, RemoteFeature.MOVE, RemoteFeature.SPACE)
    @Volatile private var home: String? = null

    override fun check() = onChannel { c -> c.stat(q(path(c, root))).let { if (!it.isDir) throw RemoteException(RemoteProblem.NOT_FOUND, "non è una cartella") } }

    private fun <T> onChannel(block: (ChannelSftp) -> T): T = remotely {
        val c = links.take()
        // dopo un guaio il canale può avere ancora risposte in arrivo: si riusa solo se il server ha risposto con un no
        var good = false
        try {
            abortable(c::disconnect) { block(c) }.also { good = true }
        } catch (e: SftpException) {
            good = e.cause == null && e.id != ChannelSftp.SSH_FX_FAILURE
            throw problem(e)
        } catch (e: RemoteException) {
            good = true
            throw e
        } finally {
            links.give(c, good)
        }
    }

    private fun problem(e: SftpException): Exception {
        if (e.cause != null) return e.cause as? Exception ?: e
        return RemoteException(
            when (e.id) {
                ChannelSftp.SSH_FX_NO_SUCH_FILE -> RemoteProblem.NOT_FOUND
                ChannelSftp.SSH_FX_PERMISSION_DENIED -> RemoteProblem.FORBIDDEN
                ChannelSftp.SSH_FX_OP_UNSUPPORTED -> RemoteProblem.UNSUPPORTED
                ChannelSftp.SSH_FX_NO_CONNECTION, ChannelSftp.SSH_FX_CONNECTION_LOST -> RemoteProblem.OFFLINE
                // la versione 5 del protocollo ha anche questi
                14, 15 -> RemoteProblem.FULL
                else -> RemoteProblem.BROKEN
            },
            "SFTP ${e.id}",
        )
    }

    /** JSch interpreta «*», «?» e «\» nei percorsi: qui sono sempre nomi. */
    private fun q(path: String) = path.replace(Regex("""[\\*?]"""), """\\$0""")

    private fun path(c: ChannelSftp, id: String): String {
        if (id != root) return id
        return home ?: run {
            val folder = account.field(RemoteField.FOLDER)
            val more = segments(folder).joinToString("/")
            (if (folder.startsWith("/")) "/$more" else c.realpath(".").trimEnd('/') + if (more.isEmpty()) "" else "/$more").ifEmpty { "/" }.also { home = it }
        }
    }

    private fun child(folder: String, name: String) = folder.trimEnd('/') + "/" + name

    private fun entry(id: String, name: String, a: SftpATTRS) = if (a.isDir) RemoteEntry(id, name, true, modified = a.mTime.toUInt().toLong() * 1000)
    else RemoteEntry(id, name, false, a.size, a.mTime.toUInt().toLong() * 1000, "${a.mTime.toUInt()}-${a.size}")

    override fun list(folder: String, next: String?): RemotePage = onChannel { c ->
        val at = path(c, folder)
        if (!c.stat(q(at)).isDir) throw RemoteException(RemoteProblem.NOT_FOUND, "non è una cartella")
        val found = ArrayList<Pair<String, SftpATTRS>>()
        c.ls(q(at)) { e ->
            if (found.size >= MAX_ENTRIES) throw RemoteException(RemoteProblem.BROKEN, "elenco troppo lungo")
            if (isName(e.filename)) found += e.filename to e.attrs
            ChannelSftp.LsEntrySelector.CONTINUE
        }
        RemotePage(found.mapNotNull { (name, own) ->
            val id = child(at, name)
            // di un collegamento conta dove porta; se non porta da nessuna parte, o è un dispositivo, non c'è niente da aprire
            val a = if (own.isLink) statOrNull(c, id) ?: return@mapNotNull null else own
            if (a.isDir || a.isReg) entry(id, name, a) else null
        })
    }

    private fun statOrNull(c: ChannelSftp, path: String, link: Boolean = false): SftpATTRS? = try {
        if (link) c.lstat(q(path)) else c.stat(q(path))
    } catch (e: SftpException) {
        if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) null else throw e
    }

    override fun entry(id: String): RemoteEntry = onChannel { c -> read(c, id) }

    private fun read(c: ChannelSftp, id: String) = path(c, id).let { entry(id, it.substringAfterLast('/'), c.stat(q(it))) }

    override fun read(id: String, from: Long): InputStream = remotely {
        val c = links.take()
        try {
            abortable(c::disconnect) {
                val a = c.stat(q(id))
                if (!a.isReg) throw RemoteException(RemoteProblem.UNSUPPORTED, "non è un file")
                val left = maxOf(0, a.size - from)
                // finito il file JSch chiude da sé e il canale torna buono; lasciato a metà no
                val input = c.get(q(id), null, from)
                var whole = false
                RemoteInput(object : InputStream() {
                    var at = 0L
                    override fun read() = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int) = input.read(b, off, len).also { if (it > 0) at += it }
                    override fun close() {
                        if (at < left) return
                        input.close()
                        whole = true
                    }
                }, left, c::disconnect) { links.give(c, whole) }
            }
        } catch (e: Exception) {
            links.give(c, false)
            throw if (e is SftpException) problem(e) else e
        }
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        val id = onChannel { c -> replacing?.id ?: child(path(c, folder), checkedName(name)) }
        val data = ExactSource(source, size)
        var part: String? = null
        try {
            return onChannel { c ->
                val old = ready(c, id, replacing)
                // se è un collegamento si sostituisce il file a cui porta
                val target = if (old == null) id else c.realpath(q(id))
                part = child(target.substringBeforeLast('/'), partName())
                c.put(data, q(part!!), ChannelSftp.OVERWRITE)
                if (data.left > 0 || c.stat(q(part!!)).size != size) throw RemoteException(RemoteProblem.BROKEN, "caricamento incompleto")
                if (old != null) try { c.chmod(old.permissions and 511, q(part!!)) } catch (_: SftpException) { }
                ready(c, id, replacing)
                put(c, part!!, target, old != null)
                part = null
                read(c, id)
            }
        } catch (e: RemoteException) {
            val left = part ?: throw e
            if (e.problem != RemoteProblem.OFFLINE || Thread.currentThread().isInterrupted) {
                // il server dice solo «non riuscito»: se manca lo spazio lo si vede da quanto ce n'è
                var full = false
                tidy { onChannel { c -> full = e.problem == RemoteProblem.BROKEN && c.statVFS(q(left)).availForNonRoot * 1024 < minOf(size, 1024 * 1024) } }
                tidy { onChannel { c -> c.rm(q(left)) } }
                if (full && data.left < size) throw RemoteException(RemoteProblem.FULL, "spazio finito", e)
            }
            throw e
        }
    }

    private fun ready(c: ChannelSftp, id: String, replacing: RemoteEntry?): SftpATTRS? {
        if (replacing == null) {
            if (statOrNull(c, id, link = true) != null) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
            return null
        }
        val a = statOrNull(c, id)
        if (a == null || a.isDir || changed(replacing, entry(id, replacing.name, a))) throw RemoteException(RemoteProblem.CONFLICT, "cambiato nel frattempo")
        return a
    }

    /** Con OpenSSH rinominare sostituisce in un colpo solo; gli altri rifiutano se il nome c'è, e allora si mette da parte il file vecchio. */
    private fun put(c: ChannelSftp, part: String, target: String, replace: Boolean) {
        try {
            c.rename(q(part), q(target))
        } catch (e: SftpException) {
            if (!replace || e.cause != null || c.getExtension("posix-rename@openssh.com") != null) throw e
            val aside = child(target.substringBeforeLast('/'), partName())
            c.rename(q(target), q(aside))
            try {
                c.rename(q(part), q(target))
            } catch (again: SftpException) {
                c.rename(q(aside), q(target))
                throw again
            }
            c.rm(q(aside))
        }
    }

    override fun createFolder(folder: String, name: String): RemoteEntry = onChannel { c ->
        val id = child(path(c, folder), checkedName(name))
        ready(c, id, null)
        c.mkdir(q(id))
        read(c, id)
    }

    override fun rename(entry: RemoteEntry, name: String) = onChannel { c -> relocate(c, entry, child(entry.id.substringBeforeLast('/'), checkedName(name))) }

    override fun move(entry: RemoteEntry, folder: String) = onChannel { c -> relocate(c, entry, child(path(c, folder), entry.name)) }

    private fun relocate(c: ChannelSftp, entry: RemoteEntry, id: String): RemoteEntry {
        if (id == entry.id) return read(c, id)
        if (entry.folder) checkNotInside(entry.id, id)
        c.lstat(q(entry.id))
        ready(c, id, null)
        c.rename(q(entry.id), q(id))
        return read(c, id)
    }

    override fun delete(entry: RemoteEntry) = onChannel { c ->
        if (entry.id == root) throw RemoteException(RemoteProblem.UNSUPPORTED, "la cartella di partenza non si cancella")
        // di un collegamento si toglie solo quello, mai la cartella a cui porta
        if (c.lstat(q(entry.id)).isDir) empty(c, entry.id, 0) else c.rm(q(entry.id))
    }

    private fun empty(c: ChannelSftp, folder: String, depth: Int) {
        if (depth > 200) throw RemoteException(RemoteProblem.UNSUPPORTED, "cartelle troppo profonde")
        val inside = ArrayList<Pair<String, Boolean>>()
        c.ls(q(folder)) { e ->
            if (inside.size >= MAX_ENTRIES) throw RemoteException(RemoteProblem.BROKEN, "elenco troppo lungo")
            if (isName(e.filename)) inside += child(folder, e.filename) to e.attrs.isDir
            ChannelSftp.LsEntrySelector.CONTINUE
        }
        for ((path, isFolder) in inside) if (isFolder) empty(c, path, depth + 1) else c.rm(q(path))
        c.rmdir(q(folder))
    }

    override fun space(): RemoteSpace? = onChannel { c ->
        if (c.getExtension("statvfs@openssh.com") == null) null
        else c.statVFS(q(path(c, root))).let { RemoteSpace(it.used * 1024, (it.used + it.availForNonRoot) * 1024) }
    }

    override fun close() = links.close()
}
