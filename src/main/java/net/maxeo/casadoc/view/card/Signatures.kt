package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Com'è andato il controllo di una firma. */
internal enum class Verdict { GOOD, CHANGED, BAD, UNKNOWN }

/** Chi compare in un certificato: i nomi dei suoi campi sono quelli della norma X.520. */
internal class Subject(private val fields: Map<String, String>) {
    val name: String get() = listOfNotNull(fields["2.5.4.42"], fields["2.5.4.4"]).takeIf { it.size == 2 }?.joinToString(" ") ?: fields["2.5.4.3"] ?: organization
    val organization: String get() = fields["2.5.4.10"].orEmpty()

    /** Il codice fiscale sta nel numero di serie («TINIT-…», «IT:…») o, nei certificati vecchi, dentro il nome comune. */
    val taxCode: String? get() = listOfNotNull(fields["2.5.4.5"], fields["2.5.4.3"]).firstNotNullOfOrNull { TAX_CODE.find(it.uppercase())?.value }
        ?: fields["2.5.4.5"]?.let { PREFIX.find(it)?.groupValues?.get(1) }

    /** La partita IVA dell'ente («VATIT-…»). */
    val company: String? get() = fields["2.5.4.97"]?.let { PREFIX.find(it)?.groupValues?.get(1) }

    private companion object {
        val TAX_CODE = Regex("""\b[A-Z]{6}[0-9LMNPQRSTUV]{2}[A-Z][0-9LMNPQRSTUV]{2}[A-Z][0-9LMNPQRSTUV]{3}[A-Z]\b""")
        val PREFIX = Regex("""^(?:(?:TIN|VAT)?IT[-:])(.+)$""", RegexOption.IGNORE_CASE)
    }
}

internal class Signer(
    val verdict: Verdict,
    val subject: Subject?,
    val issuer: Subject?,
    val from: Instant?,
    val to: Instant?,
    /** La data che ha scritto chi ha firmato. */
    val signed: Instant?,
    /** La data di una marca temporale messa da un ente. */
    val stamped: Instant?,
    val method: String,
)

/** Una busta CMS (PKCS#7) con le sue firme. */
internal class Envelope(private val bytes: SourceBytes) {
    private val body: Asn1
    private val pieces: List<LongRange>
    private val certificates: List<X509Certificate>

    init {
        val root = Asn1.read(bytes)
        if (root.tag != 0x30 || root.children.firstOrNull()?.tag != 6) throw UnreadableException(tr(R.string.card_not_a_signature))
        when (root.child(0).oid()) {
            SIGNED -> {}
            ENVELOPED -> throw UnreadableException(tr(R.string.card_encrypted))
            else -> throw UnreadableException(tr(R.string.card_no_signature_inside))
        }
        body = root.child(1).child(0)
        // dopo la versione e gli algoritmi: il tipo del contenuto e, se non è a parte, il contenuto
        pieces = body.child(2).tagged(0xa0)?.child(0)?.pieces() ?: emptyList()
        val factory = CertificateFactory.getInstance("X.509")
        certificates = body.tagged(0xa0)?.children.orEmpty().take(50).filter { it.tag == 0x30 }.mapNotNull {
            try {
                factory.generateCertificate(it.encoded().inputStream()) as? X509Certificate
            } catch (e: GeneralSecurityException) {
                null
            }
        }
    }

    /** Falso se la firma sta in un file e il documento in un altro. */
    val hasContent get() = pieces.isNotEmpty()

    val inPieces get() = pieces.size > 1

    val size get() = pieces.sumOf { it.last - it.first + 1 }

    fun head(max: Int): ByteArray {
        var out = ByteArray(0)
        for (p in pieces) if (out.size < max) out += bytes.read(p.first, minOf(p.last + 1, p.first + max - out.size)) else break
        return out
    }

    fun extract(target: File) = target.outputStream().buffered().use(::extract)

    fun extract(out: OutputStream) {
        for (p in pieces) bytes.copy(p.first, p.last + 1) { b, n -> out.write(b, 0, n) }
    }

