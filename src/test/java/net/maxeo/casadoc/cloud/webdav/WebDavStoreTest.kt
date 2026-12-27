package net.maxeo.casadoc.cloud.webdav

import net.maxeo.casadoc.cloud.CloudServers
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStoreContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

abstract class WebDavContract(private val port: Int, private val address: String) : RemoteStoreContract() {
    protected open val password = CloudServers.PASSWORD
    override fun connect() = CloudServers.webdav(address, port, password = password)?.let(::WebDavStore)
    override fun wrongCredentials() = CloudServers.webdav(address, port, password = "sbagliata")?.let(::WebDavStore)
    override fun unreachable() = CloudServers.off(CloudServers.webdav(address, port))?.let(::WebDavStore)
}

/** Dall'indirizzo che si scrive di solito, senza la parte WebDAV. */
class WebDavNextcloudTest : WebDavContract(19003, "http://127.0.0.1:19003") {
    override val password by lazy { CloudServers.key("nextcloud-app") }

    // non ha pagine, e ogni file gli costa mezzo secondo
    override val many = 250
    // la versione cambia una volta al secondo
    override val tick = 1_100L
    override fun almostFull() = CloudServers.webdav("http://127.0.0.1:19003", 19003, user = "small")?.let(::WebDavStore)

    @Test fun theAddressWithTheUserWorksToo() {
        WebDavStore(CloudServers.webdav("http://127.0.0.1:19003/remote.php/dav/files/tester", 19003)!!).use { assertEquals(folder.name, it.entry(folder.id).name) }
    }

    /** Un file grande va a pezzi: anche così chi è arrivato prima non si copre. */
    @Test fun aLargeUploadSeesTheConflict() {
        val size = 60L * 1024 * 1024
        val e = write("a.bin", "prima")
        val other = connect()!!
        val slow = object : java.io.InputStream() {
            val inside = Noise(size)
            var done = 0L
            override fun read() = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int) = inside.read(b, off, len).also {
                done += it
                if (done > size / 2 && done - it <= size / 2) write("a.bin", "di un altro", e, by = other)
            }
        }
        other.use { assertEquals(RemoteProblem.CONFLICT, problem { store.write(folder.id, "a.bin", size, slow, e) }) }
        assertEquals("di un altro", text(list().single()))
    }
}

class WebDavBasicTest : WebDavContract(19004, "http://127.0.0.1:19004/basic/") {
    override fun almostFull() = CloudServers.webdav("http://127.0.0.1:19004/small", 19004)?.let(::WebDavStore)

    @Test fun followsTheSameServerOnly() {
        WebDavStore(CloudServers.webdav("http://127.0.0.1:19004/moved/", 19004)!!).use { assertEquals(folder.name, it.entry(folder.id).name) }
        WebDavStore(CloudServers.webdav("http://127.0.0.1:19004/elsewhere/", 19004)!!).use { assertEquals(RemoteProblem.UNSUPPORTED, problem { it.check() }) }
    }

    /** Un certificato fatto in casa si dice con la sua impronta, e si accetta solo quella. */
    @Test fun homemadeCertificate() {
        val address = "https://127.0.0.1:19005/basic/"
        assumeTrue(CloudServers.on(19005))
        fun attempt(trusted: String?): RemoteException? = WebDavStore(CloudServers.webdav(address, 19005, trusted = trusted)!!).use {
            try {
                it.check()
                null
            } catch (e: RemoteException) {
                e
            }
        }
        val refused = attempt(null)
        assertEquals(RemoteProblem.CERTIFICATE, refused?.problem)
        assertNotNull(refused?.fingerprint)
        assertTrue(refused!!.fingerprint!!, refused.fingerprint!!.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
        assertEquals(refused.fingerprint, attempt("00:11")?.fingerprint)
        assertEquals(null, attempt(refused.fingerprint))
    }
}

class WebDavDigestTest : WebDavContract(19004, "http://127.0.0.1:19004/digest/")
