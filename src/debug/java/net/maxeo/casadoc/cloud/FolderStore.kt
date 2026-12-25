package net.maxeo.casadoc.cloud

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Un posto remoto finto: una cartella, con i guai che dice [trouble]. La password giusta è «giusta». */
class FolderStore(private val folder: File, override val features: Set<RemoteFeature>, private val account: RemoteAccount? = null, private val trouble: () -> Trouble = { Trouble() }) : RemoteStore {
    /** [slow] millisecondi a richiesta, [drop] byte dopo i quali la connessione cade, [print] l'impronta che il server mostra. */
    class Trouble(val slow: Long = 0, val problem: RemoteProblem? = null, val drop: Long = Long.MAX_VALUE, val print: String? = null, val versions: Boolean = true, val page: Int = 200) {
        companion object {
            /** Una riga come `slow=500 problem=OFFLINE drop=100000 print=SHA256:abc versions=no`. */
            fun read(file: File): Trouble {
                val x = if (file.isFile) file.readText().trim().split(Regex("\\s+")).filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') } else emptyMap()
                return Trouble(x["slow"]?.toLong() ?: 0, x["problem"]?.let(RemoteProblem::valueOf), x["drop"]?.toLong() ?: Long.MAX_VALUE, x["print"], x["versions"] != "no", x["page"]?.toInt() ?: 200)
            }
        }
    }

    /** Quello che si è fatto, per le prove. */
    val calls = ArrayList<String>()
    @Volatile var closed = false

    private val trash = File(folder.path + "-trash")
    override val root = "/"

    private fun file(id: String): File {
        require(".." !in id.split('/')) { "fuori dalla cartella" }
        return File(folder, id.trim('/'))
    }

    private fun idOf(f: File) = "/" + f.relativeTo(folder).invariantSeparatorsPath

    private fun begin(call: String): Trouble {
        if (closed) throw RemoteException(RemoteProblem.BROKEN, "chiuso")
        synchronized(calls) { calls += call }
        val t = trouble()
        try {
            if (t.slow > 0) Thread.sleep(t.slow)
        } catch (e: InterruptedException) {
            throw RemoteException(RemoteProblem.OFFLINE, "interrotto", e)
        }
        if (t.print != null && account?.trusted != t.print) throw RemoteException(RemoteProblem.CERTIFICATE, "impronta sconosciuta", fingerprint = t.print)
        if (account != null && account.fields[RemoteField.PASSWORD].let { it != null && it != "giusta" }) throw RemoteException(RemoteProblem.AUTH, "rifiutato")
        t.problem?.let { throw RemoteException(it, "guaio di prova") }
        return t
    }

    private fun of(f: File): RemoteEntry {
        if (!f.exists()) throw RemoteException(RemoteProblem.NOT_FOUND, "non c'è")
        val whole = !f.isDirectory
        val changed = Files.getLastModifiedTime(f.toPath()).toMillis()
        return RemoteEntry(idOf(f), f.name, f.isDirectory, if (whole) f.length() else null, changed, if (whole && trouble().versions) "$changed-${f.length()}" else null)
    }

    override fun check() {
        begin("check")
        folder.mkdirs()
    }

    override fun list(folder: String, next: String?): RemotePage {
        val t = begin("list $folder $next")
        val all = file(folder).listFiles()?.sortedBy { it.name } ?: throw RemoteException(RemoteProblem.NOT_FOUND, "non c'è")
        val from = next?.toInt() ?: 0
        return RemotePage(all.drop(from).take(t.page).map(::of), (from + t.page).takeIf { it < all.size }?.toString())
    }

    override fun entry(id: String): RemoteEntry {
        begin("entry $id")
        return of(file(id))
    }

    override fun read(id: String, from: Long): InputStream {
        val t = begin("read $id $from")
        val f = file(id)
        if (!f.isFile) throw RemoteException(RemoteProblem.NOT_FOUND, "non c'è")
        return Falling(f.inputStream().also { it.skip(from) }, t.drop)
    }

    private class Falling(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) throw RemoteException(RemoteProblem.OFFLINE, "caduta")
            return super.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
    }

    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?): RemoteEntry {
        val t = begin("write $folder $name")
        val target = replacing?.let { file(it.id) } ?: File(file(folder), name)
        val temp = File.createTempFile("trial", null, this.folder.absoluteFile.parentFile)
        try {
            val sent = temp.outputStream().use { Falling(source, t.drop).copyTo(it, 32 * 1024) }
            if (sent != size) throw RemoteException(RemoteProblem.BROKEN, "misura diversa")
            if (replacing == null && target.exists()) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
            if (replacing != null && replacing.version != null && (!target.exists() || of(target).version != replacing.version)) throw RemoteException(RemoteProblem.CONFLICT, "cambiato")
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return of(target)
        } catch (e: RemoteException) {
            throw e
        } catch (e: IOException) {
            throw RemoteException(RemoteProblem.BROKEN, "scrittura", e)
        } finally {
            temp.delete()
        }
    }

    override fun createFolder(folder: String, name: String): RemoteEntry {
        begin("createFolder $folder $name")
        val f = File(file(folder), name)
        if (!f.mkdir()) throw RemoteException(if (f.exists()) RemoteProblem.EXISTS else RemoteProblem.NOT_FOUND, "cartella")
        return of(f)
    }

    override fun rename(entry: RemoteEntry, name: String) = land(entry, "rename", File(file(entry.id).parentFile, name))

    override fun move(entry: RemoteEntry, folder: String) = land(entry, "move", File(file(folder), entry.name))

    private fun land(entry: RemoteEntry, call: String, to: File): RemoteEntry {
        begin("$call ${entry.id}")
        if (to.exists()) throw RemoteException(RemoteProblem.EXISTS, "c'è già")
        if (!file(entry.id).renameTo(to)) throw RemoteException(RemoteProblem.NOT_FOUND, "non c'è")
        return of(to)
    }

    override fun delete(entry: RemoteEntry) {
        begin("delete ${entry.id}")
        val f = file(entry.id)
        if (!f.exists()) throw RemoteException(RemoteProblem.NOT_FOUND, "non c'è")
        if (RemoteFeature.TRASH in features) {
            trash.mkdirs()
            f.renameTo(File(trash, "${System.nanoTime()}-${f.name}"))
        } else f.deleteRecursively()
    }

    override fun space(): RemoteSpace {
        begin("space")
        return RemoteSpace(folder.walk().filter { it.isFile }.sumOf { it.length() }, 5_000_000_000)
    }

    override fun close() {
        closed = true
    }
}
