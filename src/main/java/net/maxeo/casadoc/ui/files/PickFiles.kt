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
 * «Scegli un file» per tutta l'app: sempre il selettore di Casadoc. Senza l'accesso ai file lo chiede; quello di Android si apre solo
 * toccando «Altre app», e la risposta è fatta allo stesso modo. Annullando è vuota. Qui, e solo qui, l'app usa i selettori di Android.
 */
class PickFiles(private val request: PickRequest) : ActivityResultContract<Unit, List<Uri>>() {
    override fun createIntent(context: Context, input: Unit): Intent = request.into(Intent(context, FilePickerActivity::class.java))

    override fun parseResult(resultCode: Int, intent: Intent?) = if (resultCode == Activity.RESULT_OK && intent != null) read(intent) else emptyList()

    companion object {
        /** La scelta di Android per [request], da «Altre app»: per le foto quella delle foto. */
        fun system(context: Context, request: PickRequest): Intent {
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
fun rememberFilePicker(kind: PickKind, multiple: Boolean = true, limit: Int = PickRequest.MAX_FILES, verb: PickVerb = PickVerb.ADD, onPicked: (List<Uri>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(remember(kind, multiple, limit, verb) { PickFiles(PickRequest(kind, multiple, limit, verb = verb)) }, onPicked)
    return { launcher.launch(Unit) }
}

/** «Scegli dove salvare» per tutta l'app: sempre il selettore di Casadoc, con le cartelle del telefono e i collegamenti. Annullando è null. */
class ChooseSavePlace : ActivityResultContract<SaveAction, SavePlace?>() {
    override fun createIntent(context: Context, input: SaveAction): Intent = PickRequest(PickKind.FILES, false, save = input).into(Intent(context, FilePickerActivity::class.java))

    override fun parseResult(resultCode: Int, intent: Intent?) = if (resultCode == Activity.RESULT_OK) SavePlace.decode(intent?.getStringExtra(SavePlace.EXTRA)) else null
}

/** Quello che apre la scelta di dove salvare; [onChosen] riceve null annullando. Chi aspetta tiene quello che salva in uno stato che regge la chiusura dell'app. */
@Composable
fun rememberSavePlace(action: SaveAction, onChosen: (SavePlace?) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ChooseSavePlace(), onChosen)
    return { launcher.launch(action) }
}
