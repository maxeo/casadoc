package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.cloud.RemoteField.*
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** I server di prova di tools/cloud-servers/servers.sh. Le credenziali sono inventate e valgono solo lì. */
object CloudServers {
    const val PASSWORD = "segreta è 1"
    const val PHRASE = "frase è 1"
    const val KEY = "GK000000000000000000000001"
    const val SECRET = "0000000000000000000000000000000000000000000000000000000000000002"

    /** Il collegamento, o null se su quella porta non c'è nessuno. */
    fun account(port: Int, kind: RemoteKind, vararg fields: Pair<RemoteField, String>, trusted: String? = null) =
        if (on(port)) RemoteAccount("prova", kind, "Prova", mapOf(*fields), trusted) else null

    fun on(port: Int) = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 1000) }
        true
    } catch (e: java.io.IOException) {
        false
    }

    /** Quello che servers.sh ha scritto per questa copia; se i server li ha accesi un'altra copia il file non c'è, e la prova si salta. */
    fun key(name: String): String = File("build/cloud-servers/$name").let {
        assumeTrue("manca $it", it.isFile)
        it.readText()
    }

    fun s3(port: Int, bucket: String = "casadoc", secret: String = SECRET, folder: String = "") =
        account(port, RemoteKind.S3, ADDRESS to "http://127.0.0.1:$port", BUCKET to bucket, ACCESS_KEY to KEY, SECRET_KEY to secret, FOLDER to folder)

    fun webdav(address: String, port: Int, user: String = "tester", password: String = PASSWORD, trusted: String? = null) =
        account(port, RemoteKind.WEBDAV, ADDRESS to address, USER to user, RemoteField.PASSWORD to password, trusted = trusted)

    fun smb(share: String, password: String = PASSWORD) = account(19007, RemoteKind.SMB, ADDRESS to "127.0.0.1", PORT to "19007", SHARE to share, USER to "tester", RemoteField.PASSWORD to password)

    fun sftp(vararg fields: Pair<RemoteField, String>, trusted: String? = fingerprint) =
        account(19006, RemoteKind.SFTP, ADDRESS to "127.0.0.1", PORT to "19006", USER to "tester", *fields, trusted = trusted)

    /** L'impronta del server SSH, che cambia con ogni contenitore. */
    val fingerprint: String? by lazy {
        sftp(trusted = null)?.let { a ->
            try {
                net.maxeo.casadoc.cloud.sftp.SftpStore(a).use { it.check() }
                null
            } catch (e: RemoteException) {
                e.fingerprint
            }
        }
    }

    /** Lo stesso collegamento verso una porta dove non risponde nessuno. */
    fun off(a: RemoteAccount?) = a?.let {
        val address = it.fields.getValue(ADDRESS)
        it.copy(fields = if (PORT in it.fields) it.fields + (PORT to "1") else it.fields + (ADDRESS to address.replace(Regex(":\\d+"), ":1")))
    }
}
