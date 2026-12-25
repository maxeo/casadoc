package net.maxeo.casadoc.cloud.sftp

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import net.maxeo.casadoc.cloud.CONNECT_TIMEOUT_MS
import net.maxeo.casadoc.cloud.HostAddress
import net.maxeo.casadoc.cloud.READ_TIMEOUT_MS
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.UntrustedException
import net.maxeo.casadoc.cloud.abortable
import net.maxeo.casadoc.cloud.field
import net.maxeo.casadoc.cloud.sha256
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Una sessione SSH coi suoi canali SFTP. Un canale fa una cosa per volta: ogni operazione ne prende uno e poi lo ridà. */
internal class SftpLinks(private val account: RemoteAccount) {
    private val idle = ArrayDeque<ChannelSftp>()
    private val lock = ReentrantLock()
    private var session: Session? = null
    private var closed = false

    /** I server di solito ammettono 10 canali per sessione, e contano ancora per un poco quelli appena chiusi. */
    private val places = Semaphore(5)

    fun take(): ChannelSftp {
        if (!places.tryAcquire(READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)) throw RemoteException(RemoteProblem.BUSY, "troppe operazioni insieme")
        try {
            while (true) {
                val c = synchronized(idle) { idle.removeLastOrNull() } ?: break
                if (c.isConnected && c.session.isConnected) return c
            }
            val s = session()
            val c = s.openChannel("sftp") as ChannelSftp
            abortable(c::disconnect) { c.connect(CONNECT_TIMEOUT_MS) }
            return c
        } catch (e: Exception) {
            places.release()
            throw e
        }
    }

    /** [good]: il canale è rimasto a posto e può servire ancora. */
    fun give(c: ChannelSftp, good: Boolean) {
        places.release()
        val keep = good && c.isConnected && synchronized(idle) { (!closed).also { if (it) idle.addLast(c) } }
        if (!keep) c.disconnect()
    }

    private fun session(): Session {
        lock.lockInterruptibly()
        try {
            if (closed) throw RemoteException(RemoteProblem.OFFLINE, "chiuso")
            session?.let { if (it.isConnected) return it else it.disconnect() }
            return connect().also { session = it }
        } finally {
            lock.unlock()
        }
    }

    private fun connect(): Session {
        val address = HostAddress(account.field(RemoteField.ADDRESS), account.field(RemoteField.PORT))
        val password = account.fields[RemoteField.PASSWORD].orEmpty()
        val jsch = JSch()
        CLASSES.forEach { (what, name) -> JSch.setConfig(what, "com.jcraft.jsch.bc.$name") }
        identity(jsch)
        val keys = Known(account.trusted)
        jsch.hostKeyRepository = keys
        val s = jsch.getSession(account.field(RemoteField.USER), address.host, address.port ?: 22)
        CONFIG.forEach(s::setConfig)
        if (password.isNotEmpty()) s.setPassword(password)
        s.setDaemonThread(true)
        // un server sparito si scopre entro un minuto, anche mentre non si fa niente
        s.serverAliveInterval = READ_TIMEOUT_MS / 4
        s.serverAliveCountMax = 3
        try {
            abortable(s::disconnect) { s.connect(CONNECT_TIMEOUT_MS) }
        } catch (e: JSchException) {
            s.disconnect()
            keys.refused?.let { throw UntrustedException(it, "chiave del server sconosciuta", e) }
            val text = e.message.orEmpty().lowercase()
            throw if ("auth" in text || "too many" in text) RemoteException(RemoteProblem.AUTH, "accesso rifiutato", e)
            else if ("algorithm negotiation" in text) RemoteException(RemoteProblem.UNSUPPORTED, "nessun algoritmo in comune", e)
            // JSch non dice di che tipo è: quasi sempre è la rete
            else RemoteException(RemoteProblem.OFFLINE, "collegamento non riuscito", e)
        }
        return s
    }

    private fun identity(jsch: JSch) {
        val key = account.fields[RemoteField.PRIVATE_KEY]?.takeIf { it.isNotBlank() } ?: return
        val phrase = account.fields[RemoteField.PASSPHRASE].orEmpty().toByteArray()
        // incollata può aver perso l'ultimo a capo o averne presi di Windows
        val bytes = (key.trim().replace("\r\n", "\n") + "\n").toByteArray()
        try {
            val pair = KeyPair.load(jsch, bytes, null)
            if (pair.isEncrypted && !pair.decrypt(phrase)) throw RemoteException(RemoteProblem.AUTH, "frase della chiave sbagliata")
            jsch.addIdentity("casadoc", bytes, null, phrase)
        } catch (e: JSchException) {
            throw RemoteException(RemoteProblem.AUTH, "chiave non leggibile", e)
        }
    }

    fun close() {
        synchronized(idle) {
            closed = true
            idle.forEach { it.disconnect() }
            idle.clear()
        }
        // se qualcuno si sta collegando si accorgerà da sé di «closed»
        if (lock.tryLock()) try { session?.disconnect() } finally { lock.unlock() }
    }

    /** Conosce una chiave sola, quella accettata dall'utente. */
    private class Known(private val trusted: String?) : HostKeyRepository {
        var refused: String? = null

        override fun check(host: String, key: ByteArray): Int {
            // come la scrive ssh: così si può confrontare con quella che dice il server
            val print = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(sha256(key))
            if (print == trusted) return HostKeyRepository.OK
            refused = print
            return HostKeyRepository.NOT_INCLUDED
        }

        override fun add(hostkey: HostKey, ui: UserInfo?) = Unit
        override fun remove(host: String?, type: String?) = Unit
        override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
        override fun getKnownHostsRepositoryID() = "casadoc"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }

    companion object {
        /**
         * Gli algoritmi sono scritti qui: restano gli stessi cambiando la libreria (se no il server mostrerebbe un'altra chiave, e un'altra
         * impronta) e in proguard-rules.pro si tengono solo le classi che servono.
         */
        val CONFIG = mapOf(
            "StrictHostKeyChecking" to "yes",
            "PreferredAuthentications" to "publickey,password,keyboard-interactive",
            "kex" to "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group-exchange-sha256,diffie-hellman-group16-sha512,diffie-hellman-group14-sha256",
            "server_host_key" to "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256",
            "PubkeyAcceptedAlgorithms" to "ssh-ed25519,ecdsa-sha2-nistp256,ecdsa-sha2-nistp384,ecdsa-sha2-nistp521,rsa-sha2-512,rsa-sha2-256",
            "cipher.s2c" to CIPHERS, "cipher.c2s" to CIPHERS, "CheckCiphers" to "", "CheckKexes" to "", "CheckSignatures" to "",
            "mac.s2c" to MACS, "mac.c2s" to MACS,
            "compression.s2c" to "none", "compression.c2s" to "none",
        )

        /** Curva 25519 da Bouncy Castle: quella di Java JSch la usa dalla 11, e Android non ce l'ha. Così sul PC si prova lo stesso codice. */
        private val CLASSES = mapOf("xdh" to "XDH", "ssh-ed25519" to "SignatureEd25519", "keypairgen.eddsa" to "KeyPairGenEdDSA")
        private const val CIPHERS = "aes128-gcm@openssh.com,aes256-gcm@openssh.com,aes128-ctr,aes192-ctr,aes256-ctr"
        private const val MACS = "hmac-sha2-256-etm@openssh.com,hmac-sha2-512-etm@openssh.com,hmac-sha2-256,hmac-sha2-512,hmac-sha1"
    }
}
