package net.maxeo.casadoc.ui.photoedit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Selections
import net.maxeo.casadoc.photoedit.gl.Sight
import net.maxeo.casadoc.retouch.Affine
import kotlin.math.roundToInt

private class Drawn(val image: ImageBitmap, val sight: Sight)

/** Il contorno tratteggiato della selezione; con [veil] quello che resta fuori si scurisce. */
@Composable
internal fun SelectionView(store: PixelStore, p: PhotoProject, looking: Looking, veil: Boolean) {
    val sight = looking.of(p)
    val area = looking.area
    var drawn by remember(store) { mutableStateOf<Drawn?>(null) }
    LaunchedEffect(p.selection, sight, area, veil) {
        val (w, h) = (area.width / FINE).toInt() to (area.height / FINE).toInt()
        if (p.selection == null || w <= 0 || h <= 0) {
            drawn = null
            return@LaunchedEffect
        }
        drawn = withContext(Dispatchers.Default) { runCatching { Drawn(picture(store, p, sight, w, h, veil).asImageBitmap(), sight) }.getOrNull() }
    }
    val d = drawn ?: return
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        // finché quella nuova non è pronta, la vecchia segue le dita
        val k = sight.zoom / d.sight.zoom
        drawImage(d.image, IntOffset.Zero, IntSize(d.image.width, d.image.height), IntOffset((sight.x - d.sight.x * k).roundToInt(), (sight.y - d.sight.y * k).roundToInt()),
            IntSize((d.image.width * FINE * k).roundToInt(), (d.image.height * FINE * k).roundToInt()), filterQuality = FilterQuality.None)
    }
}

private fun picture(store: PixelStore, p: PhotoProject, s: Sight, w: Int, h: Int, veil: Boolean): Bitmap {
    val way = Affine.scale(s.zoom.toDouble()).then(Affine.move(s.x.toDouble(), s.y.toDouble())).then(Affine.scale(1.0 / FINE))
    val v = Selections(store).shown(p, way, w, h)
    // il velo solo sull'immagine
    val (l, r) = (s.x / FINE).roundToInt() to ((s.x + p.width * s.zoom) / FINE).roundToInt()
    val (t, b) = (s.y / FINE).roundToInt() to ((s.y + p.height * s.zoom) / FINE).roundToInt()
    fun chosen(x: Int, y: Int) = x in 0 until w && y in 0 until h && v[y * w + x] >= 128
    val out = IntArray(w * h) { i ->
        val (x, y) = i % w to i / w
        if (x !in l until r || y !in t until b) 0
        else if (v[i] >= 128 && (x == l || y == t || x == r - 1 || y == b - 1 || x > 0 && !chosen(x - 1, y) || x < w - 1 && !chosen(x + 1, y) || y > 0 && !chosen(x, y - 1) || y < h - 1 && !chosen(x, y + 1)))
            if ((x + y) / 4 % 2 == 0) 0xffffffff.toInt() else 0xff000000.toInt()
        else if (veil) (255 - v[i]) * 110 / 255 shl 24 else 0
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

private const val FINE = 2f
