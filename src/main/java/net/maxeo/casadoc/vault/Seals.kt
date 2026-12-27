package net.maxeo.casadoc.vault

import com.google.crypto.tink.subtle.Hkdf
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Perché la cassaforte non fa quello che le si chiede. Di questi solo [DAMAGED] dice qualcosa dei file: gli altri possono passare, e non si cancella niente. */
enum class VaultProblem {
    /** Si è chiusa intanto. */
    CLOSED,

    /** Scritta da un CasaDoc più nuovo: non si tocca. */
    NEWER,
    DAMAGED,

    /** La chiave del telefono non c'è più: serve il codice. */
    KEY_GONE,

    /** La chiave del telefono ora non risponde: si riprova. */
    KEY_BUSY,
    WRONG_PASSWORD, WRONG_CODE,

    /** Non ha un codice di recupero. */
    NO_CODE,

    /** Non c'è abbastanza memoria per ricavare la chiave dalla password. */
    MEMORY,

    /** Il disco è pieno. */
    FULL,

    /** Il documento cambia mentre lo si sposta o lo si salva. */
    CHANGING,

    /** Il documento non c'è più. */
    GONE,
}

class VaultException(val problem: VaultProblem, cause: Throwable? = null) : IOException(problem.name, cause)

internal fun ByteArray.base64(): String = Base64.getEncoder().encodeToString(this)
internal fun String.unbase64(): ByteArray = Base64.getDecoder().decode(this)

/** AES-256-GCM per le cose piccole: chiavi, schede e catalogo. I file li chiude [SealedFile]. */
internal object Seals {
    const val KEY = 32
    private const val NONCE = 12
    private const val TAG = 16
    private val random = SecureRandom()

    fun random(size: Int = KEY): ByteArray = ByteArray(size).also(random::nextBytes)

    /** A che cosa è legato quello che si chiude: aperto al posto di un'altra cosa, non si apre. */
    fun about(vararg what: String): ByteArray = (listOf("casadoc-vault", "1") + what).joinToString("/").toByteArray()

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, about: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        updateAAD(about)
    }

    fun seal(key: ByteArray, about: ByteArray, plain: ByteArray): ByteArray = random(NONCE).let { it + cipher(Cipher.ENCRYPT_MODE, key, it, about).doFinal(plain) }

    /** Null se non è stato chiuso con questa chiave per questa cosa, o se è cambiato. */
    fun open(key: ByteArray, about: ByteArray, sealed: ByteArray): ByteArray? = if (sealed.size < NONCE + TAG) null else try {
        cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE), about).doFinal(sealed, NONCE, sealed.size - NONCE)
    } catch (e: GeneralSecurityException) {
        null
    }

    fun derive(secret: ByteArray, salt: ByteArray, about: ByteArray): ByteArray = Hkdf.computeHkdf("HMACSHA256", secret, salt, about, KEY)
}

/** Come si ricava una chiave da una password: Argon2id, come le copie di sicurezza (la seconda scelta consigliata dalla RFC 9106). */
internal class PasswordNumbers(val memory: Int = 64 * 1024, val passes: Int = 3, val lanes: Int = 4, val salt: ByteArray = Seals.random(16)) {
    /** Un file ostile non deve poter chiedere ore o tutta la memoria. */
    val sane get() = lanes in 1..16 && memory in 8 * lanes..256 * 1024 && passes in 1..16 && salt.size == 16

    fun key(password: String): ByteArray = ByteArray(Seals.KEY).also { out ->
        try {
            Argon2BytesGenerator().run {
                init(Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withIterations(passes).withMemoryAsKB(memory).withParallelism(lanes).withSalt(salt).build())
                // la stessa parola accentata può arrivare scritta in due modi
                generateBytes(Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray(), out)
            }
        } catch (e: OutOfMemoryError) {
            throw VaultException(VaultProblem.MEMORY)
        }
    }
}
