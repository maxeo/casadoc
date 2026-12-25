package net.maxeo.casadoc.ui.files

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import net.maxeo.casadoc.files.PickKind

/**
 * «Scegli un file» per tutta l'app: il selettore di Casadoc se c'è l'accesso ai file, se no quello di Android; la prima volta, senza
 * l'accesso, il nostro lo propone. La risposta è fatta allo stesso modo, da qualunque dei due arrivi. Annullando è vuota.
 */
class PickFiles(private val request: PickRequest) : ActivityResultContract<Unit, List<Uri>>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        if (PhoneStorage(context).granted() || !offered(context)) request.into(Intent(context, FilePickerActivity::class.java)) else system(context, request)

    override fun parseResult(resultCode: Int, intent: Intent?) = if (resultCode == Activity.RESULT_OK && intent != null) read(intent) else emptyList()

    companion object {
        private const val OFFERED = "offered"

        private fun settings(context: Context) = context.getSharedPreferences("pick", Context.MODE_PRIVATE)

        /** L'accesso si propone una volta sola. */
        fun offered(context: Context) = settings(context).getBoolean(OFFERED, false)

        fun offer(context: Context) = settings(context).edit().putBoolean(OFFERED, true).apply()

        /** La scelta di Android per [request]: per le foto quella delle foto. */
        fun system(context: Context, request: PickRequest): Intent {
            request.copy?.let { return net.maxeo.casadoc.ui.SaveCopy().createIntent(context, it) }
            if (!request.kind.media) return documents(context, request)
            val type = if (request.kind == PickKind.PHOTOS) ActivityResultContracts.PickVisualMedia.ImageOnly else ActivityResultContracts.PickVisualMedia.ImageAndVideo
            return ActivityResultContracts.PickMultipleVisualMedia(request.limit).createIntent(context, PickVisualMediaRequest(type))
        }

        /** Quella con le altre app, come Drive. */
        fun documents(context: Context, request: PickRequest): Intent {
            val types = request.kind.mimes.toTypedArray()
            return if (request.multiple) ActivityResultContracts.OpenMultipleDocuments().createIntent(context, types) else ActivityResultContracts.OpenDocument().createIntent(context, types)
        }

        fun answer(uris: List<Uri>): Intent = Intent().apply {
            data = uris.first()
            clipData = ClipData(null, arrayOf("*/*"), ClipData.Item(uris.first())).also { c -> for (u in uris.drop(1)) c.addItem(ClipData.Item(u)) }
        }

        fun read(intent: Intent): List<Uri> {
            val clip = intent.clipData
            return (listOf(intent.data) + (0 until (clip?.itemCount ?: 0)).map { clip?.getItemAt(it)?.uri }).filterNotNull().distinct()
        }
    }
}

/** Quello che apre la scelta di [kind]; [onPicked] riceve anche una scelta vuota. */
@Composable
fun rememberFilePicker(kind: PickKind, multiple: Boolean = true, limit: Int = PickRequest.MAX_FILES, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(remember(kind, multiple, limit) { PickFiles(PickRequest(kind, multiple, limit)) }, onPicked)
    return { launcher.launch(Unit) }
}
