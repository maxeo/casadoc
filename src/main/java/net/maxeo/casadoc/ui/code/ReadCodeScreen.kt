package net.maxeo.casadoc.ui.code

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.hardware.camera2.CameraManager
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.frameLens
import net.maxeo.casadoc.code.CodeContent
import net.maxeo.casadoc.code.CodeReader
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.code.Gray
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.guides.HowToButton
import net.maxeo.casadoc.ui.openCameraSettings
import kotlin.math.sqrt

// quanti punti di una foto si guardano: bastano per un codice piccolo, e stanno nella memoria di un telefono modesto
private const val MOST_PIXELS = 5_000_000.0

/** I codici di una foto o di una schermata; l'immagine è quella, rimpicciolita se è enorme. Null se non si apre. */
internal fun readPhoto(context: Context, uri: Uri): Pair<Bitmap, List<FoundCode>>? = try {
    val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
        val scale = sqrt(MOST_PIXELS / (info.size.width.toDouble() * info.size.height))
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }
    picture to CodeReader.read(gray(picture), thorough = true)
    // il perché non si registra: parlerebbe del file
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}

private fun gray(picture: Bitmap): Gray {
    val pixels = IntArray(picture.width * picture.height)
    picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
    return Gray.of(picture.width, picture.height, pixels)
}

@Composable
internal fun ReadCodeScreen(reserved: Reserved, model: AppViewModel) {
    val codes = model.codes
    val context = LocalContext.current
    var looking by remember { mutableStateOf(false) }
    val gallery = rememberFilePicker(PickKind.PHOTOS, multiple = false) { uris ->
        val uri = uris.firstOrNull() ?: return@rememberFilePicker
        looking = true
        model.viewModelScope.launch {
            val read = withContext(Dispatchers.Default) { readPhoto(context.applicationContext, uri) }
            looking = false
            // intanto si può essere usciti
            if (codes.open == null) return@launch
            if (read == null || read.second.isEmpty()) model.say(UiText(R.string.codes_none))
            else codes.found(read.first, read.second)
        }
    }
    val manager = remember { context.getSystemService(CameraManager::class.java) }
    val lens = remember { frameLens(manager) }
    var torch by rememberSaveable { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var broken by remember { mutableStateOf(false) }
    // senza il permesso non si dice di inquadrare
    var allowed by remember { mutableStateOf(false) }
    val reading = codes.reading
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            FilesTop(stringResource(R.string.codes_read), codes::back, lines = 2) {
                HowToButton(model, "readcode")
                if (reading == null && lens?.flash == true && !broken && allowed) {
                    val state = stringResource(if (torch) R.string.codes_on else R.string.codes_off)
                    IconAction(Icons.Torch, stringResource(R.string.codes_torch), Modifier.semantics { stateDescription = state },
                        tint = if (torch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) { torch = !torch }
                }
            }
            val chosen = codes.chosen
            when {
                looking -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                reading != null && chosen != null -> CodeResult(model, chosen, codes::again)
                reading != null -> Choosing(reading) { codes.chosen = it }
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth > maxHeight
                    val side = minOf(320.dp, maxWidth * .45f)
                    val below = maxHeight * .55f
                    val view: @Composable (Modifier) -> Unit = { modifier ->
                        Viewing(modifier, lens != null, broken, { allowed = it }) {
                            CodeCamera(reserved, lens!!, manager, zoom, torch, Modifier.fillMaxSize(), { broken = true }) { picture, found ->
                                torch = false
                                codes.found(picture, found)
                            }
                        }
                    }
                    val panel: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
                            Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                            if (lens != null && !broken && allowed) Text(stringResource(R.string.codes_point), textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.bodyLarge)
                            val range = lens?.zoomRange
                            if (range != null && !broken && allowed && range.endInclusive > 1.05f) {
                                val label = stringResource(R.string.codes_zoom)
                                Slider(zoom, { zoom = it }, Modifier.fillMaxWidth().semantics { contentDescription = label },
                                    valueRange = maxOf(1f, range.start)..minOf(8f, range.endInclusive))
                            }
                            FilledTonalButton(gallery, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                Icon(Icons.Gallery, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.codes_from_photo))
                            }
                        }
                    }
                    if (wide) Row(Modifier.fillMaxSize()) {
                        view(Modifier.weight(1f).fillMaxHeight())
                        panel(Modifier.width(side).fillMaxHeight())
                    } else Column(Modifier.fillMaxSize()) {
                        view(Modifier.weight(1f).fillMaxWidth())
                        panel(Modifier.fillMaxWidth().heightIn(max = below))
                    }
                }
            }
        }
    }
}

/** La fotocamera, o perché non c'è; [failed] è quello che si dice se non si apre. */
@Composable
internal fun Viewing(modifier: Modifier, hasCamera: Boolean, broken: Boolean, allow: (Boolean) -> Unit, failed: Int = R.string.codes_camera_failed, camera: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun allowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun askable() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
    var granted by remember { mutableStateOf(allowed()) }
    var again by remember { mutableStateOf(askable()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        again = askable()
    }
    // il permesso può cambiare nelle impostazioni, anche con la schermata ancora aperta
    LifecycleResumeEffect(Unit) {
        granted = allowed()
        again = askable()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        if (hasCamera && !granted && !asked) {
            asked = true
            request.launch(Manifest.permission.CAMERA)
        }
    }
    SideEffect { allow(granted) }
    if (hasCamera && granted && !broken) return Box(modifier) { camera() }
    Column(modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(stringResource(if (!hasCamera || broken) failed else R.string.codes_camera_needed), textAlign = TextAlign.Center)
        if (hasCamera && !broken) {
            if (again) Button({ request.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.intro_allow)) }
            else Button({ context.openCameraSettings() }) { Text(stringResource(R.string.common_open_settings)) }
        }
    }
}

/** Più codici insieme: si tocca il suo numero sull'immagine, o la sua riga nell'elenco. */
@Composable
private fun Choosing(reading: Reading, choose: (FoundCode) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp), Arrangement.spacedBy(10.dp),
        Alignment.CenterHorizontally) {
        Text(stringResource(R.string.codes_several), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        reading.picture?.let { picture ->
            val image = remember(picture) { picture.asImageBitmap() }
            BoxWithConstraints(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                val height = minOf(420.dp, maxWidth * (picture.height.toFloat() / picture.width))
                val width = height * (picture.width.toFloat() / picture.height)
                Box(Modifier.align(Alignment.Center).size(width, height)) {
                    Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    reading.codes.forEachIndexed { i, code ->
                        val name = stringResource(R.string.codes_number_of, i + 1)
                        FilledIconButton({ choose(code) }, Modifier.offset((width * code.x - 24.dp).coerceIn(0.dp, maxOf(0.dp, width - 48.dp)),
                            (height * code.y - 24.dp).coerceIn(0.dp, maxOf(0.dp, height - 48.dp))).size(48.dp).semantics { contentDescription = name },
                            shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(
                                // si vede il codice che c'è sotto
                                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .55f), contentColor = MaterialTheme.colorScheme.onPrimary)) {
                            Text("${i + 1}", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
        reading.codes.forEachIndexed { i, code ->
            OutlinedCard({ choose(code) }, Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    val content = CodeContent.of(code.text, code.format)
                    Text("${i + 1} · ${stringResource(content.label)} · ${code.format.label}", style = MaterialTheme.typography.titleSmall)
                    // di una rete si mostra il nome, mai la password
                    Text(CodeContent.visible(if (content is CodeContent.Wifi) content.name else code.text), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
