package net.maxeo.casadoc.updates

import net.maxeo.casadoc.cloud.oauth.Request
import net.maxeo.casadoc.cloud.oauth.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private val tag = "https://github.com/maxeo/casadoc/releases/tag/"

    @Test fun ordineDelleVersioni() {
        val order = listOf("0.4.8", "0.4.8.1", "0.4.9", "0.4.14", "0.4.14.1", "0.4.15-beta.1", "0.4.15-beta.2", "0.4.15-beta.10", "0.4.15", "0.10", "1.0")
        for (i in order.indices) for (j in order.indices) assertEquals("${order[i]} ${order[j]}", i.compareTo(j), Release.compare(order[i], order[j]))
        assertEquals(0, Release.compare("0.4", "0.4.0"))
        assertTrue(Release("0.4.15").newerThan("0.4.14.1", 99))
        assertFalse(Release("0.4.14.1").newerThan("0.4.14.1", 1))
        assertTrue(Release(null, 21).newerThan("9.9", 20))
        assertFalse(Release(null, 20).newerThan("0.1", 20))
    }

    @Test fun siSalvaESiRilegge() {
        for (r in listOf(Release("0.4.15"), Release(null, 21))) assertEquals(r, Release.read(r.save()))
        for (s in listOf(null, "", "#", "#x", "../0.4", "0.4.15-beta")) assertNull("$s", Release.read(s))
    }

    @Test fun soloLePagineDelleVersioni() {
        assertEquals("0.4.14.1", GitHubReleases.version("${tag}v0.4.14.1"))
        for (s in listOf(null, "", "${tag}v", "${tag}samples-1", "${tag}v0.4.15/../../x", "${tag}v0.4.15?x=1", "http://github.com/maxeo/casadoc/releases/tag/v0.4.15",
            "https://github.com.example.org/maxeo/casadoc/releases/tag/v0.4.15", "https://github.com/altri/casadoc/releases/tag/v0.4.15")) assertNull("$s", GitHubReleases.version(s))
    }

    @Test fun chiedeSoloLaPagina() {
        val asked = ArrayList<Request>()
        fun answer(code: Int, location: String?) = GitHubReleases { r ->
            asked += r
            Response(code, { if (it == "Location") location else null }, ByteArray(0).inputStream()) { }
        }.latest()
        assertEquals(Release("0.4.15"), answer(302, "${tag}v0.4.15"))
        assertNull(answer(200, "${tag}v0.4.15"))
        assertNull(answer(302, null))
        assertNull(answer(503, null))
        val first = asked.first()
        assertEquals("https://github.com/maxeo/casadoc/releases/latest", first.url)
        assertEquals(mapOf("User-Agent" to "CasaDoc"), first.headers)
        assertNull(first.body)
    }

    @Test fun leBetaSoloAChiLeChiede() {
        fun entry(tag: String) = "<entry><link rel=\"alternate\" type=\"text/html\" href=\"$tag\"/><content type=\"html\">&lt;a href=&quot;${this.tag}v9.9&quot;&gt;</content></entry>"
        fun newest(code: Int, vararg tags: String): Release? = GitHubReleases { r ->
            assertEquals("https://github.com/maxeo/casadoc/releases.atom", r.url)
            assertEquals(mapOf("User-Agent" to "CasaDoc"), r.headers)
            Response(code, { null }, "<feed>${tags.joinToString("") { entry(it) }}</feed>".toByteArray().inputStream()) { }
        }.newest()
        assertEquals(Release("0.4.15-beta.2"), newest(200, "${tag}cutout-1", "${tag}v0.4.14.2", "${tag}v0.4.15-beta.2", "${tag}v0.4.15-beta.1"))
        assertEquals(Release("0.4.15"), newest(200, "${tag}v0.4.15-beta.2", "${tag}v0.4.15"))
        assertNull(newest(200, "${tag}samples-1", "https://github.com/altri/casadoc/releases/tag/v9.0"))
        assertNull(newest(503, "${tag}v0.4.15"))
        assertTrue(Release("0.4.15-beta.1").beta)
        assertFalse(Release("0.4.15").beta || Release(null, 30).beta)
        assertTrue(Release("0.4.15").newerThan("0.4.15-beta.3", 30))
        assertFalse(Release("0.4.14.2").newerThan("0.4.15-beta.1", 30))
        // la pagina dell'ultima versione non deve mai portare a una beta
        assertNull(GitHubReleases { Response(302, { "${tag}v0.4.15-beta.1" }, ByteArray(0).inputStream()) { } }.latest())
    }

    @Test fun unaVoltaAlGiorno() {
        val hour = 3_600_000L
        val now = 1_000 * hour
        assertFalse(Updates.due(now, now))
        assertFalse(Updates.due(now - 12 * hour, now))
        assertTrue(Updates.due(now - 24 * hour, now))
        assertTrue(Updates.due(now + hour, now))
    }
}
