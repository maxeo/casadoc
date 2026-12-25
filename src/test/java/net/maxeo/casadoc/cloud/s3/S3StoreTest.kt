package net.maxeo.casadoc.cloud.s3

import net.maxeo.casadoc.cloud.CloudServers
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStoreContract
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.MessageDigest

abstract class S3Contract(private val port: Int) : RemoteStoreContract() {
    override fun connect() = CloudServers.s3(port)?.let(::S3Store)
    override fun wrongCredentials() = CloudServers.s3(port, secret = CloudServers.SECRET.reversed())?.let(::S3Store)
    override fun unreachable() = CloudServers.off(CloudServers.s3(port))?.let(::S3Store)

    @Test fun startsFromAFolder() {
        write("a.txt", "a", into = store.createFolder(folder.id, "sotto è"))
        S3Store(CloudServers.s3(port, folder = "/${folder.name}/sotto è/")!!).use { s ->
            assertEquals(listOf("a.txt"), s.list(s.root).entries.map { it.name })
            s.write(s.root, "b.txt", 1, "b".byteInputStream())
        }
        assertEquals(2, list(folder.id + "sotto è/").size)
    }

    /** Una copia oltre il limite del server va a pezzi: qui il limite è abbassato. */
    @Test fun copiesInPieces() {
        val size = 30L * 1024 * 1024
        S3Store(CloudServers.s3(port)!!, 5 * 1024 * 1024, 25L * 1024 * 1024).use { s ->
            val sum = MessageDigest.getInstance("SHA-256")
            val e = s.rename(s.write(folder.id, "grande", size, Noise(size, sum)), "copiato")
            assertArrayEquals(sum.digest(), s.read(e.id).use { digest(it) })
        }
        assertEquals(listOf("copiato"), list().map { it.name })
    }

    @Test fun theBucketMustExist() {
        val s = CloudServers.s3(port, bucket = "non-esiste")
        assumeTrue(s != null)
        S3Store(s!!).use { assertEquals(true, problem { it.check() } in setOf(RemoteProblem.NOT_FOUND, RemoteProblem.FORBIDDEN)) }
    }
}

/** MinIO, che conosce If-Match e If-None-Match. */
class S3MinioTest : S3Contract(19001) {
    /** Il bucket nel nome del server invece che nel percorso. */
    @Test fun bucketInTheHostName() {
        val a = CloudServers.s3(19001)!!
        assumeTrue("*.localhost non si risolve qui", runCatching { java.net.InetAddress.getByName("casadoc.s3.localhost") }.isSuccess)
        S3Store(RemoteAccount(a.id, a.kind, a.name, a.fields + (RemoteField.ADDRESS to "http://casadoc.s3.localhost:19001"))).use { s ->
            assertEquals(folder.name, s.entry(folder.id).name)
            assertEquals("ciao", s.read(s.write(folder.id, "è + %.txt", 4, "ciao".byteInputStream()).id).use { String(it.readBytes()) })
        }
    }
}

/** Garage: ignora le condizioni sulla scrittura, vuole una sua regione e dice in altro modo le credenziali sbagliate. */
class S3GarageTest : S3Contract(19002) {
    override fun almostFull() = CloudServers.s3(19002, bucket = "small")?.let(::S3Store)
}
