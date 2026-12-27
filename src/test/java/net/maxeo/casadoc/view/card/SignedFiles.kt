package net.maxeo.casadoc.view.card

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature

/** Costruisce buste firmate e certificati inventati, per provare chi li legge. */
object SignedFiles {
    fun der(tag: Int, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }
        val length = if (body.size < 128) byteArrayOf(body.size.toByte()) else BigInteger.valueOf(body.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray().let { byteArrayOf((0x80 or it.size).toByte()) + it }
        return byteArrayOf(tag.toByte()) + length + body
    }

    fun oid(s: String): ByteArray {
        val n = s.split('.').map { it.toLong() }
        val out = ArrayList<Byte>()
        for (x in listOf(n[0] * 40 + n[1]) + n.drop(2)) {
            val seven = generateSequence(x) { it shr 7 }.takeWhile { it > 0 }.toList().ifEmpty { listOf(0L) }.reversed()
            seven.forEachIndexed { i, v -> out += ((v and 0x7f) or if (i < seven.size - 1) 0x80 else 0).toByte() }
        }
        return der(6, out.toByteArray())
    }

    private fun integer(n: Long) = der(2, BigInteger.valueOf(n).toByteArray())
    private val none = der(5)
    private val sha256 = der(0x30, oid("2.16.840.1.101.3.4.2.1"), none)

    private fun name(vararg fields: Pair<String, String>) = der(0x30, *fields.map { (k, v) -> der(0x31, der(0x30, oid(k), der(0x0c, v.toByteArray()))) }.toTypedArray())

    private val authority = name("2.5.4.6" to "IT", "2.5.4.10" to "Ente Finto spa", "2.5.4.3" to "Ente Finto Firma Qualificata")

    /** Un firmatario con chiave RSA o su curva ellittica. */
    class Person(given: String, family: String, taxCode: String, private val serial: Long, rsa: Boolean = true) {
        private val keys: KeyPair = KeyPairGenerator.getInstance(if (rsa) "RSA" else "EC").apply { initialize(if (rsa) 2048 else 256) }.generateKeyPair()
        private val signs = if (rsa) "SHA256withRSA" else "SHA256withECDSA"
        private val algorithm = if (rsa) der(0x30, oid("1.2.840.113549.1.1.11"), none) else der(0x30, oid("1.2.840.10045.4.3.2"))

        // il certificato lo firma lui stesso: chi legge non controlla l'ente
        val certificate: ByteArray = run {
            val body = der(0x30, der(0xa0, integer(2)), integer(serial), algorithm, authority, der(0x30, der(0x17, "250101000000Z".toByteArray()), der(0x17, "280101000000Z".toByteArray())),
                name("2.5.4.6" to "IT", "2.5.4.4" to family, "2.5.4.42" to given, "2.5.4.5" to "TINIT-$taxCode", "2.5.4.3" to "$given $family"), keys.public.encoded)
            der(0x30, body, algorithm, der(3, byteArrayOf(0) + sign(body)))
        }

        fun sign(b: ByteArray): ByteArray = Signature.getInstance(signs).run {
            initSign(keys.private)
            update(b)
            sign()
        }

        /** La firma scritta un byte per volta, in tanti pezzi quanti dice. */
        var pieces = 0

        private fun seal(b: ByteArray) = if (pieces == 0) der(4, sign(b)) else der(0x24, ByteArray(pieces * 3) { if (it % 3 == 0) 4 else 1 })

        fun info(content: ByteArray, attributes: Boolean = true): ByteArray {
            val head = arrayOf(integer(1), der(0x30, authority, integer(serial)), sha256)
            if (!attributes) return der(0x30, *head, algorithm, seal(content))
            val signed = der(0x30, oid("1.2.840.113549.1.9.3"), der(0x31, oid("1.2.840.113549.1.7.1"))) + der(0x30, oid("1.2.840.113549.1.9.5"), der(0x31, der(0x17, "260303093000Z".toByteArray()))) +
                der(0x30, oid("1.2.840.113549.1.9.4"), der(0x31, der(4, MessageDigest.getInstance("SHA-256").digest(content))))
            return der(0x30, *head, der(0xa0, signed), algorithm, seal(der(0x31, signed)))
        }
    }

    /** La busta; [shown] è il contenuto scritto, se diverso da quello firmato, e null se la firma è separata. */
    fun envelope(content: ByteArray, vararg people: Person, shown: ByteArray? = content, attributes: Boolean = true): ByteArray =
        wrap(if (shown == null) der(0x30, oid("1.2.840.113549.1.7.1")) else der(0x30, oid("1.2.840.113549.1.7.1"), der(0xa0, der(4, shown))), content, people, attributes)

    /** La stessa busta scritta in BER, col contenuto a pezzi e senza dirne le lunghezze, come fanno molti programmi. */
    fun chunked(content: ByteArray, person: Person): ByteArray {
        val end = byteArrayOf(0, 0)
        val open = { tag: Int -> byteArrayOf(tag.toByte(), 0x80.toByte()) }
        val pieces = content.toList().chunked(100).map { der(4, it.toByteArray()) }.fold(ByteArray(0)) { a, b -> a + b }
        val body = integer(1) + der(0x31, sha256) + open(0x30) + oid("1.2.840.113549.1.7.1") + open(0xa0) + open(0x24) + pieces + end + end + end + der(0xa0, person.certificate) + der(0x31, person.info(content))
        return open(0x30) + oid("1.2.840.113549.1.7.2") + open(0xa0) + open(0x30) + body + end + end + end
    }

    private fun wrap(inner: ByteArray, content: ByteArray, people: Array<out Person>, attributes: Boolean) = der(0x30, oid("1.2.840.113549.1.7.2"),
        der(0xa0, der(0x30, integer(1), der(0x31, sha256), inner, der(0xa0, *people.map { it.certificate }.toTypedArray()), der(0x31, *people.map { it.info(content, attributes) }.toTypedArray()))))
}
