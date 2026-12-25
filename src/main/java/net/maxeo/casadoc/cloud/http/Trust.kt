package net.maxeo.casadoc.cloud.http

import net.maxeo.casadoc.cloud.UntrustedException
import net.maxeo.casadoc.cloud.sha256
import okhttp3.internal.tls.OkHostnameVerifier
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * I certificati del sistema, più uno solo: quello con l'impronta [trusted], accettato dall'utente (fatto in casa, scaduto o con un altro nome).
 * Gli altri non validi lanciano [UntrustedException] con la loro impronta.
 */
internal class Trust(private val trusted: String?) : X509TrustManager, HostnameVerifier {
    private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
        init(null as KeyStore?)
        trustManagers.firstNotNullOf { it as? X509TrustManager }
    }

    val sockets: SSLSocketFactory = SSLContext.getInstance("TLS").run {
        init(null, arrayOf(this@Trust), null)
        socketFactory
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        try {
            system.checkServerTrusted(chain, authType)
        } catch (e: CertificateException) {
            val print = fingerprint(chain[0])
            if (print != trusted) throw UntrustedException(print, "certificato non valido", e)
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("solo server")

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
