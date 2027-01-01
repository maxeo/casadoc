package net.maxeo.casadoc.web

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Quanto si concede a chi si collega. I tempi sono in millisecondi. */
class HttpLimits(
    val connections: Int = 64,
    /** Un browser ne apre una decina; nessuno da solo deve poterle prendere tutte. */
    val perAddress: Int = 20,
    val headerBytes: Int = 16 * 1024,
    val headers: Int = 64,
    /** Per mandare tutta l'intestazione, e il corpo di una richiesta piccola: contati dall'inizio, non dall'ultimo byte. */
    val request: Long = 15_000,
    /** Fra una richiesta e la prossima. */
    val idle: Long = 20_000,
    /** Senza che passi un byte, mentre si manda o si riceve un file. */
    val stall: Long = 60_000,
)

/** Una richiesta che si rifiuta con [status]. */
class HttpProblem(val status: Int) : IOException("HTTP $status")

/** Una richiesta già controllata: [path] e [query] sono decodificati, i nomi delle intestazioni in minuscolo. */
class HttpRequest internal constructor(
    val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val remote: InetAddress,
    /** Quanto è lungo il corpo; quello che arriva non è mai di più, e se è di meno leggendolo si ha un errore. */
    val length: Long,
    internal val body: HttpBody,
) {
    /** Il corpo intero di una richiesta piccola: oltre [max] byte si rifiuta senza leggerlo, e chi lo manda piano finisce il tempo. */
    fun small(max: Int = 8 * 1024): ByteArray {
        if (length > max) throw HttpProblem(413)
        return ByteArray(length.toInt()).also { b ->
            var at = 0
            while (at < b.size) at += body.read(b, at, b.size - at)
        }
    }

    /** Il corpo di una richiesta lunga: finché arriva qualcosa si aspetta. Solo per chi è già entrato. */
    fun long(): InputStream = body.also { it.patient = true }

    fun cookie(name: String): String? = headers["cookie"]?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") }?.substring(name.length + 1)
}

/** Una risposta; [length] è -1 se non si sa prima, e allora va a pezzi: chi la riceve si accorge se si interrompe. [closed] si chiama sempre, anche se [write] non è mai partita. */
class HttpResponse(val status: Int, headers: List<Pair<String, String>>, val length: Long, val closed: () -> Unit = {}, val write: (OutputStream) -> Unit) {
    val headers: List<Pair<String, String>> = headers.onEach { (name, value) ->
        // un nome di file non deve poter aggiungere righe
        require((name + value).all { it in ' '..'~' })
    }

    fun with(vararg more: Pair<String, String>) = HttpResponse(status, headers + more, length, closed, write)

    companion object {
        fun bytes(status: Int, type: String, bytes: ByteArray, vararg headers: Pair<String, String>) =
            HttpResponse(status, listOf("Content-Type" to type) + headers, bytes.size.toLong()) { it.write(bytes) }
    }
}

/** Il corpo di una richiesta, a flusso: finisce dove dice Content-Length, e se il collegamento cade prima è un errore, mai una fine normale. */
class HttpBody internal constructor(private val input: InputStream, length: Long, private val before: () -> Unit, private val moved: () -> Unit, private val done: () -> Unit) : InputStream() {
    internal var left = length
        private set
    internal var patient = false
    private var begun = false

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (left == 0L) return -1
        if (!begun) {
            begun = true
            before()
        }
        if (patient) moved()
        val n = input.read(b, off, minOf(len.toLong(), left).toInt())
        if (n < 0) throw EOFException("corpo interrotto")
        left -= n
        // quello che si fa coi byte arrivati è lavoro nostro: un disco lento non è un browser fermo
        if (patient || left == 0L) done()
        return n
    }
}

/**
 * Un server HTTP/1.1 piccolo e severo, senza Android e senza librerie: ascolta solo su [address], capisce solo quello che mandano i browser e
 * rifiuta il resto. Accetta un solo nome, il suo indirizzo con la porta, sia in `Host` sia in `Origin`: un altro sito, anche con un nome fatto
 * apposta per portare qui, non ottiene niente. Un collegamento per thread; chi si ferma a metà lo si stacca, e non toglie il posto agli altri.
 */
