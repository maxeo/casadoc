package net.maxeo.casadoc.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.pdf.Area
import net.maxeo.casadoc.pdf.PdfPages
import kotlin.math.ceil
import kotlin.math.floor

/** Dove sta sullo schermo tutta una pagina, anche la parte fuori, e quanto è grande il riquadro in cui la si guarda. In punti dello schermo. */
data class PageSpot(val left: Float, val top: Float, val width: Float, val height: Float, val boxWidth: Int, val boxHeight: Int)

/** La pagina ingrandita con le dita, una alla volta. */
internal fun ZoomState.spot(): PageSpot? {
    if (shape.minDimension <= 0 || size.width == 0 || size.height == 0) return null
    val wide = shape.width * fit * scale
    val tall = shape.height * fit * scale
    return PageSpot(size.width / 2f + offset.x - wide / 2, size.height / 2f + offset.y - tall / 2, wide, tall, size.width, size.height)
}

/** Il lato lungo con cui disegnare la pagina [index] perché stia intera e nitida in un posto grande [box]; 0 finché non si sa. */
@Composable
internal fun rememberSharpSide(pages: PdfPages, index: Int, box: IntSize): Int {
    val ratio by produceState<Float?>(null, pages, index) {
        value = withContext(Dispatchers.IO) { pages.size(index) }?.let { it.height.toFloat() / it.width } ?: PdfScrollState.A4
    }
    return ratio?.takeIf { box.width > 0 && box.height > 0 }?.let { PdfTiles.sharp(it, box.width, box.height) } ?: 0
}

/** Quanto fitte disegnare le pagine e quali riquadri servono: solo conti, senza Android. */
object PdfTiles {
    /** Il lato di un riquadro, in punti. */
    const val SIDE = 768
    private const val STEP = 256

    /** Il lato lungo oltre il quale l'immagine intera non va: da lì in su bastano i riquadri. */
    const val WHOLE = 2400

    /** Quello delle pagine vicine a quella che si guarda. */
    const val NEAR = 1600

    data class Tile(val side: Int, val column: Int, val row: Int)

    // a passi, per non ridisegnare a ogni punto
    private fun step(long: Float) = ceil(long / STEP).toInt() * STEP

    /**
     * Il lato lungo con cui disegnare una pagina alta [ratio] volte la sua larghezza perché un suo punto sia un punto dello schermo, se è
     * larga [width] punti o, con [height], se deve starci tutta. Quando comanda la larghezza è la misura giusta, perché anche un piccolo
     * rimpicciolimento sfoca le lettere; quando comanda l'altezza, che cambia mentre sale la tastiera, va a passi.
     */
    fun sharp(ratio: Float, width: Int, height: Int? = null): Int {
        val tall = height != null && height / ratio < width
        val long = (if (tall) height!! / ratio else width.toFloat()) * maxOf(1f, ratio)
        // mezzo punto in più: chi disegna tronca, e l'immagine non deve venire stretta di un punto
        return (if (tall) step(long) else ceil(long + 0.5f).toInt()).coerceAtMost(WHOLE)
    }

    /** I riquadri che servono sopra un'immagine intera col lato lungo di [base] punti, prima quelli al centro; nessuno se basta lei. */
    fun needed(spot: PageSpot, base: Int): List<Tile> {
        val long = maxOf(spot.width, spot.height)
        if (base <= 0 || spot.width <= 0 || spot.height <= 0 || long <= base * 1.02f) return emptyList()
        val side = step(long)
        // la pagina disegnata a quella grandezza, e la parte che se ne vede
        val wide = side * spot.width / long
        val tall = side * spot.height / long
        val zoom = wide / spot.width
        val left = maxOf(0f, -spot.left * zoom)
        val top = maxOf(0f, -spot.top * zoom)
        val right = minOf(wide, (spot.boxWidth - spot.left) * zoom)
        val bottom = minOf(tall, (spot.boxHeight - spot.top) * zoom)
        if (right <= left || bottom <= top) return emptyList()
        val tiles = ArrayList<Tile>()
        // mezzo punto in meno: un errore di arrotondamento non deve chiedere un riquadro vuoto oltre il bordo
        for (row in floor(top / SIDE).toInt() until ceil((bottom - 0.5f) / SIDE).toInt()) {
            for (column in floor(left / SIDE).toInt() until ceil((right - 0.5f) / SIDE).toInt()) tiles += Tile(side, column, row)
        }
        val x = (left + right) / 2 / SIDE - 0.5f
        val y = (top + bottom) / 2 / SIDE - 0.5f
        return tiles.sortedBy { (it.column - x) * (it.column - x) + (it.row - y) * (it.row - y) }
    }

