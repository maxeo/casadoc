package net.maxeo.casadoc.cloud.http

import net.maxeo.casadoc.cloud.CONNECT_TIMEOUT_MS
import net.maxeo.casadoc.cloud.ExactSource
import net.maxeo.casadoc.cloud.READ_TIMEOUT_MS
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteInput
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.remotely
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.Closeable
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** HTTP per i servizi: certificati, tempi massimi e interruzione. I reindirizzamenti non si seguono da soli, perché porterebbero via le credenziali. */
internal class RemoteHttp(trusted: String?) : Closeable {
    private val client = Trust(trusted).let { trust ->
        OkHttpClient.Builder()
            .sslSocketFactory(trust.sockets, trust).hostnameVerifier(trust)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Manda [request]; la risposta è aperta, di chi la riceve. Senza notizie si aspetta [patience] minuti: di più per quello che il server fa
     * per conto suo (copie, file da mettere insieme). [quick]: in 5 minuti dev'essere anche letta tutta, perché non è un contenuto.
     */
    fun open(request: Request, patience: Int = 1, quick: Boolean = false): Pair<Call, Response> {
        val c = if (patience > 1) client.newBuilder().readTimeout(patience.toLong(), TimeUnit.MINUTES).build() else client
        val call = c.newCall(request)
        if (quick) call.timeout().timeout(5, TimeUnit.MINUTES)
        return call to remotely(call::cancel) { call.execute() }
    }

    override fun close() {
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    companion object {
        /** L'indirizzo scritto dall'utente; senza schema è https. */
        fun address(text: String): HttpUrl =
            (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: throw RemoteException(RemoteProblem.UNSUPPORTED, "indirizzo non valido")

        /** Un corpo che si può mandare una volta sola. */
        fun body(source: ExactSource, type: MediaType? = null) = object : RequestBody() {
            override fun contentType() = type

            override fun contentLength() = source.left

            override fun isOneShot() = true

            override fun writeTo(sink: BufferedSink) {
                val buffer = ByteArray(65536)
                while (source.left > 0) sink.write(buffer, 0, source.read(buffer))
            }
        }

        /**
         * Il contenuto di un GET chiesto con «Range: bytes=[from]-», già aperto. Se il server ha ignorato la richiesta e lo manda tutto, si salta
         * fino a [from].
         */
        fun content(call: Call, response: Response, from: Long): InputStream {
            val body = response.body!!
            val start = if (response.code == 206) response.header("Content-Range")?.substringAfter("bytes ")?.substringBefore('-')?.trim()?.toLongOrNull() ?: from else 0
            if (start > from) {
                response.close()
                throw RemoteException(RemoteProblem.BROKEN, "intervallo sbagliato")
            }
            val input = RemoteInput(body.byteStream(), null, call::cancel, response::close)
            try {
                val waste = ByteArray(65536)
                var skip = from - start
                while (skip > 0) skip -= input.read(waste, 0, minOf(skip, waste.size.toLong()).toInt()).also { if (it < 0) return input }
            } catch (e: Exception) {
                input.close()
                throw e
            }
            return input
        }
    }
}

/** Percent-encoding di un pezzo di percorso: solo i caratteri non riservati restano come sono (RFC 3986), come vuole anche la firma di S3. */
internal fun percent(text: String): String = buildString {
    for (b in text.toByteArray()) {
        val c = (b.toInt() and 255).toChar()
        if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~") append(c) else append('%').append("%02X".format(b))
    }
}

/** Il contrario; un «%» che non è una codifica resta com'è. */
internal fun unpercent(text: String): String {
    if ('%' !in text) return text
    val out = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < text.length) {
        val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).takeIf { it[0].isLetterOrDigit() }?.toIntOrNull(16) else null
        if (code != null) {
            out.write(code)
            i += 3
        } else {
            val end = i + Character.charCount(text.codePointAt(i))
            out.write(text.substring(i, end).toByteArray())
            i = end
        }
    }
    return out.toString("UTF-8")
}
