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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Lens
import net.maxeo.casadoc.camera.recordingRotation
import net.maxeo.casadoc.ui.pairTouches
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairTarget
import net.maxeo.casadoc.video.drag
import net.maxeo.casadoc.video.target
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
    private var dual = false
    private var crop: PairRect? = null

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
                transform()
            }
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
        }
    }

    fun show(camera: Lens?, rotation: Int, kind: EffectKind?, paired: Boolean, window: PairRect?) {
        if (lens != camera || degrees != rotation || dual != paired || crop != window) {
            lens = camera
            degrees = rotation
            dual = paired
            crop = window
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
        val horizontal = width.toFloat() / (if (turn) h else w)
        val vertical = height.toFloat() / (if (turn) w else h)
        val scale = if (dual) minOf(horizontal, vertical) else maxOf(horizontal, vertical)
        setTransform(Matrix().apply {
            setScale(w * scale / width, h * scale / height, width / 2f, height / 2f)
            postRotate(-degrees.toFloat(), width / 2f, height / 2f)
            if (dual && camera.front) postScale(-1f, 1f, width / 2f, height / 2f)
            crop?.let { window ->
                val sourceWidth = (if (turn) h else w) * scale
                val sourceHeight = (if (turn) w else h) * scale
                postTranslate((.5f - window.x) * sourceWidth, (.5f - window.y) * sourceHeight)
                postScale(width / (sourceWidth * window.width), height / (sourceHeight * window.height), width / 2f, height / 2f)
            }
        })
    }

    fun sensorPoint(point: Offset): Offset {
        val camera = lens ?: return Offset(.5f, .5f)
        if (width <= 0 || height <= 0) return Offset(.5f, .5f)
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
internal fun Viewfinder(c: CameraController, views: Array<TextureView?>, controls: @Composable BoxScope.() -> Unit = {}) {
    val degrees = c.recordingDegrees ?: displayDegrees()
    // la foto si vede nel formato in cui uscirà, il video riempie lo schermo
    val room = if (c.photo) Modifier.aspectRatio(c.format.ratio((c.lenses.firstOrNull()?.orientation ?: 90) % 180 == degrees % 180)).clip(RectangleShape)
        else Modifier.fillMaxSize()
    BoxWithConstraints(room) {
        val dual = c.pair != null
        val look = if (dual) c.look else PairLook(layout = PairLayout.FIRST)
        val frameAspect = c.lenses.firstOrNull()?.recordingAspect(degrees) ?: (16f / 9)
        val geometry = PairGeometry(frameAspect)
        val viewport = if (dual && constraints.maxHeight > 0) PairGeometry(constraints.maxWidth.toFloat() / constraints.maxHeight).fit(frameAspect)
            else PairRect.FULL
        val frameLeft = maxWidth * viewport.left
        val frameTop = maxHeight * viewport.top
        val frameWidth = maxWidth * viewport.width
        val frameHeight = maxHeight * viewport.height
        val lenses = c.lenses
        fun aspect(index: Int) = lenses.getOrNull(index)?.recordingAspect(degrees) ?: frameAspect
        var mark by remember(degrees, look.layout, look.swapped, lenses) { mutableStateOf<Pair<Int, PairPoint>?>(null) }
        LaunchedEffect(mark, c.locked) {
            if (!c.locked && mark != null) {
                delay(1100)
                mark = null
            }
        }

        val touches = Modifier.pairTouches(
            viewport = viewport,
            hit = { geometry.target(look, it) },
            tap = { target, p ->
                when (target) {
                    PairTarget.Inset -> c.flip()
                    is PairTarget.Shot -> if (!c.locked) {
                        val rect = geometry.slot(look, target.index)
                        val view = views[target.index] as? Preview
                        if (rect != null && view != null) {
                            val local = PairPoint((p.x - rect.left) / rect.width, (p.y - rect.top) / rect.height)
                            val sensor = view.sensorPoint(Offset(local.x * view.width, local.y * view.height))
                            c.focus(target.index, sensor.x, sensor.y)
                            mark = target.index to local
                        }
                    }
                }
            },
            drag = { target, dx, dy, zoom, multiple ->
                if (look.layout == PairLayout.FIRST || look.layout == PairLayout.SECOND) {
                    if (zoom != 1f) c.pinch(zoom)
                } else {
                    c.changeLook(geometry.drag(c.look, target, ::aspect, dx, dy, zoom, multiple))
                }
            },
            fingers = { c.arranging = dual && it },
        )

        Box(Modifier.fillMaxSize().then(touches)) {
            Box(Modifier.absoluteOffset(frameLeft, frameTop).size(frameWidth, frameHeight)) {
                // L'ordine di composizione non cambia: le due superfici restano connesse anche quando una è nascosta.
                for (index in 0..(if (c.photo) 0 else 1)) {
                    val slot = geometry.slot(look, index)
                    val rect = slot ?: PairRect.FULL
                    val inset = slot != null && look.layout == PairLayout.INSET && rect != PairRect.FULL
                    val shape = RoundedCornerShape((geometry.radius(look) * 50).roundToInt())
                    val framing = look.framing(index)
                    val crop = if (dual && (rect != PairRect.FULL || framing != Framing())) geometry.window(rect, aspect(index), framing) else null
                    val swap = stringResource(R.string.cam_swap)
                    val ink = if (look.border == PairBorder.ACCENT) Color(PairLook.ACCENT) else Color.White
                    val stroke = minOf(frameWidth, frameHeight) * (4f / c.quality.height)
                    val surround = if (inset) Modifier.clip(shape)
                        .then(if (look.border != PairBorder.NONE) Modifier.border(stroke, ink, shape) else Modifier)
                        .semantics { role = Role.Button; contentDescription = swap; onClick { c.flip(); true } } else Modifier
                    val layer = if (slot == null) -1f else if (inset) 1f else 0f
                    Box(Modifier.zIndex(layer).absoluteOffset(frameWidth * rect.left, frameHeight * rect.top)
                        .size(frameWidth * rect.width, frameHeight * rect.height).then(surround).background(Color.Black)) {
                        AndroidView(
                            factory = { context -> Preview(context) { c.surface(index, it) }.also { views[index] = it } },
                            modifier = Modifier.fillMaxSize(),
                            update = { it.show(lenses.getOrNull(index), degrees, c.effect, dual, crop) },
                        )
                        val point = mark?.takeIf { it.first == index }?.second
                        if (slot != null && !inset && (point != null || c.locked)) {
                            val w = frameWidth * rect.width
                            val h = frameHeight * rect.height
                            val side = minOf(78.dp, w, h)
                            val left = (w * (point?.x ?: .5f) - side / 2).coerceIn(0.dp, w - side)
                            val top = (h * (point?.y ?: .5f) - side / 2).coerceIn(0.dp, h - side)
                            Box(Modifier.absoluteOffset(left, top).size(side).border(2.dp, Color(0xFFFBE3B0), RoundedCornerShape(10.dp)))
                        }
                    }
                }
                if (c.photo && c.grid) Canvas(Modifier.fillMaxSize()) {
                    for (i in 1..2) {
                        val x = size.width * i / 3
                        val y = size.height * i / 3
                        val line = Color.White.copy(alpha = .55f)
                        drawLine(line, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                }
            }
            controls()
        }
    }
}

private fun Lens.recordingAspect(degrees: Int) =
    if (recordingRotation(orientation, degrees, front) % 180 == 0) 16f / 9 else 9f / 16
