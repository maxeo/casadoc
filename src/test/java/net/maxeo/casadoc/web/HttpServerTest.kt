package net.maxeo.casadoc.web

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Il server contro richieste sbagliate, a metà, lente e troppe. */
class HttpServerTest {
    private val handled = AtomicInteger()
    private var server: HttpServer? = null

    private fun start(limits: HttpLimits = HttpLimits(), allowed: (InetAddress) -> Boolean = { true }, handle: (HttpRequest) -> HttpResponse = { r -> HttpResponse.bytes(200, "text/plain", "${r.path}|${r.query["q"]}".toByteArray()) }) =
        HttpServer(HERE, 0, limits, allowed) { handled.incrementAndGet(); handle(it) }.also { server = it }

    @After fun stop() {
        server?.close()
    }

    private fun HttpServer.ask(line: String, vararg headers: String, host: String? = "127.0.0.1:$port", body: String = "") =
        raw(port, "$line HTTP/1.1\r\n" + listOfNotNull(host?.let { "Host: $it" }).plus(headers).joinToString("") { "$it\r\n" } + "\r\n" + body, !line.startsWith("HEAD"))

    @Test fun answers() {
        val s = start()
        assertEquals("/a b|ciao è", s.ask("GET /a%20b?q=ciao+%C3%A8").text)
        assertEquals("", s.ask("HEAD /x").text)
    }

