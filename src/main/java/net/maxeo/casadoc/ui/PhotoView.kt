package net.maxeo.casadoc.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.photo.Photo
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.PhotoException
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** Una foto aperta, o perché non si apre. */
private class OpenedPhoto(val photo: Photo?, val problem: String?)

/** Una foto di qualunque formato; con le barre in vista, in basso i suoi comandi: gira, pagine, video della foto in movimento. Girare cambia solo la vista: [onTurned] la salva così, passando dal ritocco. [onOpened] riceve la foto quando è aperta, null quando non lo è. */
@Composable
fun PhotoPage(file: Content, title: String, current: Boolean, bars: Boolean, onZoomed: (Boolean) -> Unit, onTurned: ((Int) -> Unit)? = null, onOpened: (Photo?) -> Unit = {}, onTap: () -> Unit) {
    var page by rememberSaveable(file) { mutableIntStateOf(0) }
    val opened = rememberPhoto(file, page)
    val photo = opened?.photo
    LaunchedEffect(photo) { onOpened(photo) }
    val state = remember(file) { ZoomState() }
    if (photo != null) state.shape = Size(photo.width.toFloat(), photo.height.toFloat())
    val details = remember(photo) { photo?.region?.let { Details(it) } }
    var frame by remember { mutableIntStateOf(0) }
    if (details != null && current) LaunchedEffect(details) { details.follow(state) }
    if (photo?.drawable != null) Animated(photo.drawable, current) { frame++ }
    if (photo != null && photo.bright && current) BrightWindow()

    ZoomBox(state, title, current, onZoomed, { onTap() }, {
        if (photo != null) {
            frame   // un fotogramma nuovo ridisegna
            drawPhoto(photo, state, details)
        }
    }) {
        if (opened == null) CircularProgressIndicator(color = Color.White)
        else if (opened.problem != null) Text(opened.problem, Modifier.padding(32.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        if (bars && photo != null) PhotoBar(file, title, photo, page, { page = it }, state::rotate, onTurned?.takeIf { state.quarters % 4 != 0 && photo.pages == 1 && photo.drawable == null }?.let { { it(state.quarters % 4) } }, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun rememberPhoto(file: Content, page: Int): OpenedPhoto? {
    var opened by remember(file) { mutableStateOf<OpenedPhoto?>(null) }
    val context = LocalContext.current.applicationContext
    val key = file.file?.lastModified()
    LaunchedEffect(file, page, key) {
        opened = null
        var fresh: Photo? = null
        try {
            withContext(Dispatchers.IO) {
                try {
                    fresh = Photos.open(file, context, page)
                } catch (e: PhotoException) {
                    opened = OpenedPhoto(null, e.message)
                }
            }
            fresh?.let { opened = OpenedPhoto(it, null) }
            fresh = null
        } finally {
            // chiusa la schermata mentre si leggeva
            fresh?.close()
        }
    }
    val shown = opened
    DisposableEffect(shown) { onDispose { shown?.photo?.close() } }
    return shown
}

@Composable
private fun PhotoBar(file: Content, title: String, photo: Photo, page: Int, onPage: (Int) -> Unit, onRotate: () -> Unit, onKeep: (() -> Unit)?, modifier: Modifier) {
    var playing by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Row(modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).navigationBarsPadding().padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text(if (failed) stringResource(R.string.photo_motion_unreadable) else photo.note?.toString() ?: "${photo.width} × ${photo.height}", Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.labelLarge)
            if (photo.pages > 1) {
                IconAction(Icons.Left, stringResource(R.string.audio_page_previous), enabled = page > 0) { onPage(page - 1) }
                Text(stringResource(R.string.common_position, page + 1, photo.pages), style = MaterialTheme.typography.labelLarge)
                IconAction(Icons.Right, stringResource(R.string.audio_page_next), enabled = page < photo.pages - 1) { onPage(page + 1) }
            }
            if (photo.motion != null && file.leavesTraces) IconAction(Icons.Play, stringResource(R.string.common_play)) {
                scope.launch {
                    val own = withContext(Dispatchers.IO) { WorkFiles.fresh("motion") }
                    try {
                        playing = withContext(Dispatchers.IO) {
                            val target = File(own, "${file.name.substringBeforeLast('.').take(60)}.mp4")
                            try {
                                photo.motion.extract(file, target)
                                target
                            } catch (e: IOException) {
                                null
                            }
                        }
                        failed = playing == null
                    } finally {
                        // rovinato, o intanto si è chiusa la foto
                        if (playing == null) withContext(Dispatchers.IO + NonCancellable) { own.deleteRecursively() }
                    }
                }
            }
            if (onKeep != null) TextButton(onKeep, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(stringResource(R.string.photo_keep_turned)) }
            IconAction(Icons.Rotate, stringResource(R.string.photo_rotate), onClick = onRotate)
        }
    }
    playing?.let { video ->
        val close = { playing = null }
        // anche se la schermata si rifà o si chiude da sola
        DisposableEffect(video) { onDispose { video.parentFile?.deleteRecursively() } }
        val item = remember(video) { ManifestItem("motion", video.name, title, JsonObject()) }
        Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            MediaViewer(listOf(item), mapOf(item.id to FileKind.VIDEO), item.id, { video.content() }, { emptyList() }, {}, close)
        }
    }
}

/** Fa muovere il disegno finché è quello che si guarda. */
@Composable
private fun Animated(drawable: Drawable, current: Boolean, onFrame: () -> Unit) {
    DisposableEffect(drawable, current) {
        val main = Handler(Looper.getMainLooper())
        drawable.callback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) = onFrame()
            override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) {
                main.postAtTime(what, who, at)
            }
            override fun unscheduleDrawable(who: Drawable, what: Runnable) = main.removeCallbacks(what, who)
        }
        if (current) (drawable as? Animatable)?.start()
        onDispose {
            (drawable as? Animatable)?.stop()
            drawable.callback = null
        }
    }
}

