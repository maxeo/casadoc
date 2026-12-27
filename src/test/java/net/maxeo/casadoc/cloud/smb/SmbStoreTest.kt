package net.maxeo.casadoc.cloud.smb

import net.maxeo.casadoc.cloud.CloudServers
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStoreContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

abstract class SmbContract(private val share: String) : RemoteStoreContract() {
    override val names = super.names.filter { n -> n.none { it in "\\:*?\"<>|" } }
    override fun connect() = CloudServers.smb(share)?.let(::SmbStore)
    override fun wrongCredentials() = CloudServers.smb(share, password = "sbagliata")?.let(::SmbStore)
    override fun unreachable() = CloudServers.off(CloudServers.smb(share))?.let(::SmbStore)
    override fun almostFull() = CloudServers.smb("small")?.let(::SmbStore)

    @Test fun windowsNames() {
        for (n in listOf("a:b", "a\\b", "a*", "a?", "a|b")) assertEquals(n, RemoteProblem.UNSUPPORTED, problem { write(n, "x") })
        assertEquals(0, list().size)
    }

    @Test fun missingShare() {
        SmbStore(CloudServers.smb("non-esiste")!!).use { assertEquals(RemoteProblem.NOT_FOUND, problem { it.check() }) }
    }

    @Test fun startsFromAFolder() {
        write("a.txt", "a")
        SmbStore(CloudServers.smb("$share\\${folder.name}")!!).use { s -> assertEquals(listOf("a.txt"), s.list(s.root).entries.map { it.name }) }
    }
}

/** Il server vuole ogni messaggio firmato. */
class SmbSignedTest : SmbContract("private")

/** Una condivisione che vuole la cifratura. */
class SmbSealedTest : SmbContract("sealed")

/** Senza utente. */
class SmbGuestTest {
    private fun account(port: Int) = CloudServers.account(port, RemoteKind.SMB, RemoteField.ADDRESS to "\\\\127.0.0.1", RemoteField.PORT to "$port", RemoteField.SHARE to "public")

    @Test fun aServerThatWantsSignaturesHasNoGuests() {
        val a = account(19007)
        assumeTrue(a != null)
        val e = org.junit.Assert.assertThrows(net.maxeo.casadoc.cloud.RemoteException::class.java) { SmbStore(a!!).use { it.check() } }
        assertEquals(RemoteProblem.AUTH, e.problem)
    }

    /** Chi ha scritto utente e password non deve ritrovarsi ospite di un server che non li ha controllati. */
    @Test fun aUserIsNotTakenAsAGuest() {
        val a = CloudServers.account(19008, RemoteKind.SMB, RemoteField.ADDRESS to "127.0.0.1", RemoteField.PORT to "19008", RemoteField.SHARE to "public", RemoteField.USER to "sconosciuto", RemoteField.PASSWORD to "inventata")
        assumeTrue(a != null)
        val e = org.junit.Assert.assertThrows(net.maxeo.casadoc.cloud.RemoteException::class.java) { SmbStore(a!!).use { it.check() } }
        assertEquals(RemoteProblem.AUTH, e.problem)
    }

    @Test fun publicFolder() {
        val a = account(19008)
        assumeTrue(a != null)
        SmbStore(a!!).use { s ->
            s.check()
            val e = s.write(s.root, "ospite-${System.nanoTime()}.txt", 4, "ciao".byteInputStream())
            assertEquals("ciao", s.read(e.id).use { String(it.readBytes()) })
            s.delete(e)
            assertNotNull(s.space())
        }
    }
}
