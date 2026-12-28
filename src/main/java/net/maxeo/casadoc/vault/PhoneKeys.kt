package net.maxeo.casadoc.vault

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Le chiavi del telefono, che stanno nel Keystore e non ne escono: si usano solo dopo che Android ha riconosciuto chi le usa. Da Android 11
 * il riconoscimento vale per una sola operazione, quella del [Cipher] dato alla richiesta. Su Android 10 col PIN non si può: la chiave si
 * usa per [SECONDS] secondi dopo il riconoscimento, e il [Cipher] si prende dopo. Dopo un errore non si elimina e non si rifà mai niente.
 */
object PhoneKeys {
    private const val STORE = "AndroidKeyStore"
    private const val PREFIX = "casadoc_vault_"
    const val SECONDS = 5

    /** Se il riconoscimento va dato insieme al [Cipher]; se no il [Cipher] si prende subito dopo. */
    val perUse get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    private fun store() = KeyStore.getInstance(STORE).apply { load(null) }

    /** Una chiave nuova, e ne dà il nome. Vuole un blocco schermo; nel chip di sicurezza separato, se il telefono ce l'ha. */
    fun create(): String = guarded {
        val alias = PREFIX + UUID.randomUUID()
        fun make(strong: Boolean) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
                .setUserAuthenticationRequired(true)
                // col PIN ammesso un'impronta nuova non cambia niente: chi può aggiungerla lo conosce già
                .setInvalidatedByBiometricEnrollment(false)
                .setIsStrongBoxBacked(strong)
            if (perUse) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") spec.setUserAuthenticationValidityDurationSeconds(SECONDS)
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec.build()) }.generateKey()
        }
        try {
            make(true)
        } catch (e: StrongBoxUnavailableException) {
            make(false)
        }
        alias
    }

    private fun key(alias: String): SecretKey = store().getKey(alias, null) as SecretKey? ?: throw VaultException(VaultProblem.KEY_GONE)

    /** Falso solo se Android dice che non c'è: se adesso non risponde lancia, e non se ne fa un'altra al suo posto. */
    fun exists(alias: String): Boolean = guarded { store().containsAlias(alias) }

    /** Per chiudere con [alias]. */
    fun sealing(alias: String): Cipher = guarded { cipher().apply { init(Cipher.ENCRYPT_MODE, key(alias)) } }

    /** Per aprire [envelope]. */
    fun opening(envelope: PhoneEnvelope): Cipher = guarded { cipher().apply { init(Cipher.DECRYPT_MODE, key(envelope.alias), GCMParameterSpec(128, envelope.nonce)) } }

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    /**
     * Esegue [block], che usa una chiave del telefono, e distingue la chiave che non c'è più da quella che adesso non risponde: solo con la
     * prima serve il codice. Una busta rovinata resta [VaultProblem.DAMAGED].
     */
    fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw VaultException(VaultProblem.KEY_GONE, e)
    } catch (e: AEADBadTagException) {
        throw VaultException(VaultProblem.DAMAGED, e)
    } catch (e: GeneralSecurityException) {
        throw VaultException(VaultProblem.KEY_BUSY, e)
    } catch (e: ProviderException) {
        throw VaultException(VaultProblem.KEY_BUSY, e)
    } catch (e: IllegalStateException) {
        throw VaultException(VaultProblem.KEY_BUSY, e)
    }

    /** Se la chiave sta nel chip di sicurezza separato; prima di Android 12 non si può sapere, ed è null. */
    fun inStrongBox(alias: String): Boolean? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null else guarded {
        val key = key(alias)
        (SecretKeyFactory.getInstance(key.algorithm, STORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo).securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
    }

    /**
     * Elimina quelle di [gone], appena sostituite o fatte e non usate, che non servono a nessuna di [folders], che sono tutte le cassaforti del
     * telefono. Le altre che non si riconoscono restano: possono aprire una copia di sicurezza senza codice. Se le chiavi di una non si
     * leggono, non si elimina niente.
     */
    fun tidy(gone: Collection<String>, folders: List<VaultFolder>) {
        val left = unused(gone, folders)
        if (left.isEmpty()) return
        val store = store()
        for (alias in left) if (alias.startsWith(PREFIX)) store.deleteEntry(alias)
    }

    internal fun unused(gone: Collection<String>, folders: List<VaultFolder>): Set<String> = gone.toSet() - folders.flatMapTo(HashSet()) { it.aliases() }
}
