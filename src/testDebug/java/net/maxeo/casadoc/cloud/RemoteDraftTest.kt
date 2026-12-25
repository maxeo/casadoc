package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.cloud.RemoteField.ACCESS_KEY
import net.maxeo.casadoc.cloud.RemoteField.ADDRESS
import net.maxeo.casadoc.cloud.RemoteField.BUCKET
import net.maxeo.casadoc.cloud.RemoteField.FOLDER
import net.maxeo.casadoc.cloud.RemoteField.PASSPHRASE
import net.maxeo.casadoc.cloud.RemoteField.PASSWORD
import net.maxeo.casadoc.cloud.RemoteField.PORT
import net.maxeo.casadoc.cloud.RemoteField.PRIVATE_KEY
import net.maxeo.casadoc.cloud.RemoteField.SHARE
import net.maxeo.casadoc.cloud.RemoteField.USER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteDraftTest {
    private fun of(kind: RemoteKind, vararg typed: Pair<RemoteField, String>, saved: SavedRemote? = null, trusted: String? = null) = RemoteDraft.of(kind, mapOf(*typed), saved, trusted)
    private fun missing(kind: RemoteKind, vararg typed: Pair<RemoteField, String>, saved: SavedRemote? = null) = assertThrows(RemoteDraft.Incomplete::class.java) { of(kind, *typed, saved = saved) }.fields

    @Test fun webAddress() {
        fun address(typed: String) = of(RemoteKind.WEBDAV, ADDRESS to typed, USER to "u", PASSWORD to "p").fields[ADDRESS]
        assertEquals("https://nas.example/dav", address(" nas.example/dav "))
        assertEquals("http://192.168.1.2:8080/dav", address("HTTP://192.168.1.2:8080/dav"))
        assertEquals("https://nas.example/Miei%20file", address("nas.example/Miei file"))
        for (bad in listOf("ftp://nas.example", "https://", "file:///etc/hosts", "https:///x")) assertEquals(bad, setOf(ADDRESS), missing(RemoteKind.WEBDAV, ADDRESS to bad, USER to "u", PASSWORD to "p"))
    }

    /** Nell'indirizzo la password resterebbe leggibile. */
    @Test fun passwordInTheAddressIsMoved() {
        val web = of(RemoteKind.WEBDAV, ADDRESS to "https://mario:se%40greta@nas.example/dav").fields
        assertEquals(mapOf(ADDRESS to "https://nas.example/dav", USER to "mario", PASSWORD to "se@greta"), web)
        val ssh = of(RemoteKind.SFTP, ADDRESS to "sftp://mario:segreta@nas.example:2222/home").fields
        assertEquals(mapOf(ADDRESS to "nas.example", USER to "mario", PASSWORD to "segreta", PORT to "2222", FOLDER to "/home"), ssh)
    }

    @Test fun windowsShare() {
        assertEquals(mapOf(ADDRESS to "nas", SHARE to "Foto", FOLDER to "2024/Mare"), of(RemoteKind.SMB, ADDRESS to "\\\\nas\\Foto\\2024\\Mare").fields)
    }

    @Test fun missingFields() {
        assertEquals(setOf(USER, PASSWORD), missing(RemoteKind.WEBDAV, ADDRESS to "a.example"))
        assertEquals(setOf(BUCKET, RemoteField.SECRET_KEY), missing(RemoteKind.S3, ADDRESS to "a.example", ACCESS_KEY to "k"))
        assertEquals(setOf(PASSWORD), missing(RemoteKind.SFTP, ADDRESS to "a.example", USER to "u"))
        of(RemoteKind.SFTP, ADDRESS to "a.example", USER to "u", PRIVATE_KEY to "k")
        assertEquals(setOf(PORT), missing(RemoteKind.SMB, ADDRESS to "a", SHARE to "s", PORT to "99999"))
    }

    private val saved = SavedRemote(RemoteAccount("a", RemoteKind.WEBDAV, "x", mapOf(ADDRESS to "https://nas.example/dav", USER to "u", PASSWORD to "vecchia"), "impronta"))

    @Test fun savedPasswordStaysWithItsServer() {
        assertEquals("vecchia", of(RemoteKind.WEBDAV, ADDRESS to "https://nas.example/altro", USER to "u", saved = saved).fields[PASSWORD])
        assertEquals("nuova", of(RemoteKind.WEBDAV, ADDRESS to "https://nas.example/dav", USER to "u", PASSWORD to "nuova", saved = saved).fields[PASSWORD])
        for (other in listOf("https://nas.example.evil.example/dav", "https://nas.example:444/dav", "http://nas.example/dav", "http://nas.example:443/dav"))
            assertEquals(other, setOf(PASSWORD), missing(RemoteKind.WEBDAV, ADDRESS to other, USER to "u", saved = saved))
        assertEquals(setOf(PASSWORD), missing(RemoteKind.WEBDAV, ADDRESS to "https://nas.example/dav", USER to "u", saved = saved.copy(locked = true)))
    }

    @Test fun fingerprintStaysWithItsServer() {
        assertEquals("impronta", of(RemoteKind.WEBDAV, ADDRESS to "https://nas.example/dav", USER to "u", saved = saved, trusted = "impronta").trusted)
        assertNull(of(RemoteKind.WEBDAV, ADDRESS to "https://altro.example", USER to "u", PASSWORD to "p", saved = saved, trusted = "impronta").trusted)
    }

    @Test fun keyInsteadOfPassword() {
        val ssh = SavedRemote(RemoteAccount("a", RemoteKind.SFTP, "x", mapOf(ADDRESS to "nas", USER to "u", PASSWORD to "vecchia")))
        val now = of(RemoteKind.SFTP, ADDRESS to "nas", USER to "u", PRIVATE_KEY to "chiave", PASSPHRASE to "frase", saved = ssh).fields
        assertFalse(PASSWORD in now)
        val back = of(RemoteKind.SFTP, ADDRESS to "nas", USER to "u", PASSWORD to "p", saved = SavedRemote(ssh.account.copy(fields = now))).fields
        assertEquals(mapOf(ADDRESS to "nas", USER to "u", PASSWORD to "p"), back)
    }

    @Test fun plainWarning() {
        assertTrue(RemoteDraft.isPlain(RemoteKind.WEBDAV, mapOf(ADDRESS to " HTTP://nas")))
        assertFalse(RemoteDraft.isPlain(RemoteKind.WEBDAV, mapOf(ADDRESS to "nas")))
        assertFalse(RemoteDraft.isPlain(RemoteKind.WEBDAV, mapOf(ADDRESS to "https://nas")))
    }
}
