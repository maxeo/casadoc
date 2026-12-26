package net.maxeo.casadoc.ui.camera

import android.content.Context
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Lens
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** Anche girando il telefono di 180° la rotazione cambia, ma le misure restano uguali. */
@Composable
private fun displayDegrees(): Int {
    val view = LocalView.current
    var degrees by remember(view) { mutableStateOf(0) }
    DisposableEffect(view) {
        val manager = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            override fun onDisplayChanged(id: Int) { degrees = (view.display?.rotation ?: 0) * 90 }
        }
        listener.onDisplayChanged(0)
        manager.registerDisplayListener(listener, null)
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    return degrees
}

private class Preview(context: Context, attach: (SurfaceTexture?) -> Unit) : TextureView(context) {
    private var lens: Lens? = null
    private var degrees = 0
    private var effect: EffectKind? = null

    init {
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                transform()
                attach(texture)
            }
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                attach(null)
                return true
            }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                lens?.let { texture.setDefaultBufferSize(it.previewWidth, it.previewHeight) }
                transform()
            }
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
        }
    }

    fun show(camera: Lens?, rotation: Int, kind: EffectKind?) {
        if (lens != camera || degrees != rotation) {
            lens = camera
            degrees = rotation
            transform()
        }
        if (kind == effect) return
        effect = kind
        setLayerPaint(kind?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(EffectColors.matrix(it)) } })
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = EffectColors.BLUR_RADIUS
            setRenderEffect(if (kind == EffectKind.BLUR) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null)
        }
    }

    private fun transform() {
        val camera = lens ?: return
        if (width <= 0 || height <= 0) return
        // TextureView applica già la rotazione del sensore e lo specchio della frontale.
        // Ripristiniamo le proporzioni, poi ruotiamo attorno al centro dello schermo.
        val upright = camera.orientation % 180 == 0
        val w = if (upright) camera.previewWidth else camera.previewHeight
        val h = if (upright) camera.previewHeight else camera.previewWidth
        val turn = degrees % 180 != 0
        val scale = maxOf(width.toFloat() / (if (turn) h else w), height.toFloat() / (if (turn) w else h))
        setTransform(Matrix().apply {
            setScale(w * scale / width, h * scale / height, width / 2f, height / 2f)
            postRotate(-degrees.toFloat(), width / 2f, height / 2f)
        })
    }

    fun sensorPoint(point: Offset): Offset {
        val camera = lens ?: return Offset(.5f, .5f)
        val xy = floatArrayOf(point.x, point.y)
        val inverse = Matrix()
        getTransform(Matrix()).invert(inverse)
        inverse.mapPoints(xy)
        val x = (xy[0] / width).coerceIn(0f, 1f)
        val y = (xy[1] / height).coerceIn(0f, 1f)
        val u = if (camera.front) 1 - x else x
        return when (camera.orientation) {
            90 -> Offset(y, 1 - u)
            180 -> Offset(1 - u, 1 - y)
            270 -> Offset(1 - y, u)
            else -> Offset(u, y)
        }
    }
}

