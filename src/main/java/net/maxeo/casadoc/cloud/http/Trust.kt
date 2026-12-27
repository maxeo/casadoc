package net.maxeo.casadoc.cloud.http

import net.maxeo.casadoc.cloud.UntrustedException
import net.maxeo.casadoc.cloud.sha256
import okhttp3.internal.tls.OkHostnameVerifier
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager

/**
 * I certificati del sistema, più uno solo: quello con l'impronta [trusted], accettato dall'utente (fatto in casa, scaduto o con un altro nome).
 * Gli altri non validi lanciano [UntrustedException] con la loro impronta.
 *
 * È «Extended» perché con le regole per dominio di network_security_config.xml Android controlla un certificato solo se sa di quale server è,
 * cioè nelle versioni con il collegamento: quella senza rifiuta sempre.
 */
internal class Trust(private val trusted: String?) : X509ExtendedTrustManager(), HostnameVerifier {
    private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
        init(null as KeyStore?)
        trustManagers.firstNotNullOf { it as? X509ExtendedTrustManager }
    }

    val sockets: SSLSocketFactory = SSLContext.getInstance("TLS").run {
        init(null, arrayOf(this@Trust), null)
        socketFactory
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain) { system.checkServerTrusted(chain, authType) }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) =
        check(chain) { system.checkServerTrusted(chain, authType, socket) }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) =
        check(chain) { system.checkServerTrusted(chain, authType, engine) }

    private inline fun check(chain: Array<X509Certificate>, bySystem: () -> Unit) {
        try {
            bySystem()
        } catch (e: CertificateException) {
            val print = fingerprint(chain[0])
            if (print != trusted) throw UntrustedException(print, "certificato non valido", e)
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit = throw CertificateException("solo server")

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) = checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) = checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    override fun verify(host: String, session: SSLSession): Boolean {
        if (OkHostnameVerifier.verify(host, session)) return true
        val print = fingerprint(session.peerCertificates[0] as X509Certificate)
        // qui si può lanciare solo un'eccezione non controllata: RemoteHttp la riconosce dalla causa
        if (print != trusted) throw IllegalStateException(UntrustedException(print, "certificato di un altro nome"))
        return true
    }

    companion object {
        /** Come la mostrano i browser: SHA-256 a coppie, coi due punti. */
        fun fingerprint(c: X509Certificate) = sha256(c.encoded).joinToString(":") { "%02X".format(it) }
    }
}
