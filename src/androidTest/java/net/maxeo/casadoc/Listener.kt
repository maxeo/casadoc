package net.maxeo.casadoc

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Un server di prova sul telefono: segna chiunque lo chiami, anche solo aprendo la connessione, e a chi chiede `/redirect` manda altrove. */
class Listener : Closeable {
    private val web = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val udp = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
    val port get() = web.localPort
    val udpPort get() = udp.localPort
    val heard = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (!web.isClosed) runCatching {
                web.accept().use { s ->
                    s.soTimeout = 1000
                    val line = runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull()
                    heard += line ?: "connessione senza richiesta"
                    val answer = if (line.orEmpty().contains("/redirect")) "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/landed\r\n" else "HTTP/1.1 200 OK\r\nAccess-Control-Allow-Origin: *\r\nContent-Type: text/plain\r\n"
                    s.getOutputStream().write("${answer}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            }
        }
        thread(isDaemon = true) {
            while (!udp.isClosed) runCatching {
                udp.receive(DatagramPacket(ByteArray(2000), 2000))
                heard += "UDP"
            }
        }
    }

    override fun close() {
        web.close()
        udp.close()
    }
}