@Composable
internal fun Viewfinder(c: CameraController, views: Array<TextureView?>) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val degrees = displayDegrees()
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val wide = width > height
    val dual = c.pair != null
    val layout = if (dual) c.layout else PairLayout.FIRST
    val first = if (dual && c.swapped) 1 else 0
    val insetWidth = minOf(if (wide) 150.dp else 104.dp, maxWidth * .32f)
    val insetHeight = minOf(if (wide) 104.dp else 150.dp, maxHeight * .28f)
    val border = RoundedCornerShape(14.dp)

    // L'ordine di composizione non cambia mai: anche con una sola immagine in vista
    // l'altra superficie resta connessa alla sua sessione.
    for (index in 0..(if (c.photo) 0 else 1)) {
        val primary = index == first
        val inset = layout == PairLayout.INSET && !primary
        val hidden = if (primary) layout == PairLayout.SECOND else layout == PairLayout.FIRST
        val frame = when {
            c.photo -> Modifier.align(Alignment.Center)
                .aspectRatio(c.format.ratio((c.lenses.firstOrNull()?.orientation ?: 90) % 180 == degrees % 180))
                .clip(RoundedCornerShape(0.dp))
            inset -> Modifier.offset {
                IntOffset((width * c.x - insetWidth.toPx() / 2).roundToInt(), (height * c.y - insetHeight.toPx() / 2).roundToInt())
            }.size(insetWidth, insetHeight).clip(border).border(2.dp, Color.White, border)
            layout == PairLayout.HALVES -> if (wide) {
                Modifier.offset(x = if (primary) 0.dp else maxWidth / 2).size(maxWidth / 2, maxHeight)
            } else {
                Modifier.offset(y = if (primary) 0.dp else maxHeight / 2).size(maxWidth, maxHeight / 2)
            }
            else -> Modifier.fillMaxSize()
        }
        val gestures = when {
            hidden -> Modifier
            inset -> {
                val swap = stringResource(R.string.cam_swap)
                Modifier.semantics { contentDescription = swap }.clickable(role = Role.Button) { c.swapped = !c.swapped }
                    .pointerInput(width, height) {
                        detectDragGestures(onDragEnd = {
                            listOf(.22f, .50f, .78f).firstOrNull { abs(c.x - it) < .09f }?.let { c.x = it }
                        }) { change, delta ->
                            change.consume()
                            c.x = (c.x + delta.x / width).coerceIn(.20f, .80f)
                            c.y = (c.y + delta.y / height).coerceIn(.21f, .55f)
                        }
                    }
            }
            else -> Modifier
        }
        val layer = if (hidden) -1f else if (inset) 1f else 0f

        var mark by remember(degrees, layout, first, c.lenses.getOrNull(index)) { mutableStateOf<Offset?>(null) }
        LaunchedEffect(mark, c.locked) {
            if (!c.locked && mark != null) {
                delay(1100)
                mark = null
            }
        }
        Box(Modifier.zIndex(layer).then(frame).background(Color.Black)) {
            AndroidView(
                factory = { context -> Preview(context) { c.surface(index, it) }.also { views[index] = it } },
                modifier = Modifier.fillMaxSize(),
                update = { it.show(c.lenses.getOrNull(index), degrees, c.effect) },
            )
            val touch = if (hidden || inset) gestures else Modifier
                .pointerInput(c, index) {
                    detectTapGestures { point ->
                        if (c.locked) return@detectTapGestures
                        (views[index] as? Preview)?.sensorPoint(point)?.let { c.focus(index, it.x, it.y) }
                        mark = point
                    }
                }
                .pointerInput(c) { detectTransformGestures { _, _, factor, _ -> if (factor != 1f) c.pinch(factor) } }
            Box(Modifier.fillMaxSize().then(touch))
            if (c.photo && c.grid) Canvas(Modifier.fillMaxSize()) {
                for (i in 1..2) {
                    val x = size.width * i / 3
                    val y = size.height * i / 3
                    val line = Color.White.copy(alpha = .55f)
                    drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
            }
            if (!hidden && !inset && (mark != null || c.locked)) {
                val side = with(LocalDensity.current) { 78.dp.toPx() }
                Box(Modifier.align(Alignment.Center).offset {
                    val point = mark ?: return@offset IntOffset.Zero
                    val preview = views[index]
                    val w = if (c.photo) preview?.width ?: width else if (layout == PairLayout.HALVES && wide) width / 2 else width
                    val h = if (c.photo) preview?.height ?: height else if (layout == PairLayout.HALVES && !wide) height / 2 else height
                    IntOffset((point.x.coerceIn(side / 2, maxOf(side / 2, w - side / 2)) - w / 2).roundToInt(),
                        (point.y.coerceIn(side / 2, maxOf(side / 2, h - side / 2)) - h / 2).roundToInt())
                }.size(78.dp).border(2.dp, Color(0xFFFBE3B0), RoundedCornerShape(10.dp)))
            }
        }
    }
}
