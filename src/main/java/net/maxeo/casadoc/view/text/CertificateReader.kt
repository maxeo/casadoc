package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.readBytes
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.text.HtmlSource.Companion.facts
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date

/** Certificati e chiavi, in PEM o in binario (DER): quello che dice un certificato si legge, una chiave privata resta coperta. */
internal object CertificateReader {
    private const val MAX_BYTES = 5_000_000
    private const val MAX_BLOCKS = 500

    /** Null se il testo non ha blocchi PEM: allora è un testo qualunque. */
    fun open(file: TextFile): PageSource? {
        if (file.size > MAX_BYTES) return null
        val text = file.whole()
        val out = StringBuilder()
        var at = 0
        var blocks = 0
        while (blocks < MAX_BLOCKS) {
            val from = text.indexOf(BEGIN, at)
            val nameEnd = if (from < 0) -1 else text.indexOf("-----", from + BEGIN.length)
            if (nameEnd < 0 || nameEnd - from > 100) break
            val name = text.substring(from + BEGIN.length, nameEnd)
            val mark = "-----END $name-----"
            val end = text.indexOf(mark, nameEnd).let { if (it < 0) text.length else it + mark.length }
            text.substring(at, from).trim().let { if (it.isNotEmpty()) out.append(plain(it)) }
            out.append(block(name, text.substring(from, end)))
            at = end
            blocks++
        }
        if (blocks == 0) return null
        text.substring(at).trim().let { if (it.isNotEmpty()) out.append(plain(it)) }
        return HtmlSource(1) { out.toString() }
    }

    /** Un certificato in binario; null se non lo è. */
    fun binary(file: File): PageSource? = binary(file.content())

    fun binary(file: Content): PageSource? =
        if (file.size !in 1..MAX_BYTES || file.stream().use { it.read() } != 0x30) null else certificate(file.readBytes())?.let { html -> HtmlSource(1) { html } }

    private fun block(name: String, pem: String): String = when {
        name.endsWith("PRIVATE KEY") || name.contains("PRIVATE KEY BLOCK") ->
            "<section class=\"secret\"><h2>${tr(R.string.text_secret_key)}</h2><p>${tr(R.string.text_secret_key_warning)}</p><details><summary>${tr(R.string.text_show_key)}</summary>${plain(pem)}</details></section>"
        name == "CERTIFICATE" || name == "TRUSTED CERTIFICATE" || name == "X509 CERTIFICATE" ->
            certificate(pem.replace(name, "CERTIFICATE").toByteArray()) ?: "<section><h2>${tr(R.string.text_certificate_unreadable)}</h2>${plain(pem)}</section>"
        else -> "<section><h2>${Html.text(NAMES[name]?.let { tr(it) } ?: name)}</h2>${plain(pem)}</section>"
    }

    private fun plain(s: String) = CodeLines(0).also { it.put(s, 0, s.length, null) }.html()

    private fun certificate(bytes: ByteArray): String? {
        val c = try {
            CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as? X509Certificate ?: return null
        } catch (e: CertificateException) {
            return null
        }
        val subject = c.subjectX500Principal.name
        val now = Date()
        val state = when {
            now.after(c.notAfter) -> "<p class=\"bad\">${tr(R.string.text_certificate_expired)}</p>"
            now.before(c.notBefore) -> "<p class=\"bad\">${tr(R.string.text_certificate_not_yet_valid)}</p>"
            else -> "<p class=\"good\">${tr(R.string.text_certificate_valid)}</p>"
        }
        val key = c.publicKey
        val bits = when (key) {
            is RSAPublicKey -> key.modulus.bitLength()
            is ECPublicKey -> key.params.order.bitLength()
            else -> null
        }
        val names = try {
            c.subjectAlternativeNames?.mapNotNull { it.getOrNull(1) as? String }?.take(200)?.joinToString("\n")
        } catch (e: CertificateException) {
            null
        }
        return "<section><h2>${Html.text(COMMON_NAME.find(subject)?.groupValues?.get(1) ?: tr(R.string.text_certificate))}</h2>$state" + facts(
            tr(R.string.text_certificate_subject) to people(subject),
            tr(R.string.text_certificate_issuer) to if (c.issuerX500Principal == c.subjectX500Principal) tr(R.string.text_certificate_self_signed) else people(c.issuerX500Principal.name),
            tr(R.string.text_certificate_from) to moment(c.notBefore),
            tr(R.string.text_certificate_until) to moment(c.notAfter),
            tr(R.string.text_certificate_names) to names,
            tr(R.string.text_certificate_key) to if (bits == null) key.algorithm else tr(R.string.text_certificate_key_bits, key.algorithm, bits),
            tr(R.string.text_certificate_signature) to c.sigAlgName,
            tr(R.string.common_serial_number) to c.serialNumber.toString(16).chunked(2).joinToString(" "),
            tr(R.string.text_certificate_fingerprint, "SHA-256") to print(c, "SHA-256"),
            tr(R.string.text_certificate_fingerprint, "SHA-1") to print(c, "SHA-1"),
        ) + "</section>"
    }

    private fun moment(d: Date) = Formats.longMoment(LocalDateTime.ofInstant(d.toInstant(), ZoneId.systemDefault()))

    // «CN=Nome\, Cognome,O=Ente»: una voce per riga
    private fun people(name: String) = name.split(Regex("(?<!\\\\),")).joinToString("\n") { it.replace("\\", "") }

    private fun print(c: X509Certificate, algorithm: String) = MessageDigest.getInstance(algorithm).digest(c.encoded).joinToString(" ") { "%02X".format(it) }

    private const val BEGIN = "-----BEGIN "
    private val COMMON_NAME = Regex("(?:^|,)CN=((?:\\\\.|[^,\\\\]){1,200})")
    private val NAMES = mapOf("PUBLIC KEY" to R.string.text_public_key, "RSA PUBLIC KEY" to R.string.text_public_key, "PGP PUBLIC KEY BLOCK" to R.string.text_pgp_public_key, "CERTIFICATE REQUEST" to R.string.text_certificate_request,
        "NEW CERTIFICATE REQUEST" to R.string.text_certificate_request, "X509 CRL" to R.string.text_certificates_revoked, "PGP MESSAGE" to R.string.text_pgp_message, "PGP SIGNATURE" to R.string.text_pgp_signature, "PKCS7" to R.string.text_pkcs7_container, "DH PARAMETERS" to R.string.text_dh_parameters)
}
