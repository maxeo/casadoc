package net.maxeo.casadoc.ui.camera

import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoResult
import net.maxeo.casadoc.camera.CameraFilter
import net.maxeo.casadoc.camera.CameraRequest
import net.maxeo.casadoc.camera.ColorTable
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.retouch.SwitchRow
import net.maxeo.casadoc.ui.studio.MontagePreview
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.VideoProject
import java.io.File

@Composable
internal fun CaptureReview(making: CameraMaking, request: CameraRequest) {
    LightSystemIcons()
    val video = request.target is CameraTarget.Video
    // un video buttato non si rifà: si chiede, e si fa solo dopo il sì
    var drop by remember { mutableStateOf<(() -> Unit)?>(null) }
    val asking: (() -> Unit) -> Unit = { action -> if (video && !making.finishing) drop = action else action() }
    BackHandler { asking(making::cancel) }
    val view = LocalView.current
    DisposableEffect(making.finishing) {
        val previous = view.keepScreenOn
        if (making.finishing) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    val clip = making.review
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        BoxWithConstraints(Modifier.safeDrawingPadding().padding(12.dp)) {
            val still: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier, Alignment.Center) {
                    if (video && clip != null) VideoStill(clip)
                    else if (!video) PhotoStill(making, request.file)
                }
            }
            // di traverso su un telefono le scelte stanno accanto anche per una foto: sotto, con la striscia aperta, non resterebbe posto per vederla
            if (!video && making.series.isNotEmpty()) BurstReview(making) { file, modifier -> Box(modifier, Alignment.Center) { PhotoStill(making, file) } }
            // in orizzontale su un telefono le scelte stanno accanto, se no non resta posto per l'immagine
            else if (maxHeight < 480.dp && maxWidth > maxHeight) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                still(Modifier.weight(2f).fillMaxHeight())
                ReviewControls(making, video, Modifier.weight(if (video) 3f else 2f)) { asking(making::retake) }
            } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                still(Modifier.weight(1f).fillMaxWidth())
                ReviewControls(making, video, Modifier.heightIn(max = this@BoxWithConstraints.maxHeight * .75f)) { asking(making::retake) }
            }
        }
    }
    drop?.let { action ->
        ConfirmDialog(stringResource(R.string.capture_drop_title), stringResource(R.string.capture_drop_text), stringResource(R.string.common_delete),
            danger = true, onDismiss = { drop = null }, onConfirm = action)
    }
}

/** Sotto o accanto all'immagine: che cosa farne. I pulsanti si vedono sempre, le scelte se serve scorrono. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewControls(making: CameraMaking, video: Boolean, modifier: Modifier, onRetake: () -> Unit) {
    val clip = making.review
    var effects by rememberSaveable { mutableStateOf(false) }
    // mentre si salva resta alto uguale: l'anteprima è ferma, e cambiando misura si vedrebbe tagliata
    var height by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val size = if (making.finishing) Modifier.heightIn(min = height) else Modifier.onSizeChanged { height = with(density) { it.height.toDp() } }
    Column(modifier.then(size), Arrangement.Center, Alignment.CenterHorizontally) {
        if (video && clip != null) {
            Text(longClock(clip.length / 1_000_000.0), Modifier.padding(vertical = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium)
        }
        if (making.finishing) {
            Text(stringResource(R.string.cam_saving))
            // sul nero i colori del tema chiaro farebbero sembrare piena la parte che manca
            val track = Color.White.copy(alpha = .25f)
            val bar = Modifier.widthIn(max = 432.dp).fillMaxWidth()
            if (making.canCancelFinish) {
                LinearProgressIndicator({ making.progress }, bar, Color.White, track)
                TextButton(making::cancel, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel), color = Color.White) }
            } else LinearProgressIndicator(bar, Color.White, track)
        } else {
            if (video && clip != null) ResultChoice(making, Modifier.weight(1f, fill = false))
            if (!video) FilterChoice(making, making.request?.file, effects, Modifier.weight(1f, fill = false))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                OutlinedButton(onRetake, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_retake), color = Color.White) }
                if (video) OutlinedButton(making::edit, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cam_edit_action), color = Color.White)
                } else FilterButton(making, effects) { effects = !effects }
                Button(making::use, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (video) R.string.common_save else R.string.cam_use))
                }
            }
        }
    }
}

/** Apre e chiude la striscia dei filtri; col suo nome quello che c'è. */
@Composable
internal fun FilterButton(making: CameraMaking, open: Boolean, toggle: () -> Unit) = OutlinedButton(toggle, Modifier.heightIn(min = 48.dp),
    colors = ButtonDefaults.outlinedButtonColors(if (open) Color.White.copy(alpha = .2f) else Color.Transparent)) {
    Text(filterName(making.photoFilter, R.string.cam_effects), color = Color.White)
}

