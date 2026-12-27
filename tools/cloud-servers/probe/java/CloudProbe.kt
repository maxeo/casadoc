package net.maxeo.casadoc.cloud

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.util.Log
import net.maxeo.casadoc.cloud.RemoteField.*
import net.maxeo.casadoc.cloud.http.RemoteHttp
import net.maxeo.casadoc.cloud.s3.S3Store
import net.maxeo.casadoc.cloud.sftp.SftpStore
import net.maxeo.casadoc.cloud.smb.SmbStore
import net.maxeo.casadoc.cloud.webdav.WebDavStore
import okhttp3.Request
import kotlin.concurrent.thread

/** Un giro completo per ogni servizio dall'emulatore, dove il PC è 10.0.2.2, o quello detto con «host». L'esito è nei registri, col segno CloudProbe. */
class CloudProbe : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun key(name: String) = String(Base64.decode(intent.getStringExtra(name).orEmpty(), Base64.DEFAULT))
        val host = intent.getStringExtra("host") ?: "10.0.2.2"
        val password = PASSWORD to "segreta è 1"
        val phrase = PASSPHRASE to "frase è 1"
        val s3 = arrayOf(BUCKET to "casadoc", ACCESS_KEY to "GK000000000000000000000001", SECRET_KEY to "0".repeat(63) + "2")
        fun dav(address: String) = { t: String? -> WebDavStore(account(RemoteKind.WEBDAV, t, ADDRESS to address, USER to "tester", password)) }
        fun sftp(vararg f: Pair<RemoteField, String>) = { t: String? -> SftpStore(account(RemoteKind.SFTP, t, ADDRESS to "$host:19006", USER to "tester", *f)) }
        fun smb(vararg f: Pair<RemoteField, String>) = { t: String? -> SmbStore(account(RemoteKind.SMB, t, ADDRESS to "$host:19007", *f)) }
        val stores = listOf<Pair<String, (String?) -> RemoteStore>>(
            "s3-minio" to { S3Store(account(RemoteKind.S3, it, ADDRESS to "http://$host:19001", *s3)) },
            "s3-garage" to { S3Store(account(RemoteKind.S3, it, ADDRESS to "http://$host:19002", *s3)) },
            "webdav-nextcloud" to dav("http://$host:19003"),
            "webdav-basic" to dav("http://$host:19004/basic"),
            "webdav-digest" to dav("http://$host:19004/digest"),
            "webdav-https" to dav("https://$host:19005/basic"),
            "sftp-password" to sftp(password),
            "sftp-ed25519" to sftp(PRIVATE_KEY to key("ed25519"), phrase),
            "sftp-rsa" to sftp(PRIVATE_KEY to key("rsa"), phrase),
            "smb-signed" to smb(SHARE to "private", USER to "tester", password),
            "smb-sealed" to smb(SHARE to "sealed", USER to "tester", password),
            "smb-guest" to { SmbStore(account(RemoteKind.SMB, it, ADDRESS to "$host:19008", SHARE to "public")) },
        )
        thread {
            var good = 0
            // Android controlla i certificati a modo suo: uno regolare passa senza domande, gli altri no
            for ((address, regular) in listOf("https://example.com/" to true, "https://$host:19005/" to false)) try {
                val asked = try {
                    RemoteHttp(null).use { it.open(Request.Builder().url(address).build()).second.close() }
                    false
                } catch (e: RemoteException) {
                    if (e.problem != RemoteProblem.CERTIFICATE) throw e
                    true
                }
                check(asked != regular) { "domanda sul certificato: $asked" }
                good++
                Log.i(TAG, "OK $address")
            } catch (e: Throwable) {
                Log.e(TAG, "KO $address", e)
            }
            for ((name, make) in stores) try {
                tour(make)
                good++
                Log.i(TAG, "OK $name")
            } catch (e: Throwable) {
                Log.e(TAG, "KO $name", e)
            }
            Log.i(TAG, "END $good/${stores.size + 2}")
        }
    }

    private fun account(kind: RemoteKind, trusted: String?, vararg fields: Pair<RemoteField, String>) = RemoteAccount("p", kind, "p", mapOf(*fields), trusted)

    private fun tour(make: (String?) -> RemoteStore) {
        // l'impronta si accetta come farebbe l'utente
        val print = try {
            make(null).use { it.check() }
            null
        } catch (e: RemoteException) {
            if (e.problem != RemoteProblem.CERTIFICATE) throw e
            e.fingerprint!!
        }
        make(print).use { s ->
            val folder = s.createFolder(s.root, "telefono è ${System.nanoTime()}")
            try {
                for (size in listOf(0, 5, 12_000_000)) {
                    val bytes = ByteArray(size) { (it * 31 + (it shr 8)).toByte() }
                    val e = s.write(folder.id, "a + b $size.bin", size.toLong(), bytes.inputStream())
                    check(s.read(e.id).use { it.readBytes() }.contentEquals(bytes)) { "contenuto $size" }
                    if (size > 0) check(s.read(e.id, size - 3L).use { it.readBytes() }.contentEquals(bytes.copyOfRange(size - 3, size))) { "da metà $size" }
                    val again = s.write(folder.id, e.name, 3, "tre".byteInputStream(), e)
                    check(again.size == 3L) { "sostituito" }
                }
                check(s.list(folder.id).entries.size == 3) { "elenco" }
                val moved = s.rename(folder, folder.name + " bis")
                check(s.list(moved.id).entries.size == 3) { "elenco spostato" }
                s.delete(moved)
                check(s.list(s.root).entries.none { it.name == moved.name }) { "cancellata" }
                s.space()
            } catch (e: Throwable) {
                runCatching { s.delete(folder) }
                throw e
            }
        }
    }

    private companion object {
        const val TAG = "CloudProbe"
    }
}