class HttpServer(
    private val address: InetAddress,
    port: Int,
    private val limits: HttpLimits = HttpLimits(),
    /** Da dove ci si può collegare. */
    private val allowed: (InetAddress) -> Boolean = { true },
    /** Le strade che può chiedere anche una cornice chiusa, che come origine dice `null`: si leggono e basta, e non si affidano ai biscotti. */
    private val framed: (String) -> Boolean = { false },
    private val handle: (HttpRequest) -> HttpResponse,
) : AutoCloseable {
    private val listening = ServerSocket()
    private val open = ConcurrentHashMap.newKeySet<Connection>()
    private val threads = ThreadPoolExecutor(0, limits.connections, 10, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, "web").apply { isDaemon = true } }
    @Volatile private var closed = false

    val port: Int
    /** Come lo scrive il browser nella barra. */
    val host: String

    init {
        try {
            // riaccendendo subito, i collegamenti di prima non tengono occupata la porta
            listening.reuseAddress = true
            listening.bind(InetSocketAddress(address, port), 50)
        } catch (e: IOException) {
            listening.close()
            throw e
        }
        this.port = listening.localPort
        host = "${address.hostAddress}:${this.port}"
        Thread(::accept, "web-accept").apply { isDaemon = true }.start()
        Thread(::watch, "web-watch").apply { isDaemon = true }.start()
    }

    private fun accept() {
        while (!closed) {
            val socket = try {
                listening.accept()
            } catch (e: IOException) {
                if (closed) return
                // troppi file aperti: si riprova fra poco, non si smette
                Thread.sleep(200)
                continue
            } catch (e: OutOfMemoryError) {
                Thread.sleep(200)
                continue
            }
            // da un collegamento solo non deve dipendere il server, né l'app
            try {
                admit(socket)
            } catch (e: Exception) {
                socket.quietly()
            } catch (e: OutOfMemoryError) {
                socket.quietly()
            } catch (e: StackOverflowError) {
                socket.quietly()
            }
        }
    }

    private fun admit(socket: Socket) {
        val from = socket.inetAddress
        if (closed || !allowed(from) || open.size >= limits.connections || open.count { it.remote == from } >= limits.perAddress) return socket.quietly()
        val c = Connection(socket)
        open += c
        // chiuso proprio adesso: chi chiude può non averlo visto
        if (closed) c.end()
        try {
            threads.execute(c)
        } catch (e: RuntimeException) {
            c.end()
        } catch (e: OutOfMemoryError) {
            // il telefono non dà altri thread
            c.end()
        }
    }

    private fun watch() {
        while (!closed) {
            val now = System.nanoTime()
            // anche se finisce la memoria: senza questo thread chi si ferma a metà non lo si stacca più
            runCatching { for (c in open) runCatching { if (c.late(now)) c.end() } }
            try {
                Thread.sleep(250)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { listening.close() }
        for (c in open) c.end()
        threads.shutdown()
    }

    private inner class Connection(private val socket: Socket) : Runnable {
        val remote: InetAddress = socket.inetAddress
        // quando la si stacca, in nanosecondi; null mentre a lavorare siamo noi
        @Volatile private var deadline: Long? = null

        private fun within(millis: Long?) {
            deadline = millis?.let { System.nanoTime() + it * 1_000_000 }
        }

        fun late(now: Long) = deadline?.let { now - it > 0 } == true

        fun end() {
            open -= this
            socket.quietly()
        }

        override fun run() {
            try {
                socket.tcpNoDelay = true
                val input = socket.getInputStream().buffered(16 * 1024)
                val output = Output(socket.getOutputStream()) { within(if (it) limits.stall else null) }
                within(limits.request)
                while (serve(input, output)) within(limits.idle)
            } catch (e: IOException) {
                // se n'è andato, o l'abbiamo staccato
            } catch (e: Exception) {
                // uno sbaglio nostro chiude questo collegamento, non il server né l'app: di Kotlin può uscire qualunque eccezione
            } catch (e: OutOfMemoryError) {
                // un file rovinato, o troppo grande per questo telefono
            } catch (e: StackOverflowError) {
                // un file con dentro troppi livelli
            } finally {
                end()
            }
        }

        /** Una richiesta e la sua risposta; vero se il collegamento resta aperto per un'altra. */
        private fun serve(input: InputStream, output: Output): Boolean {
            var request: HttpRequest? = null
            val response = try {
                val head = head(input) ?: return false
                request = parse(head, input, output)
                handle(request)
            } catch (e: HttpProblem) {
                HttpResponse.bytes(e.status, "text/plain; charset=utf-8", "${e.status}".toByteArray())
            }
            try {
                return send(request, response, input, output)
            } finally {
                response.closed()
            }
        }

        private fun send(request: HttpRequest?, response: HttpResponse, input: InputStream, output: Output): Boolean {
            // quello che non si è letto della richiesta si confonderebbe con la prossima
            val keep = request != null && request.body.left == 0L && !request.headers["connection"].orEmpty().split(',').any { it.trim().equals("close", true) } && !closed
            val chunked = response.length < 0
            val text = StringBuilder("HTTP/1.1 ${response.status} ${REASONS[response.status] ?: "Status"}\r\n")
            for ((name, value) in response.headers) text.append(name).append(": ").append(value).append("\r\n")
            if (chunked) text.append("Transfer-Encoding: chunked\r\n") else if (response.status != 304) text.append("Content-Length: ${response.length}\r\n")
            text.append(if (keep) "Connection: keep-alive\r\n\r\n" else "Connection: close\r\n\r\n")
            output.write(text.toString().toByteArray(Charsets.ISO_8859_1))
            if (request?.method != "HEAD" && response.status != 304) {
                if (chunked) Chunks(output).let {
                    response.write(it)
                    it.finish()
                } else Exactly(output, response.length).let {
                    response.write(it)
                    if (it.left != 0L) throw IOException("risposta corta")
                }
            }
            output.flush()
            if (!keep) linger(input)
            return keep
        }

        // chiudendo con dei dati ancora da leggere, il sistema può buttare via anche la risposta: si aspetta un momento che l'altro smetta
        private fun linger(input: InputStream) {
            within(2_000)
            runCatching {
                socket.shutdownOutput()
                val b = ByteArray(16 * 1024)
                var all = 0
                while (all < 1 shl 20) all += input.read(b).also { if (it < 0) return }
            }
        }

        /** Le righe dell'intestazione; null se se n'è andato senza chiedere altro. */
        private fun head(input: InputStream): List<String>? {
            val lines = ArrayList<String>()
            val line = ByteArrayOutputStream()
            var size = 0
            while (true) {
                val c = input.read()
                if (c < 0) if (size == 0) return null else throw EOFException()
                // il tempo per una richiesta comincia dal suo primo byte
                if (size == 0) within(limits.request)
                if (++size > limits.headerBytes) throw HttpProblem(431)
                if (c != '\n'.code) {
                    line.write(c)
                    continue
                }
                val b = line.toByteArray()
                if (b.isEmpty() || b.last() != '\r'.code.toByte()) throw HttpProblem(400)
                val text = String(b, 0, b.size - 1, Charsets.ISO_8859_1)
                line.reset()
                if (text.isEmpty()) return lines.ifEmpty { throw HttpProblem(400) }
                if (text.any { it < ' ' && it != '\t' || it == '\u007f' }) throw HttpProblem(400)
                lines += text
                if (lines.size > limits.headers) throw HttpProblem(431)
            }
        }

        private fun parse(lines: List<String>, input: InputStream, output: Output): HttpRequest {
            val first = lines[0].split(' ')
            if (first.size != 3) throw HttpProblem(400)
            val (method, target, version) = first
            if (version != "HTTP/1.1") throw HttpProblem(505)
            val headers = HashMap<String, String>()
            for (l in lines.drop(1)) {
                val at = l.indexOf(':')
                val name = if (at > 0) l.substring(0, at) else throw HttpProblem(400)
                if (!name.all { it in TOKEN }) throw HttpProblem(400)
                val value = l.substring(at + 1).trim(' ', '\t')
                val old = headers.put(name.lowercase(), value)
                // due volte la stessa: di quelle che contano non si sceglie, si rifiuta
                if (old != null) if (name.lowercase() in SINGLE) throw HttpProblem(400) else headers[name.lowercase()] = if (name.equals("cookie", true)) "$old; $value" else "$old, $value"
            }
            if (headers["host"] != host) throw HttpProblem(if (headers["host"] == null) 400 else 421)
            val path = decode(target.substringBefore('?'), false)
            if (headers["origin"].let { it != null && it != "http://$host" && !(it == "null" && method == "GET" && framed(path)) }) throw HttpProblem(403)
            if (method !in METHODS) throw HttpProblem(405)
            // i browser mandano sempre la lunghezza; due modi di dire dove finisce il corpo sono un modo per confondere
            if ("transfer-encoding" in headers) throw HttpProblem(501)
            val length = headers["content-length"]?.let { l -> l.takeIf { it.length in 1..18 && it.all { c -> c in '0'..'9' } }?.toLong() ?: throw HttpProblem(400) } ?: 0L
            if (method != "POST" && length > 0) throw HttpProblem(400)
            if (!target.startsWith("/")) throw HttpProblem(400)
            val waits = headers["expect"].equals("100-continue", true)
            val body = HttpBody(input, length, { if (waits) output.now("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()) }, { within(limits.stall) }, { within(null) })
            val query = HashMap<String, String>()
            for (pair in target.substringAfter('?', "").split('&')) if (pair.isNotEmpty()) {
                if (query.put(decode(pair.substringBefore('='), true), decode(pair.substringAfter('=', ""), true)) != null) throw HttpProblem(400)
            }
            // arrivata tutta, corpo compreso, adesso tocca a noi: una copia può durare minuti
            if (length == 0L) within(null)
            return HttpRequest(method, path, query, headers, remote, length, body)
        }
    }

    /** [moving] è vero mentre si aspetta che l'altro prenda dei byte: se non ne prende per troppo tempo ci pensa [watch]. */
    private class Output(private val out: OutputStream, private val moving: (Boolean) -> Unit) : OutputStream() {
        private val buffer = ByteArray(16 * 1024)
        private var held = 0

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len <= buffer.size - held) {
                System.arraycopy(b, off, buffer, held, len)
                held += len
                return
            }
            flush()
            if (len <= buffer.size) return write(b, off, len)
            var at = off
            while (at < off + len) {
                val n = minOf(PIECE, off + len - at)
                send(b, at, n)
                at += n
            }
        }

        fun now(b: ByteArray) {
            write(b)
            flush()
        }

        override fun flush() {
            if (held == 0) return
            send(buffer, 0, held)
            held = 0
        }

        private fun send(b: ByteArray, off: Int, len: Int) {
            moving(true)
            out.write(b, off, len)
            moving(false)
        }
    }

    private class Exactly(private val out: OutputStream, var left: Long) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (len > left) throw IOException("risposta lunga")
            out.write(b, off, len)
            left -= len
        }

        override fun flush() = out.flush()
    }

    private class Chunks(private val out: OutputStream) : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            // uno vuoto vorrebbe dire che è finita
            if (len == 0) return
            out.write("${Integer.toHexString(len)}\r\n".toByteArray())
            out.write(b, off, len)
            out.write(END)
        }

        fun finish() = out.write("0\r\n\r\n".toByteArray())

        override fun flush() = out.flush()

        private companion object {
            val END = "\r\n".toByteArray()
        }
    }

    companion object {
        private const val PIECE = 64 * 1024
        private val METHODS = setOf("GET", "HEAD", "POST")
        private val SINGLE = setOf("host", "origin", "content-length", "transfer-encoding", "range", "if-range", "expect")
        private val TOKEN = (('a'..'z') + ('A'..'Z') + ('0'..'9') + "!#$%&'*+-.^_`|~".toList()).toSet()
        private val REASONS = mapOf(200 to "OK", 206 to "Partial Content", 304 to "Not Modified", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed",
            409 to "Conflict", 413 to "Content Too Large", 416 to "Range Not Satisfiable", 421 to "Misdirected Request", 429 to "Too Many Requests", 431 to "Request Header Fields Too Large",
            500 to "Internal Server Error", 501 to "Not Implemented", 505 to "HTTP Version Not Supported", 507 to "Insufficient Storage")

        private fun Socket.quietly() {
            try {
                close()
            } catch (e: IOException) {
                // era già chiuso
            }
        }

        /** Decodifica una volta sola, e solo UTF-8 giusto: `%2e%2e` diventa `..` prima che qualcuno lo controlli, `%252e` resta scritto così. */
        internal fun decode(text: String, plus: Boolean): String {
            val out = ByteArrayOutputStream(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '%' -> {
                        val hex = if (i + 2 < text.length) text.substring(i + 1, i + 3) else throw HttpProblem(400)
                        if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw HttpProblem(400)
                        out.write(hex.toInt(16))
                        i += 2
                    }
                    c == '+' && plus -> out.write(' '.code)
                    c in '!'..'~' -> out.write(c.code)
                    else -> throw HttpProblem(400)
                }
                i++
            }
            val s = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(out.toByteArray())).toString()
            } catch (e: CharacterCodingException) {
                throw HttpProblem(400)
            }
            if ('\u0000' in s) throw HttpProblem(400)
            return s
        }
    }
}
