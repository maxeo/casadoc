package net.maxeo.casadoc.cloud

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * I segreti dei collegamenti, e la chiave delle copie automatiche, cifrati con AES-GCM. Ognuno è legato al posto in cui sta ([place]: collegamento e campo): spostato altrove non
 * si apre. [key] dà la chiave, e con `true` ne fa una nuova se non c'è; sul telefono sta nell'Android Keystore, da cui non esce.
 */
class RemoteSecrets(private val key: (create: Boolean) -> SecretKey? = phoneKey("cloud")) {
    fun seal(text: String, place: String): String {
        val cipher = Cipher.getInstance(MODE)
        // il numero usato una volta sola lo sceglie il cifrario
        cipher.init(Cipher.ENCRYPT_MODE, key(true) ?: throw GeneralSecurityException("manca la chiave"))
        cipher.updateAAD(place.toByteArray())
        val sealed = cipher.doFinal(text.toByteArray())
        return Base64.getEncoder().encodeToString(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + sealed)
    }

    /** Il segreto, o null se non si può più aprire: chiave persa o rifatta, dati rovinati. */
    fun open(sealed: String, place: String): String? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val size = bytes[0].toInt()
        val cipher = Cipher.getInstance(MODE)
        key(false)?.let {
            cipher.init(Cipher.DECRYPT_MODE, it, GCMParameterSpec(128, bytes, 1, size))
            cipher.updateAAD(place.toByteArray())
            String(cipher.doFinal(bytes, 1 + size, bytes.size - 1 - size))
        }
    } catch (e: Exception) {
        // il Keystore dà anche errori suoi, non tutti GeneralSecurityException
        null
    }

    companion object {
        private const val MODE = "AES/GCM/NoPadding"

        /** La chiave [name] del Keystore. Non è legata allo sblocco: serve anche a telefono bloccato. */
        fun phoneKey(name: String): (Boolean) -> SecretKey? = { create -> phoneKey(name, create) }

        @Synchronized private fun phoneKey(name: String, create: Boolean): SecretKey? {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            try {
                (store.getKey(name, null) as? SecretKey)?.let { return it }
            } catch (e: GeneralSecurityException) {
                // c'è ma non si legge più: se ne fa un'altra, e i segreti di prima si chiedono di nuovo
                if (create) store.deleteEntry(name)
            }
            if (!create) return null
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
                generateKey()
            }
        }
    }
}
