package net.maxeo.casadoc.developer

import android.system.ErrnoException
import android.system.OsConstants
import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Lo spazio libero dove sta questo file; niente, se si simula la memoria piena. */
fun File.roomLeft(): Long = if (DeveloperTools.on(DeveloperTool.FULL_STORAGE)) 0 else usableSpace

/** Da chiamare prima di scrivere dove lo spazio non si guarda: con la memoria piena simulata, l'errore è quello di Android. */
fun requireDisk() {
    if (DeveloperTools.on(DeveloperTool.FULL_STORAGE)) throw IOException("ENOSPC", ErrnoException("write", OsConstants.ENOSPC))
}

/** Un posto remoto che, quando [offline] lo dice, si comporta come senza rete: anche a metà di una lettura. */
class UnreliableStore(private val base: RemoteStore, private val offline: () -> Boolean = { DeveloperTools.on(DeveloperTool.OFFLINE) }) : RemoteStore by base {
    private fun reach() {
        if (offline()) throw RemoteException(RemoteProblem.OFFLINE, "rete assente, simulata")
    }

    private inline fun <T> online(block: () -> T): T {
        reach()
        return block()
    }

    override fun check() = online { base.check() }
    override fun list(folder: String, next: String?) = online { base.list(folder, next) }
    override fun entry(id: String) = online { base.entry(id) }
    override fun read(id: String, from: Long): InputStream = online { Cut(base.read(id, from)) }
    override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?) = online { base.write(folder, name, size, source, replacing) }
    override fun createFolder(folder: String, name: String) = online { base.createFolder(folder, name) }
    override fun rename(entry: RemoteEntry, name: String) = online { base.rename(entry, name) }
    override fun move(entry: RemoteEntry, folder: String) = online { base.move(entry, folder) }
    override fun delete(entry: RemoteEntry) = online { base.delete(entry) }
    override fun space() = online { base.space() }
    override fun thumbnail(entry: RemoteEntry, side: Int) = online { base.thumbnail(entry, side) }

    private inner class Cut(source: InputStream) : FilterInputStream(source) {
        override fun read(): Int = online { super.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = online { super.read(b, off, len) }
    }
}
