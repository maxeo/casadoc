package net.maxeo.casadoc.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class RemoteAccountsTest {
    @get:Rule val temp = TemporaryFolder()
    private val file by lazy { File(temp.root, "cloud/accounts.json") }
    private var key: SecretKey? = null
    private val secrets = RemoteSecrets { create -> key ?: if (create) KeyGenerator.getInstance("AES").run { init(256); generateKey() }.also { key = it } else null }
    private val accounts by lazy { RemoteAccounts(file, secrets) }
    private val home = RemoteAccount("a", RemoteKind.SFTP, "Casa", mapOf(RemoteField.ADDRESS to "casa.example", RemoteField.USER to "prova", RemoteField.PASSWORD to "segretissima", RemoteField.PRIVATE_KEY to "chiave-privata"), "SHA256:abc")
    private val work = RemoteAccount("b", RemoteKind.WEBDAV, "Lavoro", mapOf(RemoteField.ADDRESS to "https://lavoro.example", RemoteField.USER to "u", RemoteField.PASSWORD to "altra"))

    @Test fun savedAndReadBack() {
        accounts.save(home)
        accounts.save(work)
        assertEquals(listOf(SavedRemote(home), SavedRemote(work)), RemoteAccounts(file, secrets).list())
        accounts.save(home.copy(name = "Casa nuova"))
        assertEquals(listOf("Casa nuova", "Lavoro"), accounts.list().map { it.account.name })
        accounts.remove("a")
        assertEquals(listOf("b"), accounts.list().map { it.account.id })
    }

    @Test fun secretsAreNeverInTheFileNorInTheText() {
        accounts.save(home)
        val text = file.readText()
        for (s in listOf("segretissima", "chiave-privata")) {
            assertFalse(s in text)
            assertFalse(s in home.toString() || s in SavedRemote(home).toString())
        }
        assertTrue("casa.example" in text)
        // la stessa password due volte non si riconosce
        assertNotEquals(secrets.seal("x", "a"), secrets.seal("x", "a"))
    }

    @Test fun lostKeyAsksAgain() {
        accounts.save(home)
        for (lost in listOf(null, KeyGenerator.getInstance("AES").generateKey())) {
            key = lost
            val saved = accounts.list().single()
            assertTrue(saved.locked)
            assertNull(saved.account.fields[RemoteField.PASSWORD])
            assertEquals("casa.example", saved.account.fields[RemoteField.ADDRESS])
        }
        accounts.rename("a", "Altro nome")
        accounts.save(home)
        assertEquals(SavedRemote(home), accounts.list().single())
    }

    @Test fun brokenKeyStoreDoesNotCrash() {
        accounts.save(home)
        assertTrue(RemoteAccounts(file, RemoteSecrets { throw IllegalStateException("keystore") }).list().single().locked)
    }

    @Test fun secretIsTiedToItsPlace() {
        val sealed = secrets.seal("x", "a/PASSWORD")
        assertEquals("x", secrets.open(sealed, "a/PASSWORD"))
        assertNull(secrets.open(sealed, "b/PASSWORD"))
        for (bad in listOf("", "%%%", "AAAA", sealed.dropLast(8), sealed.reversed())) assertNull(bad, secrets.open(bad, "a/PASSWORD"))
    }

    @Test fun damagedFileIsKeptAside() {
        file.parentFile!!.mkdirs()
        file.writeText("{ rotto")
        assertEquals(emptyList<SavedRemote>(), accounts.list())
        assertEquals("{ rotto", File(file.path + ".damaged").readText())
        accounts.save(work)
        assertEquals(SavedRemote(work), accounts.list().single())
    }

    /** Un servizio che questa versione non conosce non si vede, ma non si perde. */
    @Test fun unknownServiceSurvives() {
        accounts.save(work)
        file.writeText(file.readText().replace("WEBDAV", "FUTURE"))
        assertEquals(emptyList<SavedRemote>(), accounts.list())
        accounts.save(home)
        assertTrue("FUTURE" in file.readText())
    }
}
