package net.maxeo.casadoc.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.provider.Settings
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent

/** Impronta, volto o blocco schermo: la richiesta è quella di Android, e Casadoc sa solo se è andata bene. */
object DeviceAuth {
    /** Se il telefono ha un PIN, un segno o una password: senza non c'è niente con cui sbloccare. */
    fun available(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Chiede, e dà [onResult] una volta sola. [CancellationSignal] toglie la richiesta se non serve più. */
    fun ask(activity: Activity, title: String, onResult: (Boolean) -> Unit): CancellationSignal {
        val signal = CancellationSignal()
        var answered = false
        fun answer(ok: Boolean) {
            if (answered) return
            answered = true
            onResult(ok)
        }
        val prompt = BiometricPrompt.Builder(activity).setTitle(title).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            else @Suppress("DEPRECATION") setDeviceCredentialAllowed(true)
        }.build()
        try {
            prompt.authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)

                // annullata, troppi tentativi, blocco schermo tolto: resta chiuso
                override fun onAuthenticationError(code: Int, message: CharSequence?) = answer(false)
            })
        } catch (e: RuntimeException) {
            AppLog.warning("CasadocLock", LogEvent.AUTHENTICATION, e)
            answer(false)
        }
        return signal
    }

    fun title() = tr(R.string.lock_prompt)

    /** Dove si mette un blocco schermo. */
    fun setup(): Intent = Intent(Settings.ACTION_SECURITY_SETTINGS)
}
