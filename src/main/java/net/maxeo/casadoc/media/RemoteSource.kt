@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.Remotes
import java.io.File
import java.io.InputStream

/** Un file di un collegamento, letto da dove serve mentre lo si guarda. */
internal class RemoteSource(private val remotes: Remotes) : BaseDataSource(true) {
    private var hold: Remotes.Hold? = null
    private var input: InputStream? = null
    private var uri: Uri? = null
    private var left = 0L
    private var started = false

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        val stream = Remotes.streamOf(File(spec.uri.path!!)) ?: throw RemoteException(RemoteProblem.NOT_FOUND, "non è più aperto")
        val h = remotes.hold(stream.account).also { hold = it }
        input = h.store.read(stream.entry.id, spec.position)
        val size = stream.entry.size!! - spec.position
        left = if (spec.length == C.LENGTH_UNSET.toLong()) size else minOf(spec.length, size)
        started = true
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = input!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) throw RemoteException(RemoteProblem.OFFLINE, "finito prima")
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        uri = null
        try {
            input?.close()
        } finally {
            input = null
            hold?.close()
            hold = null
            if (started) {
                started = false
                transferEnded()
            }
        }
    }
}

/** Il guaio del collegamento che ha fermato la riproduzione, se è stato quello. */
internal fun remoteProblem(e: Throwable): RemoteException? = generateSequence(e) { it.cause }.take(8).filterIsInstance<RemoteException>().firstOrNull()
