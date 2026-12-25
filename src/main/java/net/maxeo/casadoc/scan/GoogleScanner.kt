package net.maxeo.casadoc.scan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ocr.OcrEngine

/** Lo scanner di documenti di Google. Gira nei servizi di Google del telefono, che lo scaricano la prima volta: all'app non servono fotocamera né rete. */
class GoogleScanner(private val context: Context) {
    sealed interface State {
        data object Ready : State

        /** Si sta scaricando; [fraction] null se non si sa a che punto è. */
        data class Loading(val fraction: Float?) : State
        data class Failed(val why: UiText) : State
    }

    var state by mutableStateOf<State>(State.Ready)

    private val client by lazy {
        OcrEngine.initialize(context.applicationContext)
        GmsDocumentScanning.getClient(GmsDocumentScannerOptions.Builder().setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setGalleryImportAllowed(true).setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG).build())
    }
    private val modules by lazy { ModuleInstall.getClient(context) }
    private var listener: InstallStatusListener? = null
    private var closed = false

    /** Dà a [launch] la schermata dello scanner; se manca prima lo scarica, e alla fine chiede a [wanted] se serve ancora. */
    fun open(activity: Activity, wanted: () -> Boolean, launch: (IntentSender) -> Unit) {
        if (state is State.Loading) return
        // coi servizi spenti le richieste qui sotto non rispondono mai
        missing()?.let { return fail(it) }
        try {
            // senza rete lo scanner si aprirebbe lo stesso, su un errore che da qui non si distingue da un «Annulla»
            modules.areModulesAvailable(client).addOnSuccessListener { if (it.areModulesAvailable()) start(activity, launch) else install(activity, wanted, launch) }
                .addOnFailureListener { fail(R.string.scan_problem_failed) }
        } catch (e: Exception) {
            fail(R.string.scan_problem_failed)
        }
    }

    private fun missing(): Int? = when (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)) {
        ConnectionResult.SUCCESS -> null
        ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED, ConnectionResult.SERVICE_UPDATING -> R.string.scan_problem_update
        ConnectionResult.SERVICE_DISABLED -> R.string.scan_problem_disabled
        else -> R.string.scan_problem_missing
    }

    private fun fail(why: Int) {
        forget()
        if (!closed) state = State.Failed(UiText(why))
    }

    private fun install(activity: Activity, wanted: () -> Boolean, launch: (IntentSender) -> Unit) {
        state = State.Loading(null)
        fun done() {
            if (state !is State.Loading) return
            forget()
            state = State.Ready
            if (!closed && wanted()) start(activity, launch)
        }
        val heard = InstallStatusListener { u ->
            when (u.installState) {
                InstallState.STATE_COMPLETED -> done()
                InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> fail(R.string.scan_problem_download)
                else -> u.progressInfo?.takeIf { it.totalBytesToDownload > 0 }?.let { state = State.Loading(it.bytesDownloaded.toFloat() / it.totalBytesToDownload) }
            }
        }
        listener = heard
        modules.installModules(ModuleInstallRequest.newBuilder().addApi(client).setListener(heard).build())
            .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) done() }.addOnFailureListener { fail(R.string.scan_problem_download) }
    }

    private fun start(activity: Activity, launch: (IntentSender) -> Unit) {
        client.getStartScanIntent(activity).addOnSuccessListener { if (!closed) launch(it) }.addOnFailureListener { fail(R.string.scan_problem_failed) }
    }

    private fun forget() {
        listener?.let { modules.unregisterListener(it) }
        listener = null
    }

    fun close() {
        closed = true
        forget()
    }

    companion object {
        /** Le pagine riprese: stanno in una cache, vanno copiate subito. */
        fun pages(data: Intent?): List<Uri> = GmsDocumentScanningResult.fromActivityResultIntent(data)?.pages.orEmpty().map { it.imageUri }
    }
}
