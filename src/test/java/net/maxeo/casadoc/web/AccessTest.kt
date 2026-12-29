package net.maxeo.casadoc.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Chi entra e chi no: codice, password, approvazione, freno. */
class AccessTest {
    private var now = 10_000L
    private var entry = Entry.CODE
    private var password: String? = "giusta-giusta"
    private val access = Access({ entry }, { password }, { now })
    private val home = "192.168.1.20"
    private val other = "192.168.1.5"

    private fun page(address: String = home) = access.page("Firefox, Linux", address)!!

    @Test fun aScannedCodeLetsInOnlyThatPage() {
        val (secret, code) = page()
        val (secondSecret, _) = page()
        assertTrue(access.claim(secret, home) is Access.Claim.Wait)
        val guest = access.scanned(code)!!
        assertEquals("Firefox, Linux" to home, guest.name to guest.address)
        assertTrue("un'altra pagina non entra", access.claim(secondSecret, home) is Access.Claim.Wait)
        assertEquals("né da un altro indirizzo", Access.Claim.Gone, access.claim(secret, other))
        val inside = (access.claim(secret, home) as Access.Claim.In).guest
        assertEquals(guest, access.guest(inside.token, home))
        assertNull("la sessione vale solo da lì", access.guest(inside.token, other))
        assertEquals("si ritira una volta sola", Access.Claim.Gone, access.claim(secret, home))
    }

    @Test fun aCodeIsUsedOnce() {
        val (secret, code) = page()
        assertNotNull(access.scanned(code))
        assertNull(access.scanned(code))
        access.claim(secret, home)
        assertNull(access.scanned(code))
        assertEquals(1, access.guests.size)
    }

    @Test fun aCodeLastsAMinute() {
        val (secret, code) = page()
        now += Access.CODE_LIFE - 1
        assertTrue(access.claim(secret, home) is Access.Claim.Wait)
        now++
        assertNull(access.scanned(code))
        assertEquals(Access.Claim.Gone, access.claim(secret, home))
    }

    @Test fun onlyOurCodes() {
        val (secret, code) = page()
        for (bad in listOf("", "https://example.com", code.removePrefix(Access.PREFIX), Access.PREFIX, code + "x", code.dropLast(1), Access.PREFIX + secret, code.uppercase(), " $code", "$code\n", code.dropLast(1) + "à", "https://example.com/$code")) assertNull(bad, access.scanned(bad))
        assertFalse("il codice non contiene il segreto", secret in code)
        assertTrue(access.guests.isEmpty())
    }

    /** Se la pagina intanto è stata chiusa, chi non ha mai ritirato non resta fra i collegati. */
    @Test fun whoNeverClaimsIsNotInside() {
        val (secret, code) = page()
        val guest = access.scanned(code)!!
        now += 31_000
        access.asking
        assertFalse(guest.inside)
        assertTrue(access.guests.isEmpty())
        assertEquals(Access.Claim.Gone, access.claim(secret, home))
    }

    @Test fun oneAttemptEveryFiveSecondsForEveryone() {
        entry = Entry.PASSWORD
        assertEquals(Access.Login.Wrong, access.login("no", "x", home))
        // anche quella giusta, e anche da un altro indirizzo: chi prova non deve sapere niente
        assertTrue(access.login("giusta-giusta", "x", other) is Access.Login.Slow)
        now += Access.PAUSE - 1
        assertTrue(access.login("giusta-giusta", "x", home) is Access.Login.Slow)
        now++
        assertTrue("chi è stato fermato non allunga l'attesa", access.login("giusta-giusta", "x", home) is Access.Login.In)
        assertTrue("anche dopo una giusta", access.login("giusta-giusta", "x", home) is Access.Login.Slow)
    }

    /** Dopo dieci errori non vale più la password, nemmeno giusta; il codice sì, come sempre: una volta sola e per un minuto. */
    @Test fun tenErrorsCloseThePassword() {
        entry = Entry.PASSWORD
        val inside = (access.login("giusta-giusta", "x", home) as Access.Login.In).guest
        val (secret, code) = page()
        repeat(9) {
            now += Access.PAUSE
            assertEquals(Access.Login.Wrong, access.login("no$it", "x", other))
        }
        now += Access.PAUSE
        val (_, late) = page()
        assertEquals(Access.Login.Shut, access.login("no", "x", other))
        assertTrue(access.shut)
        now += Access.PAUSE
        assertEquals(Access.Login.Shut, access.login("giusta-giusta", "x", home))
        // chi aspettava da prima col codice, e chi arriva dopo
        assertNotNull("il codice vale ancora", access.scanned(late))
        assertNull("una volta sola", access.scanned(late))
        val (fresh, new) = page()
        assertNotNull(access.scanned(new))
        assertTrue(access.claim(fresh, home) is Access.Claim.In)
        now += Access.CODE_LIFE
        assertNull("un minuto", access.scanned(code))
        assertEquals(Access.Claim.Gone, access.claim(secret, home))
        assertEquals("la password resta chiusa", Access.Login.Shut, access.login("giusta-giusta", "x", home))
        assertNotNull("chi c'è resta", access.guest(inside.token, home))
        access.reopen()
        now += Access.PAUSE
        assertTrue(access.login("giusta-giusta", "x", home) is Access.Login.In)
    }

