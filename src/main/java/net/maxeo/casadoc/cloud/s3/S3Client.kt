package net.maxeo.casadoc.cloud.s3

import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.field
import net.maxeo.casadoc.cloud.http.RemoteHttp
import net.maxeo.casadoc.cloud.http.RemoteNode
import net.maxeo.casadoc.cloud.http.RemoteXml
import net.maxeo.casadoc.cloud.http.percent
import net.maxeo.casadoc.cloud.remotely
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.Closeable
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Le richieste firmate a un bucket: indirizzi, regione, errori. */
internal class S3Client(account: RemoteAccount) : Closeable {
    private val http = RemoteHttp(account.trusted)
    private val signer = S3Signer(account.field(RemoteField.ACCESS_KEY), account.field(RemoteField.SECRET_KEY))
    private val address = account.field(RemoteField.ADDRESS)
    val bucket = account.field(RemoteField.BUCKET)

    /** Se l'utente non la scrive si prova quella di Amazon; se è un'altra lo dice il server. */
    @Volatile private var region = account.field(RemoteField.REGION).ifEmpty { regionOf(address) ?: "us-east-1" }

    /** Di quanto è avanti l'orologio del server: un telefono con l'ora sbagliata non deve restare fuori. */
    @Volatile private var ahead = 0L

    /**
     * L'indirizzo del bucket, senza «/» in fondo. A dominio (bucket.host) con Amazon e quando il bucket è già scritto nell'indirizzo; se no a
     * percorso (host/bucket), che gli altri accettano tutti.
     */
    private val base: HttpUrl by lazy {
        val u = RemoteHttp.address(address).newBuilder().query(null).fragment(null).username("").password("").build()
        val path = u.encodedPath.trimEnd('/')
        val amazon = u.host.endsWith(".amazonaws.com") || u.host.endsWith(".amazonaws.com.cn")
        when {
            u.host.startsWith("$bucket.") -> u
            path.endsWith("/$bucket") -> u.newBuilder().encodedPath(path).build()
            // un punto nel nome del bucket non va d'accordo col certificato
            amazon && '.' !in bucket -> u.newBuilder().host("$bucket.${u.host}").build()
            else -> u.newBuilder().encodedPath("$path/${percent(bucket)}").build()
        }
    }

    private fun request(method: String, key: String, query: List<Pair<String, String>>, headers: Map<String, String>, body: ByteArray?): Request {
        val b = base
        val path = b.encodedPath.trimEnd('/') + "/" + key.split('/').joinToString("/", transform = ::percent)
        val url = "${b.scheme}://${authority(b)}$path${if (query.isEmpty()) "" else "?" + S3Signer.query(query)}".toHttpUrl()
        // OkHttp toglie «.» e «..» dal percorso: diventerebbe un altro oggetto
        if (url.encodedPath != path) throw RemoteException(RemoteProblem.UNSUPPORTED, "nome non ammesso")
        val r = Request.Builder().url(url).method(method, body?.toRequestBody() ?: if (method == "PUT" || method == "POST") ByteArray(0).toRequestBody() else null)
        r.header("Accept-Encoding", "identity")
        val signed = signer.sign(method, authority(b), path, query, headers, body ?: ByteArray(0), region, Instant.now().plusSeconds(ahead))
        (headers + signed).forEach { (k, v) -> r.header(k, v) }
        return r.build()
    }

    /** Come OkHttp scrive Host. */
    private fun authority(u: HttpUrl) = (if (':' in u.host) "[${u.host}]" else u.host) + if (u.port == HttpUrl.defaultPort(u.scheme)) "" else ":${u.port}"

    /**
     * Manda la richiesta e torna la risposta aperta, qualunque sia il suo codice fra [accept]; gli altri diventano [RemoteException]. Se il
     * server dice che la regione o l'ora sono sbagliate, si corregge e si ripete.
     */
    fun open(method: String, key: String, query: List<Pair<String, String>> = emptyList(), headers: Map<String, String> = emptyMap(), body: ByteArray? = null, accept: Set<Int> = emptySet(), patience: Int = 1, quick: Boolean = false): Pair<Call, Response> {
        var tries = 0
        while (true) {
            val (call, r) = http.open(request(method, key, query, headers, body), patience, quick)
            if (r.isSuccessful || r.code in accept) return call to r
            val e = remotely(call::cancel) { r.use { S3Error.of(it) } }
            if (tries++ > 1 || !correct(method, r, e)) throw e.exception()
        }
    }

    fun <T> send(method: String, key: String, query: List<Pair<String, String>> = emptyList(), headers: Map<String, String> = emptyMap(), body: ByteArray? = null, patience: Int = 1, use: (Response) -> T): T {
        val (call, r) = open(method, key, query, headers, body, patience = patience, quick = method != "PUT" && patience == 1)
        return remotely(call::cancel) { r.use(use) }
    }

