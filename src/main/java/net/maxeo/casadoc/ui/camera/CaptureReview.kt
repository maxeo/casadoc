package net.maxeo.casadoc.ui.camera

import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.CameraRequest
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.studio.MontagePreview
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.VideoProject
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CaptureReview(making: CameraMaking, request: CameraRequest) {
    LightSystemIcons()
    BackHandler(onBack = making::cancel)
    val video = request.target is CameraTarget.Video
    val clip = making.review
    var effects by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
        Column(Modifier.safeDrawingPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
                if (video && clip != null) VideoStill(clip)
                else if (!video) PhotoStill(making, request.file)
            }
            if (video && clip != null) {
                Text(longClock(clip.length / 1_000_000.0), Modifier.padding(vertical = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
            }
            if (making.finishing) {
                Text(stringResource(R.string.cam_saving))
                val bar = Modifier.widthIn(max = 432.dp).fillMaxWidth()
                if (making.canCancelFinish) {
                    LinearProgressIndicator({ making.progress }, bar)
                    TextButton(making::cancel, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) }
                } else LinearProgressIndicator(bar)
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                OutlinedButton(making::retake, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cam_retake), color = Color.White) }
                if (video) OutlinedButton(making::edit, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cam_edit_action), color = Color.White)
                } else OutlinedButton({ effects = true }, Modifier.heightIn(min = 48.dp)) {
                    Text(effectName(making.photoEffect, R.string.cam_effects), color = Color.White)
                }
                Button(making::use, Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (video) R.string.cam_simple_video else R.string.cam_use))
                }
            }
        }
    }
    if (effects) PhotoEffects(making.photoEffect, { effects = false }, making::changeEffect)
}

@Composable
private fun PhotoStill(making: CameraMaking, file: File) {
    val picture by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { Photos.small(file, 1600) }.getOrNull() }
    }
    val label = stringResource(R.string.cam_photo_preview)
    picture?.let { bitmap ->
        val ratio = making.photoFormat.ratio(bitmap.width >= bitmap.height)
        Image(bitmap.asImageBitmap(), label, Modifier.aspectRatio(ratio), contentScale = ContentScale.Crop,
            colorFilter = making.photoEffect?.let { ColorFilter.colorMatrix(ColorMatrix(EffectColors.matrix(it))) })
    }
}

@Composable
private fun VideoStill(project: VideoProject) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val preview = remember(project) { MontagePreview(context, Sources(context), scope, project.clips.any { it.second != null }) }
    LaunchedEffect(preview) { preview.show(project, 0, emptySet()) }
    DisposableEffect(preview) { onDispose { preview.release() } }
    val (width, height) = preview.size
    val modifier = Modifier.aspectRatio(width.toFloat() / height)
    if (preview.broken) CaptureThumbnail(project.clips.first().file, 960, modifier, ContentScale.Fit)
    else AndroidView({ SurfaceView(it).also(preview::attach) }, modifier, onRelease = preview::detach)
}

@Composable
internal fun CaptureThumbnail(file: File, side: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current.applicationContext
    val picture by produceState<Bitmap?>(null, file, side) {
        value = withContext(Dispatchers.IO) { Thumbnails.make(context, file, side) }
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = scale) }
    }
}
