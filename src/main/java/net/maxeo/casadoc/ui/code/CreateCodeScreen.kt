package net.maxeo.casadoc.ui.code

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.code.CodeCaption
import net.maxeo.casadoc.code.CodeMaking
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SecretField
import net.maxeo.casadoc.ui.Toggle
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.ui.files.PickRequest
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.rememberSavePlace
import net.maxeo.casadoc.ui.guides.HowToButton
import net.maxeo.casadoc.view.card.barcode.Barcode
import java.io.File

private val Making.label
    get() = when (this) {
        Making.TEXT -> R.string.codes_make_text
        Making.WIFI -> R.string.codes_wifi
        Making.CONTACT -> R.string.codes_contact
    }

@Composable
internal fun CreateCodeScreen(model: AppViewModel, files: FilesViewModel) {
    val codes = model.codes
    val draft = codes.draft
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            FilesTop(stringResource(R.string.codes_create), codes::back, lines = 2) {
                HowToButton(model, if (draft.making == Making.WIFI) "wificode" else "barcode")
            }
            val code = if (draft.making == Making.TEXT) draft.textCode else Barcode.QR
            // questi codici tengono solo il numero di un prodotto
            val product = code in CodeMaking.PRODUCT
            val number = if (product) CodeMaking.product(code, draft.text) else null
            // quello che il codice deve contenere; null finché non si è scritto abbastanza
            val content = when (draft.making) {
                Making.TEXT -> if (product) (number as? CodeMaking.Number.Ready)?.digits else draft.text.takeIf { it.isNotEmpty() }
                Making.WIFI -> draft.network.takeIf { it.isNotEmpty() && (draft.openNetwork || draft.password.isNotEmpty()) }
                    ?.let { CodeMaking.wifi(it, draft.password, draft.openNetwork, draft.hiddenNetwork) }
                Making.CONTACT -> draft.name.takeIf { it.isNotBlank() }?.let { CodeMaking.contact(it, draft.phone, draft.email, draft.company) }
            }
            val caption = draft.caption && CodeCaption.fits(code)
            // un testo lungo si disegna piano: fuori dal filo dello schermo. I codici che lo terrebbero si cercano solo se questo non lo tiene
            val made by produceState<Pair<Drawing?, List<Barcode>?>>(null to null, code, content, caption) {
                value = withContext(Dispatchers.Default) {
                    if (content == null) return@withContext null to null
                    val modules = CodeMaking.modules(code, content)
                    if (modules != null) Drawing(code, content, caption, CodeExport.bitmap(modules, code, content.takeIf { caption })) to null
                    else null to (if (draft.making == Making.TEXT) CodeMaking.fitting(content) else emptyList())
                }
            }
            val drawing = made.first?.takeIf { it.code == code && it.content == content && it.caption == caption }

            val fields: @Composable ColumnScope.() -> Unit = {
                Choices(Making.entries, draft.making, { stringResource(it.label) }) { draft.making = it }
                when (draft.making) {
                    Making.TEXT -> {
                        if (product) {
                            Field(draft.text, R.string.codes_number, KeyboardType.Number) { draft.text = it }
                            Text(stringResource(R.string.codes_number_hint, CodeMaking.label(code), CodeMaking.digits(code)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        } else Field(draft.text, R.string.codes_make_text, lines = 3) { draft.text = it }
                        for ((title, codes) in listOf(R.string.codes_square to CodeMaking.SQUARE, R.string.codes_bars to CodeMaking.BARS)) {
                            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
                            Choices(codes, draft.textCode, { CodeMaking.label(it) }) { draft.textCode = it }
                        }
                        if (CodeCaption.fits(code)) Toggle(stringResource(R.string.codes_caption), null, draft.caption) { draft.caption = it }
                    }
                    Making.WIFI -> {
                        PickNetwork(model, draft)
                        Field(draft.network, R.string.codes_network_name) { draft.network = it }
                        if (!draft.openNetwork) SecretField(draft.password, stringResource(R.string.codes_password), null) { draft.password = it }
                        Toggle(stringResource(R.string.codes_open_network), null, draft.openNetwork) { draft.openNetwork = it }
                        Toggle(stringResource(R.string.codes_hidden_network), null, draft.hiddenNetwork) { draft.hiddenNetwork = it }
                        Text(stringResource(R.string.codes_wifi_where), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        WifiSettings(model)
                    }
                    Making.CONTACT -> {
                        PickContact(model, draft)
                        Field(draft.name, R.string.common_name) { draft.name = it }
                        Field(draft.phone, R.string.codes_phone, KeyboardType.Phone) { draft.phone = it }
                        Field(draft.email, R.string.codes_email, KeyboardType.Email) { draft.email = it }
                        Field(draft.company, R.string.codes_company) { draft.company = it }
                    }
                }
            }
            val result: @Composable ColumnScope.() -> Unit = {
                val fitting = made.second
                val problem = when {
                    number is CodeMaking.Number.Wrong -> stringResource(R.string.codes_check_digit, number.expected)
                    content == null -> stringResource(R.string.codes_fill)
                    drawing != null || fitting == null -> null
                    fitting.isEmpty() -> stringResource(R.string.codes_too_long)
                    else -> stringResource(R.string.codes_fits, fitting.joinToString { CodeMaking.label(it) })
                }
                if (problem != null) Text(problem, Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    textAlign = TextAlign.Center)
                if (drawing == null && content != null && fitting != null) fitting.firstOrNull()?.let { other ->
                    OutlinedButton({ draft.textCode = other }, Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
                        Text(CodeMaking.label(other))
                    }
                }
                if (drawing != null) {
                    Preview(drawing)
                    Actions(model, files, drawing)
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
                if (maxWidth > 600.dp) Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp),
                        Arrangement.spacedBy(10.dp), content = fields)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp),
                        Arrangement.spacedBy(10.dp), content = result)
                } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
                    Arrangement.spacedBy(10.dp)) {
                    fields()
                    result()
                }
            }
        }
    }
}

