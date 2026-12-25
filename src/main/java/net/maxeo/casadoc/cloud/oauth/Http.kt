package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URL
import java.net.URLEncoder

/**
 * Una richiesta alle API di un servizio. Il corpo è in memoria: i file grandi vanno a pezzi. [again]: farla due volte non cambia niente,
 * quindi dopo una rete caduta si riprova da soli.
 */
class Request(val method: String, val url: String, val headers: Map<String, String> = emptyMap(), val body: ByteArray? = null, val again: Boolean = method == "GET") {
    fun with(name: String, value: String) = Request(method, url, headers + (name to value), body, again)
}

class Response(val code: Int, private val header: (String) -> String?, val stream: InputStream, private val end: () -> Unit) : Closeable {
    val ok: Boolean get() = code in 200..299

    fun header(name: String): String? = header.invoke(name)

    /** Il corpo intero; oltre [MAX_TEXT] si rifiuta, nessuna risposta vera ci arriva. */
    fun text(): String = guarded {
        try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            var n = stream.read(buffer)
            while (n >= 0) {
                out.write(buffer, 0, n)
                if (out.size() > MAX_TEXT) throw RemoteException(RemoteProblem.BROKEN, "risposta troppo lunga")
                n = stream.read(buffer)
            }
            // letta tutta: il collegamento resta aperto per la prossima richiesta
            stream.close()
            out.toString("UTF-8")
        } catch (e: IOException) {
            end()
            throw e
        }
    }

    fun json(): JsonObject = parse(text()) ?: throw RemoteException(RemoteProblem.BROKEN, "risposta $code non in JSON")

    /** Il corpo, da chiudere: con lui si chiude il collegamento. */
    fun body(): InputStream = object : InputStream() {
        override fun read(): Int = guarded { stream.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = guarded { stream.read(b, off, len) }
        override fun close() = this@Response.close()
    }

    // si chiude dal collegamento: chiudere lo stream leggerebbe prima tutto il resto del file
    override fun close() = end()

    companion object {
        private const val MAX_TEXT = 32 * 1024 * 1024

        fun parse(text: String): JsonObject? = try {
            Json.parse(text) as? JsonObject
        } catch (_: JsonException) {
            null
        }
    }
}

/** Il pezzetto di HTTP che serve qui, con quello che c'è già in Android. Non segue i rinvii: chi li aspetta decide che cosa mandare di là. */
object Http {
    private const val CONNECT_MS = 20_000
    private const val READ_MS = 60_000
    private const val SLICE = 65536

    fun send(r: Request): Response = guarded {
        val c = URL(r.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            c.instanceFollowRedirects = false
            c.useCaches = false
            try {
                c.requestMethod = r.method
            } catch (_: ProtocolException) {
                // Java sul PC non conosce PATCH, Android sì: è solo per le prove
                c.requestMethod = "POST"
                c.setRequestProperty("X-HTTP-Method-Override", r.method)
            }
            for ((k, v) in r.headers) c.setRequestProperty(k, v)
            if (r.body != null) {
                c.doOutput = true
                c.setFixedLengthStreamingMode(r.body.size)
                c.outputStream.use { out ->
                    for (at in r.body.indices step SLICE) {
                        // annullato: non si finisce di mandare tutto il pezzo
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        out.write(r.body, at, minOf(SLICE, r.body.size - at))
                    }
                }
            }
            val code = c.responseCode
            Response(code, c::getHeaderField, (if (code >= 400) c.errorStream else c.inputStream) ?: ByteArray(0).inputStream(), c::disconnect)
        } catch (e: Exception) {
            c.disconnect()
            throw e
        }
    }

    fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun query(vararg fields: Pair<String, String?>): String = fields.filter { it.second != null }.joinToString("&") { (k, v) -> "$k=${encode(v!!)}" }

    fun form(url: String, vararg fields: Pair<String, String?>) =
        Request("POST", url, mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"), query(*fields).toByteArray())
}

/** Aspetta, ma si sveglia se il lavoro è annullato. */
internal fun pause(ms: Long) = guarded { Thread.sleep(ms) }

/** I guai della rete nella lingua del contratto. L'interruzione resta segnata sul thread. */
internal fun <T> guarded(block: () -> T): T = try {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    block()
} catch (e: RemoteException) {
    throw e
} catch (e: InterruptedException) {
    Thread.currentThread().interrupt()
    throw RemoteException(RemoteProblem.BROKEN, "interrotto", e)
} catch (e: javax.net.ssl.SSLPeerUnverifiedException) {
    throw RemoteException(RemoteProblem.CERTIFICATE, "certificato di un altro sito", e)
} catch (e: javax.net.ssl.SSLHandshakeException) {
    throw RemoteException(if (generateSequence<Throwable>(e) { it.cause }.any { it is java.security.cert.CertificateException }) RemoteProblem.CERTIFICATE else RemoteProblem.OFFLINE, "collegamento sicuro non riuscito", e)
} catch (e: IOException) {
    // il messaggio di Java può contenere l'indirizzo, e negli indirizzi di caricamento c'è la chiave
    throw RemoteException(RemoteProblem.OFFLINE, "rete: ${e.javaClass.simpleName}")
}