    /** La parte di pagina, da 0 a 1, che copre [tile] su una pagina alta [ratio] volte la sua larghezza. */
    fun area(tile: Tile, ratio: Float): Area {
        val wide = if (ratio > 1) tile.side / ratio else tile.side.toFloat()
        val tall = wide * ratio
        return Area(tile.column * SIDE / wide, tile.row * SIDE / tall, minOf(1f, (tile.column + 1) * SIDE / wide), minOf(1f, (tile.row + 1) * SIDE / tall))
    }
}

/**
 * I riquadri fitti della zona che si guarda, sopra le immagini intere delle pagine: arrivano uno alla volta, stanno solo in memoria e quelli
 * che non servono più si buttano. Uno per documento, così il loro numero ha un tetto solo per tutte le pagine.
 */
class PdfDetails(private val pages: PdfPages) {
    private data class Key(val page: Int, val tile: PdfTiles.Tile)

    private class Piece(val bitmap: Bitmap, val area: Area)

    private val ready = mutableStateMapOf<Key, Piece>()
    private val wanted = HashMap<Int, List<Key>>()

    /** Tiene pronti i riquadri della pagina [page] mentre ci si muove; [spot] dice dov'è sullo schermo e [base] il lato dell'immagine intera. */
    suspend fun follow(page: Int, spot: () -> PageSpot?, base: () -> Int) {
        var side = 0
        try {
            snapshotFlow { spot()?.let { s -> PdfTiles.needed(s, base()) to s.height / s.width } }.distinctUntilChanged { a, b -> a?.first == b?.first }.collectLatest { now ->
                val (tiles, ratio) = now ?: (emptyList<PdfTiles.Tile>() to 1f)
                val keys = tiles.map { Key(page, it) }
                wanted[page] = keys
                if (keys.isEmpty()) {
                    drop(page) { true }
                    return@collectLatest
                }
                // mentre si stringono le dita la grandezza cambia di continuo
                if (tiles[0].side != side) delay(SETTLE)
                side = tiles[0].side
                // quelli di un altro ingrandimento restano sotto finché non ci sono tutti i nuovi
                for (key in keys) if (key !in ready) {
                    currentCoroutineContext().ensureActive()
                    val area = PdfTiles.area(key.tile, ratio)
                    // quello che si sta già disegnando si tiene, anche se intanto ci si è spostati
                    val bitmap = withContext(Dispatchers.IO + NonCancellable) { pages.cut(page, area.left, area.top, area.right, area.bottom, key.tile.side, screen = true) } ?: continue
                    ready[key] = Piece(bitmap, area)
                    trim()
                }
                drop(page) { it.tile.side != side }
            }
        } finally {
            wanted.remove(page)
            drop(page) { true }
        }
    }

    private fun drop(page: Int, which: (Key) -> Boolean) = ready.keys.filter { it.page == page && which(it) }.forEach(ready::remove)

    private fun trim() {
        if (ready.size <= KEPT) return
        val used = wanted.values.flatten().toHashSet()
        ready.keys.filter { it !in used }.take(ready.size - KEPT).forEach(ready::remove)
    }

    /** Disegna i riquadri della pagina [page] su una tela grande quanto la pagina intera. */
    fun DrawScope.draw(page: Int) {
        val own = ready.entries.filter { it.key.page == page }.sortedBy { it.key.tile.side }
        if (own.isEmpty()) return
        drawIntoCanvas { canvas ->
            for ((_, piece) in own) {
                val a = piece.area
                canvas.nativeCanvas.drawBitmap(piece.bitmap, null, RectF(a.left * size.width, a.top * size.height, a.right * size.width, a.bottom * size.height), smooth)
            }
        }
    }

    private companion object {
        const val KEPT = 40
        const val SETTLE = 80L
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    }
}
