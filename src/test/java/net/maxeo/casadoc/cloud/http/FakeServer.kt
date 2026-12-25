package net.maxeo.casadoc.cloud.http

import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Un server che risponde quello che vuole la prova: per i comportamenti che quelli veri non hanno. */
class FakeServer(private val answer: (Asked) -> Answer) : Closeable {
    class Asked(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)
    class Answer(val code: Int, val headers: Map<String, String> = emptyMap(), val body: InputStream = InputStream.nullInputStream()) {
        constructor(code: Int, headers: Map<String, String>, body: String) : this(code, headers, body.byteInputStream())
    }

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val address = "http://127.0.0.1:${socket.localPort}"
    val asked = CopyOnWriteArrayList<Asked>()

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { s.use(::serve) } }
            }
        }
    }

    /** Una richiesta per collegamento. */
    private fun serve(s: Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) append(c.toChar()) } }
        val (method, path) = line().split(' ')
        val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val a = Asked(method, path, headers, input.readNBytes(headers["content-length"]?.toInt() ?: 0))
        asked += a
        val r = answer(a)
        val out = s.getOutputStream()
        out.write(("HTTP/1.1 ${r.code} x\r\nConnection: close\r\n" + r.headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n").toByteArray())
        r.body.copyTo(out)
    }

    override fun close() = socket.close()
}
