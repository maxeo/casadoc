package net.maxeo.casadoc.cloud.sftp

import net.maxeo.casadoc.cloud.CloudServers
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStoreContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SftpStoreTest : RemoteStoreContract() {
    override val names = super.names + "barra\\rovescia.txt"
    private val password = RemoteField.PASSWORD to CloudServers.PASSWORD

    private fun open(a: RemoteAccount?) = a?.let(::SftpStore)
    override fun connect() = open(CloudServers.sftp(password))
    override fun wrongCredentials() = open(CloudServers.sftp(RemoteField.PASSWORD to "sbagliata"))
    override fun unreachable() = open(CloudServers.off(CloudServers.sftp(password)))
    override fun almostFull() = open(CloudServers.sftp(password, RemoteField.FOLDER to "/small"))

    @Test fun keys() {
        for (name in listOf("ed25519", "rsa")) SftpStore(CloudServers.sftp(RemoteField.PRIVATE_KEY to CloudServers.key(name))!!).use { it.check() }
        for (name in listOf("ed25519-phrase", "rsa-phrase", "rsa-pem")) {
            val key = RemoteField.PRIVATE_KEY to CloudServers.key(name)
            SftpStore(CloudServers.sftp(key, RemoteField.PASSPHRASE to CloudServers.PHRASE)!!).use { it.check() }
            SftpStore(CloudServers.sftp(key, RemoteField.PASSPHRASE to "sbagliata")!!).use { assertEquals(name, RemoteProblem.AUTH, problem { it.check() }) }
        }
        SftpStore(CloudServers.sftp(RemoteField.PRIVATE_KEY to "non è una chiave")!!).use { assertEquals(RemoteProblem.AUTH, problem { it.check() }) }
    }

    @Test fun theServerKeyMustBeKnown() {
        assertTrue(CloudServers.fingerprint!!, CloudServers.fingerprint!!.matches(Regex("SHA256:[A-Za-z0-9+/]{43}")))
        SftpStore(CloudServers.sftp(password, trusted = "SHA256:un'altra")!!).use { assertEquals(RemoteProblem.CERTIFICATE, problem { it.check() }) }
    }

    @Test fun startsFromAFolder() {
        write("a.txt", "a")
        for (path in listOf(folder.name, folder.id)) SftpStore(CloudServers.sftp(password, RemoteField.FOLDER to path)!!).use { s ->
            assertEquals(listOf("a.txt"), s.list(s.root).entries.map { it.name })
        }
    }
}