    /** Il contenuto di seguito, anche se nella busta è a pezzi; chiudendolo si chiude il file. */
    fun stream(): InputStream = object : InputStream() {
        private var piece = 0
        private var done = 0L

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val p = pieces.getOrNull(piece) ?: return -1
            val from = p.first + done
            val part = bytes.read(from, minOf(p.last + 1, from + minOf(len, 64 shl 10)))
            part.copyInto(b, off)
            done += part.size
            if (from + part.size > p.last) {
                piece++
                done = 0
            }
            return part.size
        }

        override fun close() = bytes.close()
    }

    fun signers(): List<Signer> {
        val infos = body.children.lastOrNull()?.takeIf { it.tag == 0x31 }?.children.orEmpty().take(MAX_SIGNERS)
        // l'impronta del documento si calcola una volta per algoritmo, anche con tante firme
        val digests = HashMap<String, ByteArray?>()
        return infos.map { signer(it, digests) }
    }

    private fun signer(info: Asn1, digests: HashMap<String, ByteArray?>): Signer {
        val certificate = certificate(info.child(1))
        val hash = HASHES[info.child(2).child(0).oid()]
        val attributes = info.children.drop(3).firstOrNull { it.tag == 0xa0 }
        val rest = info.children.drop(if (attributes == null) 3 else 4)
        val algorithm = rest.getOrNull(0) ?: throw Asn1.broken()
        val signature = rest.getOrNull(1)?.takeIf { it.tag and 0x1f == 4 } ?: throw Asn1.broken()
        val method = method(algorithm, hash)
        val verdict = try {
            if (certificate == null || hash == null || method == null || !hasContent || attributes?.indefinite == true) Verdict.UNKNOWN
            else check(certificate.publicKey, hash, method, attributes, joined(signature), digests)
        } catch (e: GeneralSecurityException) {
            Verdict.UNKNOWN
        }
        val stamp = rest.firstOrNull { it.tag == 0xa1 }?.let { attribute(it, TIMESTAMP) }?.let(::stampTime)
        return Signer(verdict, certificate?.subjectX500Principal?.encoded?.let(::subject), certificate?.issuerX500Principal?.encoded?.let(::subject),
            certificate?.notBefore?.toInstant(), certificate?.notAfter?.toInstant(), attributes?.let { attribute(it, SIGNING_TIME) }?.let(::time), stamp, method.orEmpty())
    }

    private fun joined(x: Asn1): ByteArray = ByteArrayOutputStream().also { out -> for (p in x.pieces()) out.write(bytes.read(p.first, p.last + 1)) }.toByteArray()

    private fun check(key: PublicKey, hash: String, method: String, attributes: Asn1?, signature: ByteArray, digests: HashMap<String, ByteArray?>): Verdict {
        val verifier = verifier(method)
        verifier.initVerify(key)
        if (attributes == null) for (p in pieces) bytes.copy(p.first, p.last + 1) { b, n -> verifier.update(b, 0, n) } else {
            val expected = attribute(attributes, MESSAGE_DIGEST)?.content() ?: return Verdict.BAD
            val actual = digests.getOrPut(hash) { MessageDigest.getInstance(hash).also { d -> for (p in pieces) bytes.copy(p.first, p.last + 1) { b, n -> d.update(b, 0, n) } }.digest() }
            if (!MessageDigest.isEqual(expected, actual)) return Verdict.CHANGED
            // gli attributi si firmano scritti come un insieme, non col segno del campo facoltativo
            verifier.update(attributes.encoded().also { it[0] = 0x31 })
        }
        return if (verifier.verify(signature)) Verdict.GOOD else Verdict.BAD
    }

    private fun verifier(method: String): Signature {
        if (!method.endsWith("/PSS")) return Signature.getInstance(method)
        val hash = "SHA-" + method.removePrefix("SHA").substringBefore("with")
        // Android e Java chiamano questo algoritmo in due modi
        val s = try {
            Signature.getInstance(method)
        } catch (e: GeneralSecurityException) {
            Signature.getInstance("RSASSA-PSS")
        }
        s.setParameter(PSSParameterSpec(hash, "MGF1", MGF1ParameterSpec(hash), MessageDigest.getInstance(hash).digestLength, 1))
        return s
    }

    private fun method(algorithm: Asn1, hash: String?): String? {
        val short = hash?.replace("-", "")
        return when (val oid = algorithm.child(0).oid()) {
            "1.2.840.113549.1.1.1" -> short?.let { "${it}withRSA" }
            "1.2.840.113549.1.1.10" -> short?.let { "${it}withRSA/PSS" }
            "1.2.840.10045.2.1" -> short?.let { "${it}withECDSA" }
            else -> METHODS[oid]
        }
    }

    // chi ha firmato si riconosce da ente e numero di serie, o dall'identificativo della chiave
    private fun certificate(id: Asn1): X509Certificate? = if (id.tag == 0x30) {
        val issuer = id.child(0).encoded()
        val serial = BigInteger(id.child(1).content())
        certificates.firstOrNull { it.serialNumber == serial && it.issuerX500Principal.encoded.contentEquals(issuer) } ?: certificates.singleOrNull { it.serialNumber == serial }
    } else id.content().let { key -> certificates.firstOrNull { c -> c.getExtensionValue("2.5.29.14")?.let { it.size > 4 && it.copyOfRange(4, it.size).contentEquals(key) } == true } }

    private fun attribute(attributes: Asn1, oid: String): Asn1? = attributes.children.firstOrNull { it.tag == 0x30 && it.child(0).oid() == oid }?.child(1)?.children?.firstOrNull()

    private fun time(x: Asn1): Instant? {
        val digits = String(x.content(), Charsets.ISO_8859_1)
        val m = TIME.matchEntire(if (x.tag == 0x17) (if (digits.take(2) >= "50") "19" else "20") + digits else digits) ?: return null
        val (year, month, day, hour, minute, second) = m.destructured
        return try {
            LocalDateTime.of(year.toInt(), month.toInt(), day.toInt(), hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt()).toInstant(ZoneOffset.UTC)
        } catch (e: DateTimeException) {
            null
        }
    }

    // dentro la marca c'è un'altra busta, il cui contenuto (TSTInfo) ha la data al quinto posto
    private fun stampTime(token: Asn1): Instant? = try {
        val info = token.child(1).child(0).child(2).tagged(0xa0)!!.child(0)
        Asn1.read(SourceBytes(joined(info))).children.firstOrNull { it.tag == 0x18 }?.let(::time)
    } catch (e: UnreadableException) {
        null
    }

    private fun subject(b: ByteArray): Subject = Subject(Asn1.read(SourceBytes(b)).children.flatMap { it.children }.reversed().associate { it.child(0).oid() to it.child(1).text().trim() })

    private companion object {
        const val MAX_SIGNERS = 50
        const val SIGNED = "1.2.840.113549.1.7.2"
        const val ENVELOPED = "1.2.840.113549.1.7.3"
        const val MESSAGE_DIGEST = "1.2.840.113549.1.9.4"
        const val SIGNING_TIME = "1.2.840.113549.1.9.5"
        const val TIMESTAMP = "1.2.840.113549.1.9.16.2.14"
        val HASHES = mapOf("1.2.840.113549.2.5" to "MD5", "1.3.14.3.2.26" to "SHA-1", "2.16.840.1.101.3.4.2.4" to "SHA-224", "2.16.840.1.101.3.4.2.1" to "SHA-256", "2.16.840.1.101.3.4.2.2" to "SHA-384", "2.16.840.1.101.3.4.2.3" to "SHA-512")
        val METHODS = mapOf("1.2.840.113549.1.1.4" to "MD5withRSA", "1.2.840.113549.1.1.5" to "SHA1withRSA", "1.2.840.113549.1.1.14" to "SHA224withRSA", "1.2.840.113549.1.1.11" to "SHA256withRSA", "1.2.840.113549.1.1.12" to "SHA384withRSA",
            "1.2.840.113549.1.1.13" to "SHA512withRSA", "1.2.840.10045.4.1" to "SHA1withECDSA", "1.2.840.10045.4.3.1" to "SHA224withECDSA", "1.2.840.10045.4.3.2" to "SHA256withECDSA", "1.2.840.10045.4.3.3" to "SHA384withECDSA", "1.2.840.10045.4.3.4" to "SHA512withECDSA")
        val TIME = Regex("""(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?(?:[.,]\d+)?Z""")
    }
}
