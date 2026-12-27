package net.maxeo.casadoc.cloud.http

import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.all
import net.maxeo.casadoc.cloud.http.FakeServer.Answer
import net.maxeo.casadoc.cloud.s3.S3Store
import net.maxeo.casadoc.cloud.webdav.HttpLogin
import net.maxeo.casadoc.cloud.webdav.WebDavStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

/** Server che sbagliano o che lo fanno apposta. */
class HostileServerTest {
    private fun webdav(address: String) = WebDavStore(RemoteAccount("p", RemoteKind.WEBDAV, "p", mapOf(RemoteField.ADDRESS to address, RemoteField.USER to "tester", RemoteField.PASSWORD to "segretissima")))
    private fun s3(address: String) = S3Store(RemoteAccount("p", RemoteKind.S3, "p", mapOf(RemoteField.ADDRESS to address, RemoteField.BUCKET to "b", RemoteField.ACCESS_KEY to "k", RemoteField.SECRET_KEY to "s")))

    private fun problem(block: () -> Unit) = try {
        block()
        null
    } catch (e: RemoteException) {
        e.problem
    }

    private fun response(href: String, folder: Boolean = false) =
        "<d:response><d:href>$href</d:href><d:propstat><d:prop><d:resourcetype>${if (folder) "<d:collection/>" else ""}</d:resourcetype><d:getetag>\"x\"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"

    private fun multi(inside: String, before: String = "") = Answer(207, emptyMap(), "<?xml version=\"1.0\"?>$before<d:multistatus xmlns:d=\"DAV:\">$inside</d:multistatus>")

    @Test fun namesThatPointElsewhereAreNotShown() {
        val bad = listOf("/../../etc/passwd", "/..%2F..%2Ffuori", "/%2e%2e", "/a%00b", "/%2E").joinToString("") { response(it) }
        FakeServer { multi(response("/", true) + bad + response("/buono%20%C3%A8.txt") + response("http://altrove/x/assoluto.txt") + response("/100%.txt")) }.use { s ->
            // «passwd» resta, ma come nome dentro questa cartella: di quello che c'era prima non si tiene niente
            assertEquals(listOf("passwd", "buono è.txt", "assoluto.txt", "100%.txt"), webdav(s.address).use { w -> w.list(w.root).entries.map { it.name }.also { _ -> assertTrue(w.list(w.root).entries.all { it.id == "/" + it.name }) } })
        }
    }

    @Test fun entitiesAreRefused() {
        val bomb = "<!DOCTYPE d [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;\"><!ENTITY e SYSTEM \"file:///etc/passwd\">]>"
        FakeServer { multi(response("/", true) + response("/&b;&e;"), bomb) }.use { s ->
            assertEquals(RemoteProblem.BROKEN, problem { webdav(s.address).use { it.check() } })
        }
    }

    @Test fun endlessAnswersStop() {
        /** Ripete [piece] per sempre. */
        fun endless(start: String, piece: String) = object : InputStream() {
            val p = piece.toByteArray()
            val s = start.toByteArray()
            var at = 0L
            override fun read() = (if (at < s.size) s[at.toInt()] else p[((at - s.size) % p.size).toInt()]).toInt().also { at++ }
        }
        for (piece in listOf("<a>", "<a/>", "aaaaaaaaaa", response("/x"))) {
            FakeServer { Answer(207, emptyMap(), endless("<d:multistatus xmlns:d=\"DAV:\">" + response("/", true), piece)) }.use { s ->
                assertEquals(piece, RemoteProblem.BROKEN, problem { webdav(s.address).use { it.check() } })
            }
        }
    }

    @Test fun theListMustEnd() {
        FakeServer { Answer(200, emptyMap(), "<ListBucketResult><IsTruncated>true</IsTruncated><NextContinuationToken>t</NextContinuationToken><Contents><Key>a</Key><Size>1</Size></Contents></ListBucketResult>") }.use { s ->
            s3(s.address).use { store ->
                val next = store.list(store.root).next
                assertEquals("t", next)
                assertEquals(RemoteProblem.BROKEN, problem { store.list(store.root, next) })
            }
        }
    }

    @Test fun anotherServerNeverGetsTheCredentials() {
        FakeServer { Answer(200, emptyMap(), "contenuto") }.use { other ->
            FakeServer { a ->
                if ("authorization" !in a.headers) Answer(401, mapOf("WWW-Authenticate" to "Basic realm=\"x\""))
                else if (a.method == "GET") Answer(302, mapOf("Location" to "${other.address}/firmato?x=1"))
                else multi(response("/", true))
            }.use { s ->
                webdav(s.address).use { w -> assertEquals("contenuto", w.read("/a.txt").use { String(it.readBytes()) }) }
                assertFalse(other.asked.isEmpty())
                assertTrue(other.asked.none { "authorization" in it.headers })
            }
        }
    }

    @Test fun aServerThatStopsHalfwayIsNotAFile() {
        FakeServer { a -> if (a.method == "GET") Answer(200, mapOf("Content-Length" to "1000"), "corto") else multi(response("/", true)) }.use { s ->
            assertEquals(RemoteProblem.OFFLINE, problem { webdav(s.address).use { w -> w.read("/a").use { it.readBytes() } } })
        }
    }

