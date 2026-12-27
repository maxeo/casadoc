package net.maxeo.casadoc.vault

import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import javax.crypto.Cipher

/** La richiesta di Android per usare una chiave della cassaforte. Non è quella del blocco (lock/DeviceAuth): lì basta un volto semplice, qui no. */
object VaultAuth {
    /**
     * Chiede, e dà [onResult] una volta sola col [Cipher] che si può usare adesso, o con l'errore; null se chi usa il telefono ha rinunciato.
     * [cipher] lo prepara: da Android 11 prima della richiesta, su Android 10 dopo.
     */
    fun ask(activity: Activity, title: String, cipher: () -> Cipher, onResult: (Result<Cipher>?) -> Unit): CancellationSignal {
        val signal = CancellationSignal()
        var answered = false
        fun answer(result: Result<Cipher>?) {
            if (answered) return
            answered = true
            onResult(result)
        }
        val ready = if (PhoneKeys.perUse) runCatching(cipher).getOrElse {
            answer(Result.failure(it))
            return signal
        } else null
        val prompt = BiometricPrompt.Builder(activity).setTitle(title).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
        }.build()
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(if (ready != null) Result.success(result.cryptoObject?.cipher ?: ready) else runCatching(cipher))
            override fun onAuthenticationError(code: Int, message: CharSequence?) = answer(null)
        }
        try {
            if (ready != null) prompt.authenticate(BiometricPrompt.CryptoObject(ready), signal, activity.mainExecutor, callback)
            else prompt.authenticate(signal, activity.mainExecutor, callback)
        } catch (e: RuntimeException) {
            AppLog.warning("CasadocVault", LogEvent.AUTHENTICATION, e)
            answer(Result.failure(VaultException(VaultProblem.KEY_BUSY, e)))
        }
        return signal
    }
}