    /** La risposta XML. Una copia o la chiusura di un caricamento possono dire 200 e poi un errore. */
    fun xml(method: String, key: String, query: List<Pair<String, String>>, headers: Map<String, String> = emptyMap(), body: ByteArray? = null, patience: Int = 1, each: Set<String> = emptySet(), item: (RemoteNode) -> Unit = {}): RemoteNode =
        send(method, key, query, headers, body, patience) { r ->
            RemoteXml.read(r.body!!.byteStream(), each, item).also { if (it.name == "Error") throw S3Error(r.code, it.text("Code").orEmpty(), it.text("Message").orEmpty()).exception() }
        }

    private fun correct(method: String, r: Response, e: S3Error): Boolean {
        if (e.code == "RequestTimeTooSkewed") {
            val theirs = r.header("Date")?.let { runCatching { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(it)) }.getOrNull() } ?: return false
            ahead = theirs.epochSecond - Instant.now().epochSecond
            return true
        }
        if (r.code !in setOf(301, 307, 400, 403)) return false
        val right = r.header("x-amz-bucket-region") ?: e.region
        // HEAD non ha un corpo che lo dica: lo si chiede con un elenco, che corregge la regione da sé
        if (right == null && method == "HEAD" && r.code != 403) {
            val before = region
            open("GET", "", listOf("list-type" to "2", "max-keys" to "1")).second.close()
            return region != before
        }
        if (right == null || right == region || !right.matches(Regex("[A-Za-z0-9-]{1,60}"))) return false
        region = right
        return true
    }

    override fun close() = http.close()

    companion object {
        /** «s3.eu-central-1.amazonaws.com» e simili (Backblaze, Wasabi, Scaleway) hanno la regione nell'indirizzo. */
        fun regionOf(address: String): String? {
            val host = address.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
            if (host.endsWith(".r2.cloudflarestorage.com")) return "auto"
            return Regex("""(?:^|\.)s3[.-](?:dualstack\.)?([a-z]{2,}(?:-[a-z0-9]+)+|[a-z]{2}-[a-z]{3})\.""").find(host)?.groupValues?.get(1)
        }
    }
}

/** Un errore di S3. Nel testo per i registri va solo il codice, che non contiene nomi. */
internal class S3Error(private val status: Int, val code: String, private val message: String, val region: String? = null) {
    fun exception() = RemoteException(problem(), "$status ${code.filter { it.isLetterOrDigit() }.take(60)}")

    private fun problem() = when (code) {
        "InvalidAccessKeyId", "SignatureDoesNotMatch", "InvalidSecurity", "ExpiredToken", "InvalidToken", "AuthorizationHeaderMalformed" -> RemoteProblem.AUTH
        "NoSuchKey", "NoSuchBucket", "NoSuchUpload" -> RemoteProblem.NOT_FOUND
        "PreconditionFailed", "ConditionalRequestConflict" -> RemoteProblem.CONFLICT
        "SlowDown", "ServiceUnavailable", "OperationAborted", "TooManyRequests" -> RemoteProblem.BUSY
        "QuotaExceeded", "XMinioStorageFull", "InsufficientStorage", "XMinioAdminBucketQuotaExceeded", "StorageCapExceeded" -> RemoteProblem.FULL
        "NotImplemented" -> RemoteProblem.UNSUPPORTED
        else -> when (status) {
            401 -> RemoteProblem.AUTH
            // Garage, e altri, distinguono i 403 solo nel testo
            403 -> when {
                "quota" in message.lowercase() -> RemoteProblem.FULL
                "no such key" in message.lowercase() || "signature" in message.lowercase() -> RemoteProblem.AUTH
                else -> RemoteProblem.FORBIDDEN
            }
            404 -> RemoteProblem.NOT_FOUND
            409, 412 -> RemoteProblem.CONFLICT
            405, 501 -> RemoteProblem.UNSUPPORTED
            429, 502, 503, 504 -> RemoteProblem.BUSY
            507 -> RemoteProblem.FULL
            else -> RemoteProblem.BROKEN
        }
    }

    companion object {
        fun of(r: Response): S3Error {
            val x = try {
                RemoteXml.read(r.body!!.byteStream())
            } catch (_: RemoteException) {
                null
            }
            val message = x?.text("Message").orEmpty()
            return S3Error(r.code, x?.text("Code").orEmpty(), message, x?.text("Region") ?: Regex("""/([A-Za-z0-9-]+)/s3/aws4_request""").findAll(message).lastOrNull()?.groupValues?.get(1))
        }
    }
}