    @Test fun aRightPasswordForgetsTheErrors() {
        entry = Entry.PASSWORD
        repeat(3) {
            repeat(9) {
                now += Access.PAUSE
                access.login("no", "x", home)
            }
            now += Access.PAUSE
            assertTrue(access.login("giusta-giusta", "x", home) is Access.Login.In)
        }
        assertFalse(access.shut)
    }

    @Test fun noPasswordNoLogin() {
        for (e in listOf(Entry.CODE, Entry.OPEN)) {
            entry = e
            assertEquals(Access.Login.Off, access.login("giusta-giusta", "x", home))
        }
        entry = Entry.PASSWORD
        for (none in listOf(null, "")) {
            password = none
            assertEquals(Access.Login.Off, access.login("", "x", home))
        }
    }

    @Test fun askingNeedsAYes() {
        val (secret, _) = page()
        assertNull("solo se si è scelto «senza password»", access.ask(secret, home))
        entry = Entry.OPEN
        assertNull(access.ask(secret, other))
        val number = access.ask(secret, home)!!
        assertTrue(number in 10..99)
        assertEquals("ricaricando non cambia", number, access.ask(secret, home))
        assertEquals(1, access.asking.size)
        assertTrue(access.claim(secret, home) is Access.Claim.Wait)
        assertTrue(access.answer(access.asking.single().id, true))
        assertTrue(access.claim(secret, home) is Access.Claim.In)
        assertTrue(access.asking.isEmpty())
    }

    @Test fun aNoIsANo() {
        entry = Entry.OPEN
        val (secret, code) = page()
        access.ask(secret, home)
        val id = access.asking.single().id
        assertTrue(access.answer(id, false))
        assertFalse("la seconda risposta non conta", access.answer(id, true))
        assertNull(access.scanned(code))
        assertEquals(Access.Claim.Refused, access.claim(secret, home))
        assertNull("non può insistere subito", access.ask(page().first, home))
        now += Access.REFUSED
        assertNotNull(access.ask(page().first, home))
    }

    @Test fun aRequestExpires() {
        entry = Entry.OPEN
        val (secret, _) = page()
        access.ask(secret, home)
        val id = access.asking.single().id
        now += Access.ASK_LIFE
        assertFalse(access.answer(id, true))
        assertTrue(access.guests.isEmpty())
    }

    @Test fun thePhoneIsNotFloodedWithRequests() {
        entry = Entry.OPEN
        val pages = (1..8).map { "203.0.113.$it" to page("203.0.113.$it").first }
        assertEquals(3, pages.count { (address, secret) -> access.ask(secret, address) != null })
        assertNull("una sola per dispositivo", access.ask(page("203.0.113.1").first, "203.0.113.1"))
    }

    @Test fun pagesAreFewForEachAddress() {
        val first = page()
        repeat(40) { page() }
        assertEquals("ricaricando se ne va la più vecchia", Access.Claim.Gone, access.claim(first.first, home))
        repeat(200) { access.page("x", "203.0.113.$it") }
        assertNull(access.page("x", "198.51.100.9"))
    }

    @Test fun disconnecting() {
        val (secret, code) = page()
        access.scanned(code)
        val g = (access.claim(secret, home) as Access.Claim.In).guest
        access.disconnect(g)
        assertFalse(g.inside)
        assertNull(access.guest(g.token, home))
        val (_, more) = page()
        val second = access.scanned(more)!!
        access.clear()
        assertFalse(second.inside)
        assertTrue(access.guests.isEmpty())
    }

    @Test fun theNameIsOneOfOurs() {
        assertEquals("Edge, Windows", Access.nameOf("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0"))
        assertEquals("Safari, iPhone", Access.nameOf("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"))
        assertEquals("Firefox, Linux", Access.nameOf("Mozilla/5.0 (X11; Linux x86_64; rv:146.0) Gecko/20100101 Firefox/146.0"))
        assertEquals("Chrome, Android", Access.nameOf("Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"))
        assertEquals("Browser", Access.nameOf("La banca chiede il codice"))
        assertEquals("Browser", Access.nameOf(null))
    }

    @Test fun passwords() {
        val made = List(200) { Passwords.create(Random(it.toLong())) }
        assertTrue(made.all { Regex("[a-z2-9]{4}(-[a-z2-9]{4}){2}").matches(it) && !Passwords.weak(it) })
        for (weak in listOf("", "casa", "12345678", "password1", "Password!", "aaaaaaaaaa", "abcdefghij", "87654321", "qwerty12", "19850412")) assertTrue(weak, Passwords.weak(weak))
        for (good in listOf("cavallo-pila-graffetta", "Tr3nta-pere")) assertFalse(good, Passwords.weak(good))
    }

    @Test fun ports() {
        for (bad in listOf(0, 80, 1023, 6000, 6665, 6669, 10080, 65536, -1)) assertFalse("$bad", Ports.valid(bad))
        for (good in listOf(1024, 8080, 65535)) assertTrue("$good", Ports.valid(good))
        val random = Random(1)
        assertTrue(List(5_000) { Ports.random(random, 5000) }.all { it in 1024..9999 && Ports.valid(it) && it != 5000 })
    }
}
