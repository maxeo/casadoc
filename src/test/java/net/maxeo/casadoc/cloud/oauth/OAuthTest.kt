package net.maxeo.casadoc.cloud.oauth

import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class OAuthTest {
    private lateinit var tokens: FakeTokens
    private lateinit var http: FakeHttp
    private var last: Call? = null

    /** Le risposte d'esempio della documentazione di Google e di Microsoft. */
    private var exchange = """{"access_token": "1/fFAGRNJru1FTz70BzhT3Zg", "expires_in": 3920, "token_type": "Bearer", "scope": "s1 s2", "refresh_token": "1//duraturo"}"""

    @Before fun start() {
        Retry.unitMs = 1
        tokens = FakeTokens(rotate = true)
        http = FakeHttp { c -> last = c; if (c.form["grant_type"] == "authorization_code") Answer(200, exchange) else tokens.answer(c) }
    }

    @After fun stop() {
        Retry.unitMs = 1000
        http.close()
    }

    private fun service(scope: String = "s1 s2") = OAuthService("app-1", "https://example.org/auth", "${http.url}/token", "net.maxeo.casadoc://oauth/prova", scope, mapOf("token_access_type" to "offline"))

    private fun problem(block: () -> Unit): RemoteException? = try {
        block()
        null
    } catch (e: RemoteException) {
        e
    }

    @Test fun challengeOfTheRfc() {
        // RFC 7636, appendice B
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Authorization.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        assertTrue(Regex("[A-Za-z0-9._~-]{43,128}").matches(Authorization.random()))
        assertNotEquals(Authorization.random(), Authorization.random())
    }

    @Test fun pageAndExchange() {
        val a = Authorization(service(), "verificatore", "stato")
        val q = Call.fields(a.url.substringAfter('?'))
        assertEquals(
            mapOf(
                "client_id" to "app-1", "redirect_uri" to "net.maxeo.casadoc://oauth/prova", "response_type" to "code", "scope" to "s1 s2", "state" to "stato",
                "code_challenge" to Authorization.challenge("verificatore"), "code_challenge_method" to "S256", "token_access_type" to "offline",
            ),
            q,
        )
        val t = a.finish("net.maxeo.casadoc://oauth/prova?state=stato&code=4%2FP7q&scope=s1#")
        assertEquals("1//duraturo", t.refresh)
        assertEquals(mapOf("client_id" to "app-1", "grant_type" to "authorization_code", "code" to "4/P7q", "redirect_uri" to "net.maxeo.casadoc://oauth/prova", "code_verifier" to "verificatore"), last!!.form)
    }

    @Test fun answersThatAreNotOurs() {
        val a = Authorization(service(), "v", "stato")
        for (r in listOf("x://a?code=1&state=altro", "x://a?code=1", "x://a", "x://a?state=%&code=1", "x://a?state=stato", "x://a?state=stato&error=access_denied")) {
            assertEquals(r, RemoteProblem.AUTH, problem { a.finish(r) }?.problem)
        }
        assertEquals("nessuna richiesta parte", emptyList<String>(), http.seen)
        // un testo arrivato da fuori non finisce nei registri
        assertFalse(problem { a.finish("x://a?state=stato&error=ciao+%3Cb%3E") }!!.message!!.contains("ciao"))
    }

    @Test fun permissionsNotGiven() {
        val drive = "https://www.googleapis.com/auth/drive"
        exchange = """{"access_token": "a", "refresh_token": "r", "scope": "openid"}"""
        assertEquals(RemoteProblem.FORBIDDEN, problem { Authorization(service(drive), "v", "s").finish("x://a?state=s&code=1") }?.problem)
        exchange = """{"access_token": "a", "scope": "s1 s2"}"""
        assertEquals("senza token duraturo", RemoteProblem.AUTH, problem { Authorization(service(), "v", "s").finish("x://a?state=s&code=1") }?.problem)
    }

    @Test fun oneRenewalForManyThreads() {
        val saved = ArrayList<String>()
        val s = tokens.session(http.url) { saved += it }
        val pool = Executors.newFixedThreadPool(16)
        fun all(bad: String?) = pool.invokeAll((1..16).map { Callable { s.token(bad) } }).map { it.get() }.toSet()
        assertEquals(setOf("breve-1"), all(null))
        assertEquals("tutti rifiutati insieme, un rinnovo solo", setOf("breve-2"), all("breve-1"))
        pool.shutdown()
        assertEquals(2, tokens.renewals.get())
        assertEquals("il token cambiato si conserva", listOf("duraturo-1", "duraturo-2"), saved)
    }

    @Test fun revokedIsSaidOnce() {
        val s = tokens.session(http.url, token = "tolto")
        repeat(3) { assertEquals(RemoteProblem.AUTH, problem { s.token() }?.problem) }
        assertEquals(1, http.seen.size)
        assertFalse(problem { s.token() }!!.message!!.contains("tolto"))
    }

    @Test fun passingTroublesAreNotRevocations() {
        val s = tokens.session(http.url)
        http.before = { Answer(503, "") }
        assertEquals(RemoteProblem.BUSY, problem { s.token() }?.problem)
        http.fault = { Fault.HALF }
        assertEquals(RemoteProblem.OFFLINE, problem { s.token() }?.problem)
        http.fault = { null }
        http.before = { null }
        assertEquals("breve-1", s.token())
    }

    @Test fun waitsWhatTheServiceSays() {
        assertEquals(10L, Retry.delay(0, "10"))
        assertEquals("troppo: si dice che è occupato", null, Retry.delay(0, "3600"))
        assertEquals(listOf(1L, 2L, 4L, 8L, null), (0..4).map { Retry.delay(it) })
        assertEquals("una data non è un numero: attesa crescente", 1L, Retry.delay(0, "Fri, 25 Dec 2026 10:00:00 GMT"))
    }

    @Test fun references() {
        for (s in listOf("root", "abc", "d/abc", "abc>def", "b!x/ab!1>c!y/cd!2")) assertEquals(s, ItemRef.parse(s).toString())
        assertEquals(ItemRef("d", "e"), ItemRef.parse("abc>d/e").real)
    }

    @Test fun onlyTheAnswerOfThisSignInCounts() {
        val page = Authorization(service()).url
        val state = page.substringAfter("&state=").substringBefore('&')
        val back = "net.maxeo.casadoc://oauth/prova"
        assertTrue(answers(page, "$back?code=1&state=$state") && answers(page, "$back?state=$state&error=access_denied#x"))
        for (other in listOf(back, "$back?code=1", "$back?code=1&state=", "$back?code=1&state=altro", "$back?code=1#state=$state", "net.maxeo.casadoc:x")) assertFalse(other, answers(page, other))
    }
}