    @Test fun rangeIsRespectedEvenByWhoIgnoresIt() {
        FakeServer { a -> if (a.method == "GET") Answer(200, emptyMap(), "0123456789") else multi(response("/", true)) }.use { s ->
            assertEquals("789", webdav(s.address).use { w -> w.read("/a", 7).use { String(it.readBytes()) } })
        }
    }

    /** I registri possono finire in una segnalazione: niente password, indirizzi o nomi. */
    @Test fun errorsHoldNoSecrets() {
        FakeServer { Answer(401, mapOf("WWW-Authenticate" to "Basic realm=\"x\"")) }.use { s ->
            webdav(s.address).use {
                try {
                    it.check()
                } catch (e: RemoteException) {
                    assertFalse("segretissima" in e.stackTraceToString() || "tester" in e.stackTraceToString())
                }
            }
        }
    }

    @Test fun challenges() {
        val h = "Digest realm=\"a, \\\"b\\\"\", nonce=\"n=1\", qop=\"auth,auth-int\", algorithm=SHA-256, Basic realm=\"c\""
        val p = HttpLogin.parse(h)
        assertEquals(listOf("Digest", "Basic"), p.map { it.first })
        assertEquals("a, \"b\"", p[0].second["realm"])
        val login = HttpLogin("u\"x", "p")
        assertNull(login.header("GET", "/"))
        assertTrue(login.learn(listOf("Digest realm=\"r\", nonce=\"vecchio\", algorithm=MD5, qop=\"auth\"", h), null))
        val sent = HttpLogin.parse(login.header("GET", "/a?b")!!)[0].second
        fun hash(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("u\"x", sent["username"])
        assertEquals(hash("${hash("u\"x:a, \"b\":p")}:n=1:00000001:${sent["cnonce"]}:auth:${hash("GET:/a?b")}"), sent["response"])
        assertFalse(login.learn(listOf(h), "Digest x"))
        assertTrue(login.learn(listOf("$h, stale=true".replace("Basic realm=\"c\", ", "")), "Digest x"))
    }

    @Test fun percentEncoding() {
        for (t in listOf("a b+c%d#e/f?g&h", "è日😀", "~-._", "%zz", "100%")) assertEquals(t, unpercent(percent(t)))
        assertEquals("100%", unpercent("100%"))
        assertEquals("%+1a%-1", unpercent("%+1a%-1"))
        assertNotNull(RemoteHttp.address("esempio.it/dav").takeIf { it.isHttps })
        assertEquals(RemoteProblem.UNSUPPORTED, problem { RemoteHttp.address("ftp://x") })
    }

    /** Poche voci enormi e tante piccole: conta quanto è lungo l'elenco intero. */
    @Test fun listingsHaveALimitAsAWhole() {
        val big = "e".repeat(99_000)
        val entry = "<d:response><d:href>/f</d:href><d:propstat><d:prop><d:getetag>$big</d:getetag><d:getcontenttype>$big</d:getcontenttype><d:getlastmodified>$big</d:getlastmodified><d:displayname>$big</d:displayname></d:prop></d:propstat></d:response>"
        FakeServer { multi(response("/", true) + entry.repeat(75)) }.use { s -> assertEquals(RemoteProblem.BROKEN, problem { webdav(s.address).use { it.list(it.root) } }) }
        val name = "nome-lungo-di-un-file-".repeat(8)
        FakeServer { multi(response("/", true) + (1..20_000).joinToString("") { response("/$name$it") }) }.use { s -> assertEquals(20_000, webdav(s.address).use { it.list(it.root).entries.size }) }
    }

    @Test(timeout = 20_000) fun downloadsStopAtTheDeclaredSize() {
        val list = "<d:response><d:href>/a.txt</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>10</d:getcontentlength><d:getetag>\"x\"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
        val zeros = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        val folder = java.nio.file.Files.createTempDirectory("remoti").toFile()
        try {
            FakeServer { a -> if (a.method == "GET") Answer(200, emptyMap(), zeros) else multi(list) }.use { s ->
                webdav(s.address).use { store ->
                    var most = 0L
                    val progress = net.maxeo.casadoc.files.Progress { done, _, _ ->
                        most = done
                        check(done < 32 shl 20) { "non si ferma" }
                    }
                    assertEquals(RemoteProblem.BROKEN, problem { net.maxeo.casadoc.cloud.RemoteCache(folder).fetch("p", store, store.entry("/a.txt"), progress) })
                    assertTrue("$most", most < 1 shl 20)
                }
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    /** Un elenco a pezzi che non finisce mai, ogni volta con un segno nuovo. */
    @Test(timeout = 20_000) fun endlessPagesStop() {
        var page = 0
        FakeServer { page++; Answer(200, emptyMap(), "<ListBucketResult><IsTruncated>true</IsTruncated><NextContinuationToken>t$page</NextContinuationToken><Contents><Key>k$page</Key><Size>1</Size></Contents></ListBucketResult>") }.use { s ->
            assertEquals(RemoteProblem.BROKEN, problem { s3(s.address).use { it.all(it.root, 50) { check(page < 500) { "non si ferma" } } } })
        }
    }
}
