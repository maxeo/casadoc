package net.maxeo.casadoc.view

import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.XmlTexts
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Non è una prova ma uno strumento: con `-Ppreview="file;file"` apre i file nella pagina vera, col browser del PC, e lascia in
 * build/preview/<file>/ le immagini e l'HTML (tools/preview.py). Così si guarda un lettore senza telefono.
 */
class PreviewTest {
    @Test fun preview() {
        val files = System.getProperty("preview.files").orEmpty().split(';').filter { it.isNotBlank() }
        assumeTrue(files.isNotEmpty())
        val language = System.getProperty("preview.language").orEmpty()
        if (language.isNotEmpty()) Texts.current = XmlTexts(if (language == "en") "values" else "values-$language", Locale.forLanguageTag(language.replace("-r", "-")))
        val servers = files.map { f -> PageServer({ Readers.open(File(f), File(f).name) }) { name -> File("src/main/assets/viewer", name).takeIf { it.isFile }?.readBytes() } }
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { socket ->
            thread(isDaemon = true) {
                while (!socket.isClosed) runCatching { socket.accept() }.onSuccess { thread(isDaemon = true) { runCatching { it.use { c -> serve(c, servers) } }.onFailure { e -> println("server di prova: $e\n${e.stackTrace.take(8).joinToString("\n")}") } } }
            }
            val out = File("build/preview").absolutePath
            val process = ProcessBuilder(listOf(System.getProperty("preview.python"), "tools/preview.py", "${socket.localPort}", out) + files.map { File(it).name }).redirectErrorStream(true).start()
            println(process.inputStream.bufferedReader().readText())
            assertEquals(0, process.waitFor())
        }
        servers.forEach { it.close() }
    }

    // una richiesta per connessione: «GET /0/part/1?a=b HTTP/1.1», dove il primo numero è il file
    private fun serve(socket: Socket, servers: List<PageServer>) {
        val input = socket.getInputStream().bufferedReader()
        // il browser apre anche connessioni che poi non usa
        val address = (input.readLine() ?: return).split(' ')[1]
        while (input.readLine().isNotEmpty()) Unit
        val path = URLDecoder.decode(address.substringBefore('?').replace("+", "%2B"), "UTF-8").removePrefix("/")
        val query = address.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val a = path.substringBefore('/').toIntOrNull()?.let(servers::getOrNull)?.answer(path.substringAfter('/'), query) ?: Answer(404, "text/plain", ByteArray(0))
        val headers = mapOf("Content-Type" to a.type + "; charset=utf-8", "Content-Length" to "${a.bytes.size}", "Connection" to "close") + a.headers
        socket.getOutputStream().run {
            write("HTTP/1.1 ${a.status} X\r\n${headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }}\r\n".toByteArray())
            write(a.bytes)
            flush()
        }
    }
}
