package net.maxeo.casadoc.ui.code

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.camera.FrameCamera
import net.maxeo.casadoc.camera.Lens
import net.maxeo.casadoc.camera.recordingRotation
import net.maxeo.casadoc.code.CodeReader
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.code.Gathering
import net.maxeo.casadoc.code.Gray
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.camera.Preview
import net.maxeo.casadoc.ui.camera.displayDegrees

/** L'immagine in grigio come bitmap, da mostrare. */
private fun Gray.picture(): Bitmap {
    val pixels = IntArray(width * height) { 0xff000000.toInt() or ((luma[it].toInt() and 0xff) * 0x010101) }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

// il punto segue l'immagine che gira di [quarters] quarti in senso orario
private fun FoundCode.turned(quarters: Int) = when (quarters) {
    1 -> copy(x = 1 - y, y = x)
    2 -> copy(x = 1 - x, y = 1 - y)
    3 -> copy(x = y, y = 1 - x)
    else -> this
}

/**
 * L'anteprima che legge da sola i codici inquadrati: [found] arriva una volta, con il fotogramma dritto e i codici che contiene. Chi la usa
 * ha già il permesso della fotocamera. Quelli che non sono [wanted] si saltano, e si continua a guardare.
 */
@Composable
internal fun CodeCamera(@Suppress("UNUSED_PARAMETER") reserved: Reserved, lens: Lens, manager: CameraManager, zoom: Float, torch: Boolean, modifier: Modifier, failed: () -> Unit,
    wanted: (FoundCode) -> Boolean = { true }, found: (Bitmap, List<FoundCode>) -> Unit) {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val degrees = displayDegrees()
    val turn by rememberUpdatedState(recordingRotation(lens.orientation, degrees, lens.front) / 90)
    val report by rememberUpdatedState(found)
    val broken by rememberUpdatedState(failed)
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var camera by remember { mutableStateOf<FrameCamera?>(null) }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(resumed, texture, lens) {
        val surface = texture
        if (!resumed || surface == null) return@DisposableEffect onDispose {}
        val main = Handler(Looper.getMainLooper())
        val gathering = Gathering()
        var count = 0
        var done = false
        val opened = FrameCamera(manager, frame = { luma, width, height ->
            if (!done) {
                val image = Gray(width, height, luma)
                gathering.add(CodeReader.read(image, turn = count++).filter(wanted))?.let { codes ->
                    done = true
                    val quarters = turn
                    val picture = image.turned(quarters).picture()
                    main.post { report(picture, codes.map { it.turned(quarters) }) }
                }
            }
        }, failed = { main.post { broken() } })
        opened.open(lens, surface)
        camera = opened
        onDispose {
            done = true
            camera = null
            opened.close()
        }
    }
    LaunchedEffect(camera, zoom, torch) { camera?.set(zoom, torch) }
    Box(modifier.background(Color.Black).clipToBounds()) {
        AndroidView(factory = { context -> Preview(context) { texture = it } }, update = { it.show(lens, degrees, null, false, null, null) })
    }
}
