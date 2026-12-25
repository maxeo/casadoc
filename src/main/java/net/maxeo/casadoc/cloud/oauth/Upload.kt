package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.format.JsonObject
import java.io.IOException
import java.io.InputStream

/** La fonte di un caricamento, un pezzo alla volta: ogni pezzo resta in memoria finché il servizio non l'ha preso, così si ripete. */
class Pieces(private val source: InputStream, private val size: Long, private val length: Int) {
    var at = 0L
        private set
    val finished: Boolean get() = at >= size

    /** Il pezzo dopo; se la fonte si rompe o finisce prima di [size] il caricamento si ferma. */
    fun next(): ByteArray {
        val b = ByteArray(minOf(length.toLong(), size - at).toInt())
        var n = 0
        while (n < b.size) {
            val k = guarded {
                try {
                    source.read(b, n, b.size - n)
                } catch (e: IOException) {
                    throw RemoteException(RemoteProblem.BROKEN, "il file da caricare non si legge", e)
                }
            }
            if (k < 0) throw RemoteException(RemoteProblem.BROKEN, "il file da caricare è più corto del previsto")
            n += k
        }
        at += n
        return b
    }
}

/** A che punto è un caricamento: il servizio ha i byte fino a [at], o il file è fatto ed è [done]. */
class Progress(val at: Long, val done: JsonObject? = null)

/**
 * Manda [data], che comincia al byte [from] del file. Se la rete cade o il servizio è occupato chiede con [status] fin dove è arrivato e riparte
 * da lì: la risposta persa potrebbe essere quella buona.
 */
internal fun sendPiece(data: ByteArray, from: Long, put: (Long, ByteArray) -> Progress, status: () -> Progress): Progress {
    var at = from
    var failures = 0
    var asking = false
    while (true) {
        val p = try {
            if (asking) status() else put(at, if (at == from) data else data.copyOfRange((at - from).toInt(), data.size))
        } catch (e: RemoteException) {
            if (e.problem != RemoteProblem.OFFLINE && e.problem != RemoteProblem.BUSY) throw e
            // circa un minuto in tutto: il tempo di passare dal Wi-Fi ai dati
            Retry.hold(Retry.delay(failures++, times = 7) ?: throw e)
            asking = true
            continue
        }
        if (p.done != null || p.at >= from + data.size && (data.isNotEmpty() || !asking)) return p
        if (p.at < from || !asking && p.at <= at && ++failures > 6) throw RemoteException(RemoteProblem.BROKEN, "il servizio ha perso una parte del caricamento")
        at = p.at
        asking = false
    }
}