/** Le foto Ultra HDR vogliono la finestra in modo HDR; solo mentre si guardano, perché consuma. */
@Composable
private fun BrightWindow() {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        window?.colorMode = ActivityInfo.COLOR_MODE_HDR
        onDispose { window?.colorMode = ActivityInfo.COLOR_MODE_DEFAULT }
    }
}

// ---------------------------------------------------------------- disegno

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
// da Android 10 un Paint nuovo ammorbidisce già
private val sharp = Paint().apply { isFilterBitmap = false }

private fun DrawScope.drawPhoto(photo: Photo, state: ZoomState, details: Details?) {
    val zoom = state.scale * state.fit
    val whole = RectF(0f, 0f, photo.width.toFloat(), photo.height.toFloat())
    if (photo.drawable != null || photo.bitmap.hasAlpha()) chequer(state)
    drawIntoCanvas {
        val canvas = it.nativeCanvas
        if (photo.drawable != null) {
            photo.drawable.setBounds(0, 0, photo.width, photo.height)
            photo.drawable.draw(canvas)
        } else {
            // un'icona ingrandita molto resta a quadretti netti
            canvas.drawBitmap(photo.bitmap, null, whole, if (zoom >= 4) sharp else smooth)
            details?.draw(canvas, zoom)
        }
    }
}

/** Quadretti grigi dietro ciò che è trasparente, grandi uguali a ogni ingrandimento: sul nero un disegno nero non si vedrebbe. */
private fun DrawScope.chequer(state: ZoomState) {
    val step = 12.dp.toPx() / (state.scale * state.fit)
    // una trama sola ripetuta: a disegnarli uno per uno, su un'immagine che si muove, il telefono non ci sta dietro
    chequers.shader.setLocalMatrix(Matrix().apply { setScale(step, step) })
    drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, state.shape.width, state.shape.height, chequers) }
}

private val chequers = Paint().apply {
    isFilterBitmap = false
    val light = 0xFFF6F6F6.toInt()
    val dark = 0xFFDADADA.toInt()
    shader = BitmapShader(Bitmap.createBitmap(intArrayOf(light, dark, dark, light), 2, 2, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}

/** La parte dell'immagine che si vede, in punti suoi. */
private fun ZoomState.visible(): RectF {
    val zoom = scale * fit
    val (w, h) = if (quarters % 2 == 0) size.width / zoom to size.height / zoom else size.height / zoom to size.width / zoom
    val o = offset / zoom
    val back = when (quarters) { 1 -> Offset(o.y, -o.x); 2 -> -o; 3 -> Offset(-o.y, o.x); else -> o }
    val center = Offset(shape.width / 2, shape.height / 2) - back
    return RectF(max(0f, center.x - w / 2), max(0f, center.y - h / 2), min(shape.width, center.x + w / 2), min(shape.height, center.y + h / 2))
}

/** I riquadri a piena risoluzione della zona che si guarda, sopra l'immagine intera: arrivano uno alla volta e i lontani si buttano. */
private class Details(private val region: net.maxeo.casadoc.photo.PhotoRegion) {
    private data class Tile(val sample: Int, val column: Int, val row: Int)

    private val ready = mutableStateMapOf<Tile, Bitmap>()

    private fun area(t: Tile) = (SIDE * t.sample).let { s -> Rect(t.column * s, t.row * s, min(region.width, (t.column + 1) * s), min(region.height, (t.row + 1) * s)) }

    /** Tiene pronti i riquadri che servono mentre ci si muove. */
    suspend fun follow(state: ZoomState) = snapshotFlow { needed(state) }.collectLatest { tiles ->
        if (tiles.isEmpty()) {
            ready.clear()
            return@collectLatest
        }
        // quelli di un altro ingrandimento restano sotto finché non ci sono tutti i nuovi
        for (t in tiles) if (t !in ready) {
            val b = withContext(Dispatchers.IO) { region.read(area(t), t.sample) } ?: continue
            ready[t] = b
            if (ready.size > KEPT) ready.keys.filter { it !in tiles }.take(ready.size - KEPT).forEach(ready::remove)
        }
        ready.keys.filter { it.sample != tiles[0].sample }.forEach(ready::remove)
    }

    private fun needed(state: ZoomState): List<Tile> {
        val zoom = state.scale * state.fit
        // l'immagine intera ne ha già abbastanza
        if (state.scale < 1.05f) return emptyList()
        var sample = 1
        while (sample * 2 * zoom <= 1) sample *= 2
        val side = SIDE * sample
        val v = state.visible()
        val center = Offset(v.centerX() / side - 0.5f, v.centerY() / side - 0.5f)
        return buildList {
            for (row in (v.top / side).toInt()..((v.bottom - 1) / side).toInt()) for (column in (v.left / side).toInt()..((v.right - 1) / side).toInt()) add(Tile(sample, column, row))
        }.sortedBy { (Offset(it.column.toFloat(), it.row.toFloat()) - center).getDistanceSquared() }
    }

    fun draw(canvas: android.graphics.Canvas, zoom: Float) {
        for ((t, b) in ready.entries.sortedByDescending { it.key.sample }) canvas.drawBitmap(b, null, area(t), if (zoom >= 4) sharp else smooth)
    }

    private companion object {
        const val SIDE = 768
        const val KEPT = 40
    }
}
