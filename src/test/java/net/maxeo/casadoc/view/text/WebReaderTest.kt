package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebReaderTest {
    private fun <T> web(name: String, bytes: ByteArray, use: (PageSource) -> T) = withFile(name, bytes) { f -> WebReader.open(f, name).use(use) }

    private fun PageSource.page() = String(resource("page.html")!!.bytes)

    @Test fun pageInItsFrame() = web("a.html", "<!DOCTYPE html><html><head><title>x</title><base href='http://a.it/'></head><body style='min-height:100vh'><a href=\"#su\">su</a> <a class=b href='https://x.it'>fuori</a>".toByteArray()) {
        val frame = it.html(0)
        assertTrue(frame.contains("<iframe data-foreign sandbox=\"allow-same-origin allow-top-navigation-by-user-activation\" src=\"res/page.html\">"))
        assertFalse(frame.contains("allow-scripts"))
        assertTrue(it.page().startsWith("<!DOCTYPE html><html><head><base target=\"_top\"><title>"))
        assertTrue(it.page().contains("<a target=\"_self\" href=\"#su\">") && it.page().contains("<a class=b href") && it.page().contains("<x-base") && it.page().contains("min-height:800px"))
        assertTrue(plain(it.html(1)).contains("<title>x</title>"))
        assertNull(it.resource("altro"))
    }

    @Test fun encodings() {
        web("a.html", "<meta charset=iso-8859-15><p>perché €".toByteArray(charset("iso-8859-15"))) { assertTrue(it.page().contains("perché €")) }
        web("a.html", "<p>perché".toByteArray(Charsets.ISO_8859_1)) { assertTrue(it.page().contains("perché")) }
        web("a.html", ByteArray(0)) { it.page() }
    }

    @Test fun saysWhatIsMissing() {
        web("a.html", "<div id=root></div><script>build()</script>".toByteArray()) { assertTrue(it.info.warnings.single().contains("script")) }
        web("a.html", "<p>ciao<img src=\"https://x.it/a.png\">".toByteArray()) { assertTrue(it.info.warnings.single().contains("da fuori")) }
        web("a.html", "<p>ciao<img src=\"data:image/png;base64,AA\">".toByteArray()) { assertTrue(it.info.warnings.isEmpty()) }
    }

    private val archive = listOf(
        "From: <Salvata>", "MIME-Version: 1.0", "Content-Type: multipart/related;", "\ttype=\"text/html\";", "\tboundary=\"--b--1\"", "", "",
        "----b--1", "Content-Type: text/html; charset=utf-8", "Content-Transfer-Encoding: quoted-printable", "Content-Location: https://x.it/dir/pagina", "",
        "<html><head><link rel=3D\"stylesheet\" href=3D\"../s.css\"></head><body>perch=C3=A9 lun=", "ga<img src=3D\"foto.png\" srcset=3D\"a 2x\"><img src=3D\"cid:uno@x\"><img src=3D\"https://altro.it/z.png\"></body></html>",
        "----b--1", "Content-Type: text/css", "Content-Location: https://x.it/s.css", "", "body{background:url(dir/foto.png)}",
        "----b--1", "Content-Type: image/png", "Content-Transfer-Encoding: base64", "Content-Location: https://x.it/dir/foto.png", "Content-ID: <uno@x>", "", "AQID", "BAU=", "----b--1--", "",
    ).joinToString("\r\n").toByteArray()

    @Test fun mhtmlServesItsPieces() = web("a.mhtml", archive) {
        val page = it.page()
        assertTrue(page, page.contains("perché lunga<img src=\"m2\"") && page.contains("href=\"m1\"") && page.contains("<img src=\"m2\"><img src=\"https://altro.it/z.png\">") && !page.contains(" srcset"))
        assertEquals("body{background:url(m2)}", String(it.resource("m1")!!.bytes).trim())
        assertEquals(listOf<Byte>(1, 2, 3, 4, 5), it.resource("m2")!!.bytes.toList())
        assertEquals("image/png", it.resource("m2")!!.type)
        assertNull(it.resource("m9"))
    }

    @Test fun brokenMhtml() {
        assertThrows(UnreadableException::class.java) { web("a.mht", "niente".toByteArray()) { } }
        for (n in listOf(100, 200, 300, 400, 600, 800)) try {
            web("a.mht", archive.copyOf(n)) { it.page() }
        } catch (e: UnreadableException) {
            assertTrue(n < 400)
        }
    }

    @Test(timeout = 20_000) fun hostilePagesStayFast() {
        for (s in listOf("<a ", "<a href=", "<img src", "<script>", "<!--", "<head", "url(", "<", "<a x href=\"#", "<base ")) {
            web("a.html", s.repeat(1_000_000 / s.length).toByteArray()) { it.page() }
        }
    }
}
