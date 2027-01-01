package net.maxeo.casadoc.ui.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.CameraFilter
import net.maxeo.casadoc.camera.Lens
import net.maxeo.casadoc.camera.recordingRotation
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.ui.PairDivider
import net.maxeo.casadoc.ui.pairTouches
import net.maxeo.casadoc.video.ColorTuning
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

/** Anche girando il telefono di 180° la rotazione cambia, ma le misure restano uguali. */
@Composable
internal fun displayDegrees(): Int {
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

/** Come uscirà una pagina, coi soli colori: le ombre si tolgono solo sulla foto scattata. */
private fun pageColors(look: Appearance): FloatArray? = when (look) {
    Appearance.ORIGINAL -> null
    Appearance.DOCUMENT -> EffectColors.matrix(ColorTuning(brightness = .2f, contrast = .2f))
    Appearance.GREY -> EffectColors.matrix(ColorTuning(brightness = .2f, contrast = .2f, saturation = -1f))
    Appearance.BLACK_WHITE -> EffectColors.matrix(ColorTuning(brightness = .2f, contrast = 1f, saturation = -1f))
    Appearance.VIVID -> EffectColors.matrix(ColorTuning(brightness = .2f, contrast = .2f, saturation = .6f))
}

internal class Preview(context: Context, attach: (SurfaceTexture?) -> Unit) : TextureView(context) {
    private var lens: Lens? = null
    private var degrees = 0
    private var filter: CameraFilter? = null
    private var live: RenderEffect? = null
    private var apart = false
    private var page: Appearance? = null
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

    /**
     * [shader] è [chosen] come lo fa [LiveShader], se si può: se no se ne vedono i colori più vicini. Con [sampled] [frame] deve dare l'immagine senza
     * filtro, e i colori messi sul livello della vista ci finirebbero dentro: allora si mettono sopra di lei, che costa un disegno in più.
     */
    fun show(camera: Lens?, rotation: Int, chosen: CameraFilter?, paired: Boolean, window: PairRect?, look: Appearance?, shader: RenderEffect? = null,
        sampled: Boolean = false) {
        if (lens != camera || degrees != rotation || dual != paired || crop != window) {
            lens = camera
            degrees = rotation
            dual = paired
            crop = window
            transform()
        }
        if (chosen == filter && look == page && shader === live && sampled == apart) return
        filter = chosen
        page = look
        live = shader
        apart = sampled
        val colors = look?.let(::pageColors) ?: chosen?.takeIf { it.visible && shader == null }?.matrix()
        val tint = colors?.let(::ColorMatrixColorFilter)
        val paint = tint?.let { Paint().apply { colorFilter = it } }
        setLayerPaint(paint.takeIf { !sampled })
        val above = parent as? Tinted
        above?.setLayerType(if (sampled && paint != null) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, paint.takeIf { sampled })
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = if (chosen?.kind == EffectKind.BLUR) EffectColors.BLUR_RADIUS * chosen.strength else 0f
            setRenderEffect(shader ?: if (radius > 0) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                else tint?.takeIf { sampled }?.let(RenderEffect::createColorFilterEffect))
        }
    }

    /** L'immagine di adesso com'è, senza filtro, col lato corto di [side] punti; null se non c'è ancora. */
    fun frame(side: Int): Bitmap? {
        if (!isAvailable || width <= 0 || height <= 0) return null
        val by = side.toFloat() / minOf(width, height)
        return runCatching { getBitmap((width * by).roundToInt().coerceAtLeast(1), (height * by).roundToInt().coerceAtLeast(1)) }.getOrNull()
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

/** Prima di Android 12 i colori sopra l'anteprima li tiene chi la contiene. */
private class Tinted(context: Context, val preview: Preview) : FrameLayout(context) {
    init { addView(preview) }
}

@Composable
internal fun Viewfinder(c: CameraController, views: Array<TextureView?>, controls: @Composable BoxScope.() -> Unit = {}) {
    val degrees = c.recordingDegrees ?: displayDegrees()
    // la foto si vede nel formato in cui uscirà, il video riempie lo schermo
    val room = if (c.photo) Modifier.aspectRatio(c.format.ratio((c.lenses.firstOrNull()?.orientation ?: 90) % 180 == degrees % 180)).clip(RectangleShape)
        else Modifier.fillMaxSize()
    BoxWithConstraints(room) {
        val dual = c.pair != null
        val live = liveFilter(c.filter)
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
        var mark by remember(degrees, look.layout, look.swapped, look.split, look.tilt, lenses) { mutableStateOf<Pair<Int, PairPoint>?>(null) }
        LaunchedEffect(mark, c.exposure) {
            if (mark != null) {
                delay(3000)
                mark = null
            }
        }

        val scope = rememberCoroutineScope()
        var held by remember { mutableStateOf(false) }
        var settling by remember { mutableStateOf<Job?>(null) }
        val touches = Modifier.pairTouches(
            viewport = viewport,
            hit = { point, reach -> geometry.target(look, point, reach) },
            tap = { target, p ->
                when (target) {
                    PairTarget.Inset -> c.flip()
                    PairTarget.Corner, PairTarget.Line -> Unit
                    is PairTarget.Shot -> {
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
            drag = { target, step ->
                if (look.layout == PairLayout.FIRST || look.layout == PairLayout.SECOND) {
                    if (step.zoom != 1f) c.pinch(step.zoom)
                } else {
                    c.changeLook(geometry.drag(c.look, target, ::aspect, step))
                }
            },
            press = {
                held = it == PairTarget.Line
                if (it != null) settling?.cancel()
            },
            fingers = { c.arranging = dual && it },
            finish = {
                val from = c.look
                val to = geometry.settled(from)
                // si registra anche questo: scivola al suo posto, non ci salta
                if (dual && to != from) settling = scope.launch {
                    animate(0f, 1f, animationSpec = tween(160)) { part, _ -> if (c.look.sameChoices(from)) c.changeLook(from.interpolate(to, part)) }
                }
            },
        )

        Box(Modifier.fillMaxSize().then(touches)) {
            Box(Modifier.absoluteOffset(frameLeft, frameTop).size(frameWidth, frameHeight).then(if (dual) Modifier.clip(RectangleShape) else Modifier)) {
                // L'ordine di composizione non cambia: le due superfici restano connesse anche quando una è nascosta.
                for (index in 0..(if (c.photo) 0 else 1)) {
                    val slot = geometry.slot(look, index)
                    val rect = slot ?: PairRect.FULL
                    val inset = look.inset(index)
                    val shape = RoundedCornerShape((geometry.radius(look) * 50).roundToInt())
                    val framing = look.framing(index)
                    val halves = dual && look.layout == PairLayout.HALVES
                    val crop = if (dual && (halves || rect != PairRect.FULL || framing != Framing())) geometry.window(rect, aspect(index), framing) else null
                    val swap = stringResource(R.string.cam_swap)
                    val ink = if (look.border == PairBorder.ACCENT) Color(PairLook.ACCENT) else Color.White
                    val stroke = minOf(frameWidth, frameHeight) * (4f / c.quality.height)
                    val surround = if (inset) Modifier.clip(shape)
                        .then(if (look.border != PairBorder.NONE) Modifier.border(stroke, ink, shape) else Modifier)
                        .semantics { role = Role.Button; contentDescription = swap; onClick { c.flip(); true } } else if (halves) {
                        // la seconda sta sopra e si taglia sulla linea; la prima le passa sotto, così in mezzo non resta un filo nero
                        Modifier.clip(if (index == 0) RectangleShape else GenericShape { size, _ ->
                            geometry.region(look, index).forEachIndexed { i, p ->
                                val x = (p.x - rect.left) / rect.width * size.width
                                val y = (p.y - rect.top) / rect.height * size.height
                                if (i == 0) moveTo(x, y) else lineTo(x, y)
                            }
                            close()
                        })
                    } else Modifier
                    val layer = if (slot == null) -1f else if (inset) 1f else 0f
                    Box(Modifier.zIndex(layer).placed(frameWidth * rect.left, frameHeight * rect.top, frameWidth * rect.width, frameHeight * rect.height).then(surround).background(Color.Black)) {
                        AndroidView(
                            factory = { context ->
                                val made = Preview(context) { c.surface(index, it) }.also { views[index] = it }
                                if (Build.VERSION.SDK_INT < 31) Tinted(context, made) else made
                            },
                            modifier = Modifier.fillMaxSize(),
                            update = {
                                val shown = (it as? Tinted)?.preview ?: it as Preview
                                shown.show(lenses.getOrNull(index), degrees, c.filter, dual, crop, c.pageLook, live, c.filtersOpen)
                            },
                        )
                        val point = mark?.takeIf { it.first == index }?.second
                        if (slot != null && !inset && (point != null || c.locked && index == 0)) {
                            FocusMark(c, point ?: PairPoint(.5f, .5f), point != null, frameWidth * rect.width, frameHeight * rect.height)
                        }
                    }
                }
                if (dual && look.layout == PairLayout.HALVES) PairDivider(geometry, look, held, Modifier.zIndex(2f))
                if (c.grid) Box(Modifier.matchParentSize().zIndex(3f)) { Thirds() }
                if (c.level) Box(Modifier.matchParentSize().zIndex(3f)) { LevelLine() }
            }
            controls()
        }
    }
}

/** Il cerchio del punto toccato, col cursore della luminosità dal lato dove c'è posto. */
@Composable
private fun BoxScope.FocusMark(c: CameraController, point: PairPoint, adjusting: Boolean, w: Dp, h: Dp) {
    val side = minOf(78.dp, w, h)
    val left = (w * point.x - side / 2).coerceIn(0.dp, w - side)
    val top = (h * point.y - side / 2).coerceIn(0.dp, h - side)
    Box(Modifier.absoluteOffset(left, top).size(side).border(2.dp, Glow, CircleShape))
    val range = c.exposureRange
    if (!adjusting || range.first >= range.last) return
    val width = 48.dp
    val height = minOf(168.dp, h)
    val beside = if (left + side + width <= w) left + side else left - width
    if (beside < 0.dp) return
    ExposureSlider(c, Modifier.absoluteOffset(beside, (h * point.y - height / 2).coerceIn(0.dp, h - height)).size(width, height))
}

/** Come offset e misura, ma il riquadro può anche essere più grande del fotogramma e uscirne. */
private fun Modifier.placed(left: Dp, top: Dp, width: Dp, height: Dp) = layout { measurable, constraints ->
    val child = measurable.measure(Constraints.fixed(width.roundToPx(), height.roundToPx()))
    layout(constraints.maxWidth, constraints.maxHeight) { child.place(left.roundToPx(), top.roundToPx()) }
}

internal fun Lens.recordingAspect(degrees: Int) =
    if (recordingRotation(orientation, degrees, front) % 180 == 0) 16f / 9 else 9f / 16