    /** Un file rovinato può far finire lo spazio o la memoria a chi lo legge: si chiude quel collegamento, non l'app. */
    @Test fun runningOutOfMemoryClosesOnlyThatConnection() {
        val crashes = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            for (error in listOf(StackOverflowError("finto"), OutOfMemoryError("finto"))) {
                var refuse = false
                val s = start(allowed = { if (refuse) throw error else true }) { r ->
                    when (r.path) {
                        "/prima" -> throw error
                        "/durante" -> HttpResponse(200, emptyList(), -1) { it.write(1); it.flush(); throw error }
                        else -> HttpResponse.bytes(200, "text/plain", "ok".toByteArray())
                    }
                }
                for (path in listOf("/prima", "/durante")) {
                    assertTrue(path, runCatching { s.ask("GET $path") }.isFailure)
                    assertEquals("ok", s.ask("GET /").text)
                }
                refuse = true
                assertTrue("all'ingresso", runCatching { s.ask("GET /") }.isFailure)
                refuse = false
                assertEquals("ok", s.ask("GET /").text)
                s.close()
            }
            Thread.sleep(200)
            assertTrue("$crashes", crashes.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun onlyItsOwnNameIsServed() {
        val s = start()
        for (host in listOf("evil.example", "evil.example:${s.port}", "127.0.0.1", "127.0.0.1:${s.port}.evil.example", "localhost:${s.port}", "127.0.0.1:1", "[::1]:${s.port}", ""))
            assertEquals(host, 421, s.ask("GET /", host = host).status)
        assertEquals(400, s.ask("GET /", host = null).status)
        assertEquals(400, s.ask("GET /", "Host: 127.0.0.1:${s.port}").status)
        assertEquals(0, handled.get())
    }

    @Test fun onlyItsOwnPagesMayAsk() {
        val s = start()
        for (origin in listOf("http://evil.example", "null", "https://127.0.0.1:${s.port}", "http://127.0.0.1", "http://127.0.0.1:${s.port}/", "")) assertEquals(origin, 403, s.ask("POST /", "Origin: $origin").status)
        assertEquals(0, handled.get())
        assertEquals(200, s.ask("POST /", "Origin: http://127.0.0.1:${s.port}").status)
    }

    /** La cornice di un file non è di nessuno, e può solo leggere le sue strade. */
    @Test fun aSealedFrameMayOnlyRead() {
        val s = HttpServer(HERE, 0, framed = { it.startsWith("/view/") }) { HttpResponse.bytes(200, "text/plain", "ok".toByteArray()) }.also { server = it }
        assertEquals(200, s.ask("GET /view/a", "Origin: null").status)
        for (line in listOf("GET /", "GET /views", "GET /x/view/", "POST /view/a", "HEAD /view/a")) assertEquals(line, 403, s.ask(line, "Origin: null").status)
        assertEquals(403, s.ask("GET /view/a", "Origin: http://evil.example").status)
    }

    @Test fun brokenRequestsAreRefused() {
        val s = start()
        for ((line, status) in listOf("GET  /" to 400, "GET" to 400, "GET http://x/" to 400, "GET x" to 400, "PUT /" to 405, "OPTIONS /" to 405, "TRACE /" to 405, "get /" to 405,
            "GET /%" to 400, "GET /%2" to 400, "GET /%zz" to 400, "GET /%00" to 400, "GET /%c0%af" to 400, "GET /%ff" to 400, "GET /\u00e8" to 400, "GET /?q=1&q=2" to 400)) assertEquals(line, status, s.ask(line).status)
        for (h in listOf("Senza due punti", ": vuoto", "Con spazio : x", " piega: x", "X: a\u0001b")) assertEquals(h, 400, s.ask("GET /", h).status)
        assertEquals(505, raw(s.port, "GET / HTTP/1.0\r\nHost: 127.0.0.1:${s.port}\r\n\r\n").status)
        assertEquals("a capo senza ritorno", 400, raw(s.port, "GET / HTTP/1.1\nHost: 127.0.0.1:${s.port}\n\n").status)
        assertEquals(0, handled.get())
    }

    /** Due modi di dire dove finisce il corpo sono il modo di nascondere una richiesta dentro un'altra. */
    @Test fun aBodyHasOneLength() {
        val s = start()
        assertEquals(501, s.ask("POST /", "Transfer-Encoding: chunked", body = "0\r\n\r\n").status)
        assertEquals(501, s.ask("POST /", "Transfer-Encoding: chunked", "Content-Length: 5", body = "0\r\n\r\n").status)
        assertEquals(400, s.ask("POST /", "Content-Length: 1", "Content-Length: 2", body = "xx").status)
        for (l in listOf("-1", "+1", "1,1", "0x1", "", "9999999999999999999", "1 1")) assertEquals(l, 400, s.ask("POST /", "Content-Length: $l").status)
        assertEquals(400, s.ask("GET /", "Content-Length: 1", body = "x").status)
        assertEquals(0, handled.get())
    }

    @Test fun headersHaveALimit() {
        val s = start()
        assertEquals(431, s.ask("GET /" + "a".repeat(17_000)).status)
        assertEquals(431, s.ask("GET /", "X: " + "a".repeat(17_000)).status)
        assertEquals(431, s.ask("GET /", *Array(70) { "X$it: a" }).status)
        assertEquals(0, handled.get())
    }

    @Test fun oneConnectionServesMoreRequests() {
        val s = start()
        Socket(HERE, s.port).use { c ->
            c.soTimeout = 5_000
            val input = c.getInputStream().buffered()
            for (n in 1..3) {
                c.getOutputStream().write("GET /$n HTTP/1.1\r\nHost: ${s.host}\r\n\r\n".toByteArray())
                assertEquals("/$n|null", input.answer().text)
            }
            c.getOutputStream().write("GET /4 HTTP/1.1\r\nHost: ${s.host}\r\nConnection: close\r\n\r\n".toByteArray())
            assertEquals("/4|null", input.answer().text)
            assertEquals(-1, input.read())
        }
    }

    /** Un corpo che nessuno ha letto non deve diventare la richiesta dopo. */
    @Test fun anUnreadBodyIsNotTheNextRequest() {
        val s = start()
        val inner = "GET /nascosta HTTP/1.1\r\nHost: ${s.host}\r\n\r\n"
        Socket(HERE, s.port).use { c ->
            c.soTimeout = 5_000
            val input = c.getInputStream().buffered()
            c.getOutputStream().write("POST /vera HTTP/1.1\r\nHost: ${s.host}\r\nContent-Length: ${inner.length}\r\n\r\n$inner".toByteArray())
            assertEquals("/vera|null", input.answer().text)
            assertEquals(-1, input.read())
        }
        assertEquals(1, handled.get())
    }

    @Test fun aSlowOneDoesNotStopTheOthersAndIsDropped() {
        val s = start(HttpLimits(request = 700, idle = 700))
        Socket(HERE, s.port).use { slow ->
            slow.soTimeout = 5_000
            slow.getOutputStream().write("GET / HTTP/1.1\r\nHo".toByteArray())
            Socket(HERE, s.port).use { mute ->
                mute.soTimeout = 5_000
                assertEquals(200, s.ask("GET /").status)
                // anche chi manda un byte ogni tanto finisce il tempo
                val from = System.nanoTime()
                while (System.nanoTime() - from < 600_000_000) {
                    slow.getOutputStream().write('s'.code)
                    Thread.sleep(100)
                }
                assertTrue(closed(slow))
                assertTrue(closed(mute))
            }
        }
        assertEquals(1, handled.get())
    }

    private fun closed(s: Socket) = try {
        s.getInputStream().read() < 0
    } catch (e: java.net.SocketTimeoutException) {
        false
    } catch (e: IOException) {
        true
    }

    @Test fun aBodyThatStopsIsAnError() {
        val seen = CountDownLatch(1)
        var error: Throwable? = null
        val s = start(HttpLimits(stall = 700)) { r ->
            try {
                r.long().readBytes()
            } catch (e: Throwable) {
                error = e
                throw e
            } finally {
                seen.countDown()
            }
            HttpResponse.bytes(200, "text/plain", ByteArray(0))
        }
        Socket(HERE, s.port).use { c ->
            c.getOutputStream().write("POST / HTTP/1.1\r\nHost: ${s.host}\r\nContent-Length: 1000\r\n\r\nmeta".toByteArray())
            assertTrue(seen.await(5, TimeUnit.SECONDS))
        }
        assertTrue("$error", error is IOException)
    }

    @Test fun whoDoesNotTakeTheAnswerIsDropped() {
        val seen = CountDownLatch(1)
        val s = start(HttpLimits(stall = 700)) { _ ->
            HttpResponse(200, emptyList(), 1L shl 40) { out ->
                try {
                    val b = ByteArray(64 * 1024)
                    while (true) out.write(b)
                } finally {
                    seen.countDown()
                }
            }
        }
        Socket(HERE, s.port).use { c ->
            c.getOutputStream().write("GET / HTTP/1.1\r\nHost: ${s.host}\r\n\r\n".toByteArray())
            assertTrue(seen.await(10, TimeUnit.SECONDS))
        }
    }

    /** Il tempo conta quello che aspettiamo dal browser, non il lavoro del telefono. */
    @Test fun longWorkIsNotAStall() {
        val s = start(HttpLimits(request = 500, idle = 500, stall = 500)) { r ->
            r.small()
            Thread.sleep(1_200)
            HttpResponse(200, emptyList(), -1) { out ->
                out.write("a".toByteArray())
                out.flush()
                Thread.sleep(1_200)
                out.write("b".toByteArray())
            }
        }
        assertEquals("ab", s.ask("POST /", "Content-Length: 2", body = "xx").text)
    }

    @Test fun connectionsHaveALimit() {
        val s = start(HttpLimits(connections = 6, perAddress = 3))
        val held = List(3) { Socket(HERE, s.port).also { it.soTimeout = 3_000 } }
        Thread.sleep(300)
        Socket(HERE, s.port).use {
            it.soTimeout = 3_000
            assertTrue(closed(it))
        }
        held.forEach(Socket::close)
        Thread.sleep(600)
        assertEquals(200, s.ask("GET /").status)
    }

    @Test fun onlyAllowedAddressesConnect() {
        val s = start(allowed = { false })
        Socket(HERE, s.port).use {
            it.soTimeout = 3_000
            assertTrue(closed(it))
        }
        assertEquals(0, handled.get())
    }

    @Test fun closingDropsEveryone() {
        val s = start()
        Socket(HERE, s.port).use { c ->
            c.soTimeout = 3_000
            Thread.sleep(200)
            s.close()
            assertTrue(closed(c))
        }
        assertTrue(runCatching { Socket(HERE, s.port).close() }.isFailure)
        // e la porta è subito libera
        HttpServer(HERE, s.port) { throw HttpProblem(404) }.close()
    }

    @Test fun aNameCannotAddHeaders() {
        assertTrue(runCatching { HttpResponse(200, listOf("X" to "a\r\nSet-Cookie: x=1"), 0) {} }.isFailure)
        val d = WebSite.disposition("attachment", "l'\"etichetta\"; è 😀\r\nX: y\\.txt")
        assertTrue(d, d.all { it in ' '..'~' })
        assertEquals(2, d.count { it == '"' })
        assertTrue(d, d.endsWith("filename*=UTF-8''l%27%22etichetta%22%3B%20%C3%A8%20%F0%9F%98%80%0D%0AX%3A%20y%5C.txt"))
    }

    @Test fun decodesOnce() {
        assertEquals("/../a", HttpServer.decode("/%2e%2E%2fa", false))
        assertEquals("/%2e%2e/a", HttpServer.decode("/%252e%252e/a", false))
        assertEquals("a+b", HttpServer.decode("a+b", false))
        assertEquals("a b", HttpServer.decode("a+b", true))
    }

    @Test fun ranges() {
        assertEquals(0L..9L, WebSite.part("bytes=0-9", 100))
        assertEquals(90L..99L, WebSite.part("bytes=90-", 100))
        assertEquals(90L..99L, WebSite.part("bytes=90-500", 100))
        assertEquals(95L..99L, WebSite.part("bytes=-5", 100))
        assertEquals(0L..99L, WebSite.part("bytes=-500", 100))
        for (bad in listOf("bytes=100-", "bytes=-0")) assertTrue(bad, WebSite.part(bad, 100)!!.isEmpty())
        assertTrue(WebSite.part("bytes=0-", 0)!!.isEmpty())
        for (none in listOf("bytes=-", "bytes=9-1", "bytes=0-1,5-6", "righe=0-1", "bytes=a-b", "bytes=99999999999999999999-")) assertNull(none, WebSite.part(none, 100))
    }

    /** Cinque giga a flusso, avanti e indietro: la memoria non deve crescere con loro. */
    @Test fun fiveGigabytesInConstantMemory() {
        val total = 5L * 1024 * 1024 * 1024
        val got = AtomicLong()
        val s = start { r ->
            if (r.method == "POST") {
                val b = ByteArray(1 shl 18)
                val input = r.long()
                while (true) got.addAndGet(input.read(b).also { if (it < 0) return@start HttpResponse.bytes(200, "text/plain", ByteArray(0)) }.toLong())
            }
            HttpResponse(200, emptyList(), total) { out -> ByteArray(1 shl 18).let { b -> repeat((total / b.size).toInt()) { out.write(b) } } }
        }
        val runtime = Runtime.getRuntime()
        fun used() = runtime.totalMemory() - runtime.freeMemory()
        System.gc()
        val before = used()
        var most = 0L
        val b = ByteArray(1 shl 18)
        Socket(HERE, s.port).use { c ->
            c.getOutputStream().write("GET / HTTP/1.1\r\nHost: ${s.host}\r\nConnection: close\r\n\r\n".toByteArray())
            val input = c.getInputStream()
            var n = 0L
            var step = 0
            while (true) {
                n += input.read(b).also { if (it < 0) return@use assertTrue("$n", n in total..total + 500) }
                if (++step % 4000 == 0) {
                    System.gc()
                    most = maxOf(most, used() - before)
                }
            }
        }
        Socket(HERE, s.port).use { c ->
            c.getOutputStream().write("POST / HTTP/1.1\r\nHost: ${s.host}\r\nContent-Length: $total\r\n\r\n".toByteArray())
            for (i in 1..(total / b.size).toInt()) {
                c.getOutputStream().write(b)
                if (i % 4000 == 0) {
                    System.gc()
                    most = maxOf(most, used() - before)
                }
            }
            assertEquals(200, c.getInputStream().buffered().answer().status)
        }
        assertEquals(total, got.get())
        assertTrue("$most byte in più", most < 16L * 1024 * 1024)
    }

    @Test fun aHeadIsNotServedTwice() = assertFalse(start().ask("HEAD /").headers.containsKey("transfer-encoding"))
}
