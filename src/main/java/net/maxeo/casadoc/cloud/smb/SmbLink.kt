package net.maxeo.casadoc.cloud.smb

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.socket.ProxySocketFactory
import com.hierynomus.smbj.session.SMB2GuestSigningRequiredException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.auth.NtlmAuthenticator
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.share.DiskShare
import net.maxeo.casadoc.cloud.CONNECT_TIMEOUT_MS
import net.maxeo.casadoc.cloud.HostAddress
import net.maxeo.casadoc.cloud.RemoteAccount
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteField
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.abortable
import net.maxeo.casadoc.cloud.field
import net.maxeo.casadoc.cloud.tidy
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Il collegamento a una cartella condivisa: uno solo per tutti i thread, rifatto quando cade. SMB 1 la libreria non lo parla. */
internal class SmbLink(private val account: RemoteAccount) {
    class Open(val connection: Connection, val share: DiskShare, private val socket: Socket) {
        val alive get() = connection.isConnected && share.isConnected

        /** Chiudere il socket sblocca chiunque ci stia scrivendo o leggendo. */
        fun cut() = socket.close()
    }

    private val sockets = object : ProxySocketFactory(CONNECT_TIMEOUT_MS) {
        @Volatile var last: Socket? = null

        // da creare qui e non collegato, per poterlo chiudere mentre si collega
        override fun createSocket(address: String, port: Int): Socket = Socket().also {
            last = it
            it.tcpNoDelay = true
            it.keepAlive = true
            it.connect(java.net.InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
        }
    }

    // la cache delle cartelle di smbj terrebbe aperti gli elenchi e potrebbe mostrarne di vecchi
    private val client by lazy {
        SMBClient(
            SmbConfig.builder().withSocketFactory(sockets).withTimeout(30, TimeUnit.SECONDS).withEncryptData(true).withDirectoryLeasingEnabled(false)
                // la firma prova che dall'altra parte c'è chi conosce la password; un ospite non ha con che cosa firmare
                .withSigningRequired(account.field(RemoteField.USER).isNotEmpty())
                // solo utente e password: Kerberos vuole classi che Android non ha
                .withAuthenticators(NtlmAuthenticator.Factory()).build(),
        )
    }
    private val lock = ReentrantLock()
    private var open: Open? = null
    private var closed = false

    fun get(): Open {
        lock.lockInterruptibly()
        try {
            if (closed) throw RemoteException(RemoteProblem.OFFLINE, "chiuso")
            open?.let { if (it.alive) return it else drop(it) }
            return connect().also { open = it }
        } finally {
            lock.unlock()
        }
    }

    /** Dopo un guaio di rete: la prossima operazione si ricollega. */
    fun drop(o: Open) {
        tidy(o::cut)
        tidy { o.connection.close(true) }
    }

    private fun connect(): Open {
        val user = account.field(RemoteField.USER)
        if (user.isNotEmpty()) {
            // si può scrivere anche «DOMINIO\utente»
            val domain = account.field(RemoteField.DOMAIN).ifEmpty { user.substringBefore('\\', "") }
            val who = AuthenticationContext(user.substringAfter('\\'), account.fields[RemoteField.PASSWORD].orEmpty().toCharArray(), domain.ifEmpty { null })
            return try {
                connect(who)
            } catch (e: SMB2GuestSigningRequiredException) {
                throw RemoteException(RemoteProblem.AUTH, "il server fa entrare solo come ospite", e)
            }
        }
        return try {
            connect(AuthenticationContext.guest())
        } catch (e: SMB2GuestSigningRequiredException) {
            // chi vuole i messaggi firmati vuole una password: un ospite non ha con che cosa firmare
            throw RemoteException(RemoteProblem.AUTH, "il server non ammette ospiti", e)
        }
    }

    private fun connect(who: AuthenticationContext): Open {
        val address = HostAddress(account.field(RemoteField.ADDRESS), account.field(RemoteField.PORT))
        var connection: Connection? = null
        try {
            return abortable({ sockets.last?.close() }) {
                val c = client.connect(address.host, address.port ?: SMBClient.DEFAULT_PORT).also { connection = it }
                val session = c.authenticate(who)
                val share = session.connectShare(account.field(RemoteField.SHARE).trim('/', '\\').split('/', '\\')[0])
                Open(c, share as? DiskShare ?: throw RemoteException(RemoteProblem.UNSUPPORTED, "non è una cartella condivisa"), sockets.last!!)
            }
        } catch (e: Exception) {
            tidy { sockets.last?.close() }
            tidy { connection?.close(true) }
            throw if (e is SMBApiException && e.status == NtStatus.STATUS_BAD_NETWORK_NAME) RemoteException(RemoteProblem.NOT_FOUND, "cartella condivisa che non c'è", e) else e
        }
    }

    fun close() {
        // chi si sta collegando finisce o scade da sé
        if (!lock.tryLock()) sockets.last?.close().also { lock.lock() }
        try {
            closed = true
            open?.let { o -> tidy { if (o.alive) abortable(o::cut) { o.connection.close() } } ; drop(o) }
            open = null
            tidy { client.close() }
        } finally {
            lock.unlock()
        }
    }
}