/** La striscia, se è aperta, e l'interruttore per tenere anche la foto senza filtro. */
@Composable
internal fun FilterChoice(making: CameraMaking, file: File?, open: Boolean, modifier: Modifier = Modifier, scrolls: Boolean = true) =
    Column(if (scrolls) modifier.verticalScroll(rememberScrollState()) else modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    if (open && file != null) {
        val picture by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { Photos.small(file, 256) }.getOrNull() } }
        StillStrip(making.photoFilter, picture, false, making::changeFilter)
    }
    if (making.offersPlain) SwitchRow(stringResource(R.string.cam_keep_plain), null, making.keepPlain, Modifier.widthIn(max = 432.dp).padding(horizontal = 8.dp), making::keepPlain)
}

/** Che cosa tenere della ripresa: il documento con tutte le tracce o un MP4 solo. */
@Composable
private fun ResultChoice(making: CameraMaking, modifier: Modifier) = Column(modifier.widthIn(max = 560.dp).fillMaxWidth().padding(bottom = 8.dp)
    .verticalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(8.dp)) {
    for ((result, title, detail) in listOf(
        Triple(VideoResult.CASADOC, R.string.videodoc_name, R.string.videodoc_name_detail),
        Triple(VideoResult.SIMPLE, R.string.cam_simple_video, R.string.videodoc_simple_detail),
    )) {
        val on = making.videoResult == result
        Surface(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { making.videoResult = result }, MaterialTheme.shapes.medium,
            Color.White.copy(alpha = if (on) .18f else .08f), Color.White, border = BorderStroke(if (on) 2.dp else 1.dp, Color.White.copy(alpha = if (on) 1f else .3f))) {
            Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RadioButton(on, null, colors = RadioButtonDefaults.colors(Color.White, Color.White.copy(alpha = .7f)))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .85f))
                }
            }
        }
    }
}

@Composable
private fun PhotoStill(making: CameraMaking, file: File) {
    val picture by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { Photos.small(file, 1600) }.getOrNull() }
    }
    val filter = making.photoFilter?.takeIf { it.visible }
    // col filtro tutto intero, e l'intensità è quanto copre la foto com'è: così il cursore non rifà niente
    val filtered by produceState<Pair<Any, Bitmap>?>(null, picture, filter?.mood) {
        value = null
        val from = picture ?: return@produceState
        val full = filter?.takeIf { it.mood != null }?.copy(strength = 1f) ?: return@produceState
        value = full.mood!! to withContext(Dispatchers.Default) {
            val pixels = IntArray(from.width * from.height).also { from.readable().getPixels(it, 0, from.width, 0, 0, from.width, from.height) }
            ColorTable(Grade.cube(full.grade), Grade.side(full.grade)).apply(pixels)
            Bitmap.createBitmap(pixels, from.width, from.height, Bitmap.Config.ARGB_8888)
        }
    }
    val label = stringResource(R.string.cam_photo_preview)
    picture?.let { bitmap ->
        val ratio = making.photoFormat.ratio(bitmap.width >= bitmap.height)
        val ready = filtered?.takeIf { it.first == filter?.mood }?.second
        Box(Modifier.aspectRatio(ratio).graphicsLayer { if (making.seriesMirror) scaleX = -1f }) {
            Image(bitmap.asImageBitmap(), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                colorFilter = filter?.takeIf { ready == null }?.let { ColorFilter.colorMatrix(ColorMatrix(it.matrix())) })
            if (ready != null) Image(ready.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = filter!!.strength)
        }
    }
}

@Composable
private fun VideoStill(project: VideoProject) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val preview = remember(project) { MontagePreview(context, Sources(context), scope) }
    LaunchedEffect(preview) { preview.show(project, 0, emptySet()) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    val (width, height) = preview.size
    val modifier = Modifier.aspectRatio(width.toFloat() / height)
    if (preview.broken) CaptureThumbnail(project.clips.first().file, 960, modifier, ContentScale.Fit)
    else AndroidView({ SurfaceView(it).also(preview::attach) }, modifier, onRelease = preview::detach)
}

@Composable
internal fun CaptureThumbnail(file: File, side: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop, filter: CameraFilter? = null) {
    val context = LocalContext.current.applicationContext
    val picture by produceState<Bitmap?>(null, file, side) {
        value = withContext(Dispatchers.IO) { Thumbnails.make(context, file, side) }
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale,
            colorFilter = filter?.takeIf { it.visible }?.let { f -> ColorFilter.colorMatrix(ColorMatrix(f.matrix())) }) }
    }
}
