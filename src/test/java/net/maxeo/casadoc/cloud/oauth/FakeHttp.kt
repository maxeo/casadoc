package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import org.junit.rules.ExternalResource
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class Call(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: ByteArray) {
    val text get() = String(body)
    val json get() = Json.parse(text) as JsonObject
    val form get() = fields(text)

    companion object {
        fun fields(s: String) = s.split('&').filter { it.isNotEmpty() }.associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }
        fun decode(s: String): String = URLDecoder.decode(s, "UTF-8")
    }
}

class Answer(val code: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap()) {
    constructor(code: Int, body: String, vararg headers: Pair<String, String>) : this(code, body.toByteArray(), mapOf("Content-Type" to "application/json", *headers))
}

/** Come va storta una richiesta: [HALF] cade mentre arriva, [LOST] il servizio la esegue ma la risposta si perde. */
enum class Fault { HALF, LOST }

/** Un servizio finto su 127.0.0.1. [fault] e [before] si cambiano durante le prove. */
class FakeHttp(private val handle: (Call) -> Answer) : Closeable {
    private val server = ServerSocket(0, 200, InetAddress.getByName("127.0.0.1"))
    private val pool = Executors.newCachedThreadPool()
    val url = "http://127.0.0.1:${server.localPort}".also { running += this }
    /** «METODO percorso» di quello che è arrivato. */
    val seen = CopyOnWriteArrayList<String>()
    @Volatile var fault: (Call) -> Fault? = { null }
    /** Una risposta al posto di quella vera. */
    @Volatile var before: (Call) -> Answer? = { null }

    init {
        pool.execute {
            while (!server.isClosed) try {
                server.accept().let { s -> pool.execute { s.use(::serve) } }
            } catch (_: Exception) {
            }
        }
    }

    private fun serve(s: Socket) = try {
        val input = BufferedInputStream(s.getInputStream())
        val first = line(input).split(' ')
        val headers = generateSequence { line(input).ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val size = headers["content-length"]?.toInt() ?: 0
        fun call(body: ByteArray) = Call(headers["x-http-method-override"] ?: first[0], Call.decode(first[1].substringBefore('?')), Call.fields(first[1].substringAfter('?', "")), headers, body)
        val fault = fault(call(ByteArray(0)))
        val c = call(input.readNBytes(if (fault == Fault.HALF) size / 2 else size))
        seen += "${c.method} ${c.path}"
        if (fault != Fault.HALF) {
            val a = before(c) ?: handle(c)
            if (fault == null) {
                val out = s.getOutputStream()
                out.write("HTTP/1.1 ${a.code} X\r\nContent-Length: ${a.body.size}\r\nConnection: close\r\n${a.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }}\r\n".toByteArray())
                out.write(a.body)
                out.flush()
            }
        }
        // niente RST: cancellerebbe la risposta non ancora letta
        s.shutdownOutput()
    } catch (_: java.io.IOException) {
    }

    private fun line(s: InputStream): String {
        val b = StringBuilder()
        while (true) when (val c = s.read()) {
            -1, 10 -> return b.toString()
            13 -> Unit
            else -> b.append(c.toChar())
        }
    }

    override fun close() {
        server.close()
        pool.shutdownNow()
    }

    companion object {
        val running = CopyOnWriteArrayList<FakeHttp>()
    }
}

/** Spegne i servizi finti dopo ogni prova, e accorcia le attese. È una regola perché la pulizia del collaudo comune ne ha ancora bisogno. */
class FakeServers : ExternalResource() {
    override fun before() {
        Retry.unitMs = 1
    }

    override fun after() {
        FakeHttp.running.forEach { it.close() }
        FakeHttp.running.clear()
        Retry.unitMs = 1000
    }
}

/** I token di un servizio finto. [rotate]: ne dà uno duraturo nuovo a ogni rinnovo, come Microsoft, e il vecchio vale ancora. */
class FakeTokens(private val rotate: Boolean = false, private val scope: String = "") {
    private val count = AtomicInteger()
    private val valid = CopyOnWriteArrayList<String>()
    private val refreshes = CopyOnWriteArrayList(listOf("duraturo-0"))
    @Volatile private var revoked = false
    val refresh: String get() = refreshes.last()
    val renewals = AtomicInteger()

    fun expire() {
        valid.clear()
    }

    /** L'utente toglie il permesso dalle impostazioni del servizio, e poi lo ridà. */
    fun revoke() {
        revoked = true
        expire()
    }

    fun allow() {
        revoked = false
    }

    fun answer(c: Call): Answer {
        if (revoked || c.form["refresh_token"] !in refreshes) return Answer(400, """{"error": "invalid_grant", "error_description": "Token has been expired or revoked."}""")
        renewals.incrementAndGet()
        val n = count.incrementAndGet()
        valid += "breve-$n"
        if (rotate) refreshes += "duraturo-$n"
        return Answer(200, """{"access_token": "breve-$n", "expires_in": 3920, "token_type": "Bearer", "scope": "$scope"${if (rotate) ", \"refresh_token\": \"duraturo-$n\"" else ""}}""")
    }

    fun allows(c: Call) = c.headers["authorization"].orEmpty().removePrefix("Bearer ") in valid

    fun session(url: String, token: String = refresh, onToken: (String) -> Unit = {}) = OAuthSession(OAuthService("app", "$url/authorize", "$url/token", "net.maxeo.casadoc:/oauth2redirect", scope), token, onToken)
}