@Composable
private fun <T> Choices(all: List<T>, chosen: T, label: @Composable (T) -> String, choose: (T) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (one in all) FilterChip(one == chosen, { choose(one) }, { Text(label(one)) }, Modifier.heightIn(min = 40.dp))
    }
}

@Composable
private fun Field(value: String, label: Int, type: KeyboardType = KeyboardType.Text, lines: Int = 1, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = lines == 1,
        maxLines = lines * 2, minLines = lines, shape = MaterialTheme.shapes.small, keyboardOptions = KeyboardOptions(keyboardType = type))

/**
 * La persona la fa scegliere Android, che dà a CasaDoc solo il numero toccato e il nome: niente permesso per la rubrica. Email e azienda
 * non arrivano, e quelle di prima si tolgono perché erano di un altro.
 */
@Composable
private fun PickContact(model: AppViewModel, draft: CodeDraft) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val row = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK } ?: return@rememberLauncherForActivityResult
        model.task {
            val found = withContext(Dispatchers.IO) {
                context.contentResolver.query(row, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0).orEmpty() to it.getString(1).orEmpty() else null
                }
            }
            if (found != null) {
                draft.name = found.first
                draft.phone = found.second
                draft.email = ""
                draft.company = ""
            }
        }
    }
    Action(Icons.Person, R.string.codes_pick_contact) {
        try {
            pick.launch(Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE))
        } catch (_: ActivityNotFoundException) {
            model.say(UiText(R.string.document_no_app))
        }
    }
}

/** Le reti salvate e le loro password Android non le dà alle app: si apre la pagina del telefono dove si vedono. */
@Composable
private fun WifiSettings(model: AppViewModel) {
    val context = LocalContext.current
    Action(Icons.Settings, R.string.codes_wifi_settings) {
        try {
            context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            model.say(UiText(R.string.document_no_app))
        }
    }
}

/** Sempre nero su bianco, anche col tema scuro: coi colori i lettori sbagliano. */
@Composable
private fun Preview(drawing: Drawing) {
    val image = remember(drawing) { drawing.picture.asImageBitmap() }
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        val square = drawing.picture.width < drawing.picture.height * 1.5f
        Image(image, stringResource(R.string.codes_preview), Modifier.widthIn(max = if (square) 280.dp else 420.dp).fillMaxWidth()
            .aspectRatio(drawing.picture.width.toFloat() / drawing.picture.height).clip(RoundedCornerShape(8.dp)).background(Color.White),
            contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
    }
}

@Composable
private fun Actions(model: AppViewModel, files: FilesViewModel, drawing: Drawing) {
    val codes = model.codes
    val context = LocalContext.current
    val export = remember(model) { CodeExport(model) }
    var saving by remember { mutableStateOf<File?>(null) }
    val save = rememberSavePlace(SaveAction.SAVE) { place ->
        val file = saving
        saving = null
        if (file != null && place != null) export.save(file, place) else file?.delete()
    }
    fun saveAs(svg: Boolean) = export.write(drawing, svg) {
        saving = it
        save()
    }
    // «Metti in una foto»: la foto si sceglie qui, e si apre nell'editor col codice come livello
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val chosen = result.data?.takeIf { result.resultCode == Activity.RESULT_OK }?.let(PickFiles::read)?.firstOrNull()?.path?.let(::File)
        if (chosen != null) export.write(drawing, false) { code ->
            val target = RetouchTarget(chosen, model.itemOf(chosen), null, files.volumeOf(chosen))
            codes.close()
            model.photoEditor.openAdding(target, listOf(Uri.fromFile(code)))
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Action(Icons.Save, R.string.codes_save_png) { saveAs(false) }
        Action(Icons.Save, R.string.codes_save_svg) { saveAs(true) }
        Action(Icons.Share, R.string.common_share) { export.share(drawing) }
        Action(Icons.Print, R.string.common_print) { export.print(context, drawing) }
        Action(Icons.Notes, R.string.codes_to_note) { export.note(drawing) }
        Action(Icons.Gallery, R.string.codes_to_photo) {
            photo.launch(PickRequest(PickKind.PHOTOS, false, tool = Tool.RETOUCH).into(Intent(context, FilePickerActivity::class.java)))
        }
    }
}

@Composable
internal fun Action(icon: ImageVector, label: Int, run: () -> Unit) = OutlinedButton(run, Modifier.heightIn(min = 48.dp)) {
    Icon(icon, null, Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(stringResource(label))
}
