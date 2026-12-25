package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.format.isUnspaced
import net.maxeo.casadoc.format.isWide
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.Spot
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Un pezzo di testo riconosciuto; [corners] sono i quattro angoli nei punti dell'immagine, in senso orario da quello in alto a
 *  sinistra di chi legge (anche se il testo è storto o girato). */
class OcrSymbol(val text: String, val corners: List<Spot>)
class OcrWord(val text: String, val corners: List<Spot>, val symbols: List<OcrSymbol> = emptyList())
/** [confidence] va da 0 a 1: sotto 0,8 di solito la pagina è mossa o sfocata. */
class OcrLine(val words: List<OcrWord>, val confidence: Float = 1f)

/** Mette le righe riconosciute nell'ordine in cui si leggono e ne fa lo stesso [PageText] di un PDF col testo suo. */
object OcrLayout {
    /** [width] e [height] sono le misure dell'immagine: i riquadri escono in parti della pagina come la si vede. */
    fun pageText(lines: List<OcrLine>, width: Int, height: Int): PageText {
        val out = Writer(width.toFloat(), height.toFloat())
        ordered(lines).forEach { out.row(it.words) }
        return out.page()
    }

    /** Le righe come si leggono, una per riga del foglio anche quando il riconoscimento le dà a pezzi. */
    fun ordered(lines: List<OcrLine>): List<OcrLine> =
        // il testo può stare di traverso sul foglio (un timbro, una scansione girata): ogni verso si legge per conto suo, il più scritto prima
        lines.filter { l -> l.words.any { w -> w.text.any(Char::isLetterOrDigit) } }
            .groupBy { quarter(it) }.values.sortedByDescending { g -> g.sumOf { length(it).toDouble() } }
            .flatMap { group -> readingRows(pieces(group)).map { row -> OcrLine(row.flatMap { it.words }) } }

    private fun direction(line: OcrLine): Spot {
        // dall'inizio della prima parola alla fine dell'ultima: più preciso di una parola sola
        val a = line.words.first().corners
        val b = line.words.last().corners
        return Spot((b[1].x + b[2].x - a[0].x - a[3].x) / 2, (b[1].y + b[2].y - a[0].y - a[3].y) / 2)
    }

    private fun length(line: OcrLine) = direction(line).let { hypot(it.x, it.y) }

    private fun quarter(line: OcrLine) = direction(line).let { Math.floorMod((atan2(it.y, it.x) / (Math.PI / 2)).roundToInt(), 4) }

    /** Una riga, o la parte di una riga fra due vuoti grandi, col suo riquadro sul foglio raddrizzato. */
    private class Piece(val words: List<OcrWord>, val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val height get() = bottom - top
        val middle get() = (top + bottom) / 2
        val length = words.sumOf { w -> w.text.length + w.text.count(Char::isWide) + 1 } - 1
    }

    private fun pieces(lines: List<OcrLine>): List<Piece> {
        val way = lines.map(::direction).let { d -> Spot(d.sumOf { it.x.toDouble() }.toFloat(), d.sumOf { it.y.toDouble() }.toFloat()) }
        val angle = atan2(way.y, way.x)
        val c = cos(angle)
        val s = sin(angle)
        fun piece(words: List<OcrWord>): Piece {
            val all = words.flatMap { it.corners }
            val across = all.map { it.x * c + it.y * s }
            val down = all.map { it.y * c - it.x * s }
            return Piece(words, across.min(), down.min(), across.max(), down.max())
        }
        return lines.flatMap { line ->
            val parts = mutableListOf<MutableList<OcrWord>>()
            var end = 0f
            for (w in line.words) {
                val box = piece(listOf(w))
                if (parts.isEmpty() || box.left - end > box.height * 2) parts += mutableListOf(w) else parts.last() += w
                end = box.right
            }
            parts.map(::piece)
        }
    }

    /** Le righe da scrivere, in ordine: dove ci sono due colonne di testo si legge prima tutta la sinistra e poi la destra. */
    private fun readingRows(pieces: List<Piece>): List<List<Piece>> {
        if (pieces.size < 2 * COLUMN_LINES) return rows(pieces)
        val bands = bands(pieces)
        val search = GutterSearch(bands)
        // la fascia più alta della pagina che si divide in colonne; sopra e sotto si ricomincia da capo
        var best: Triple<Int, Int, Float>? = null
        var tallest = 0f
        for (from in bands.indices) for (to in bands.lastIndex downTo from) {
            val tall = search.bottoms[to] - search.tops[from]
            if (tall <= tallest) break
            val gutter = search.find(from, to) ?: continue
            best = Triple(from, to, gutter)
            tallest = tall
            break
        }
        val (from, to, gutter) = best ?: return rows(pieces)
        val (left, right) = bands.subList(from, to + 1).flatten().partition { it.right <= gutter }
        return readingRows(bands.subList(0, from).flatten()) + readingRows(left) + readingRows(right) + readingRows(bands.subList(to + 1, bands.size).flatten())
    }

    /** Le fasce separate da un vuoto che attraversa tutta la pagina, dall'alto. Le righe fitte si toccano appena: non conta. */
    private fun bands(pieces: List<Piece>): List<List<Piece>> {
        val out = mutableListOf<MutableList<Piece>>()
        var bottom = 0f
        for (p in pieces.sortedBy { it.top }) {
            if (out.isEmpty() || p.top >= bottom - p.height * 0.25f) out += mutableListOf(p) else out.last() += p
            bottom = if (out.last().size == 1) p.bottom else max(bottom, p.bottom)
        }
        return out
    }

    /** Cerca il vuoto fra due colonne. Le fasce da provare sono tante quante le coppie di [bands]: per ognuna i pezzi si scorrono una volta sola. */
    private class GutterSearch(private val bands: List<List<Piece>>) {
        private val pieces = bands.flatMapIndexed { b, all -> all.map { b to it } }.sortedBy { it.second.left }
        private val band = IntArray(pieces.size) { pieces[it].first }
        private val left = FloatArray(pieces.size) { pieces[it].second.left }
        private val right = FloatArray(pieces.size) { pieces[it].second.right }
        private val long = BooleanArray(pieces.size) { pieces[it].second.length >= COLUMN_LETTERS }
        private val line = pieces.map { it.second.height }.sorted()[pieces.size / 2]
        val tops = FloatArray(bands.size) { b -> bands[b].minOf { it.top } }
        val bottoms = FloatArray(bands.size) { b -> bands[b].maxOf { it.bottom } }

        // quanti pezzi, e quanti lunghi, prima di ogni fascia
        private val count = bands.runningFold(0) { n, b -> n + b.size }
        private val longCount = bands.runningFold(0) { n, b -> n + b.count { it.length >= COLUMN_LETTERS } }

        /** Dove finisce la colonna di sinistra nelle fasce da [from] a [to]; null se non ci sono colonne. Una tabella non lo è: le sue
         *  righe si leggono per intero. */
        fun find(from: Int, to: Int): Float? {
            val total = count[to + 1] - count[from]
            val totalLong = longCount[to + 1] - longCount[from]
            if (total < 2 * COLUMN_LINES || totalLong * 2 < total) return null
            var edge = 0f
            var n = 0
            var longs = 0
            for (i in band.indices) {
                if (band[i] < from || band[i] > to) continue
                if (n > 0 && left[i] - edge >= line * 0.8f && isColumn(n, longs) && isColumn(total - n, totalLong - longs) && sideBySide(from, to, edge)) return edge
                edge = if (n == 0) right[i] else max(edge, right[i])
                n++
                if (long[i]) longs++
            }
            return null
        }

        /** Almeno la metà delle righe è lunga. */
        private fun isColumn(count: Int, long: Int) = count >= COLUMN_LINES && long * 2 >= count

        private fun sideBySide(from: Int, to: Int, edge: Float): Boolean {
            // quello che sta solo a destra prima che comincino le due colonne (una data, un protocollo) viene prima
            if (bands[from].none { it.right <= edge }) return false
            val (a, b) = bands.subList(from, to + 1).flatten().partition { it.right <= edge }
            return min(a.maxOf { it.bottom }, b.maxOf { it.bottom }) - max(a.minOf { it.top }, b.minOf { it.top }) >= line * COLUMN_LINES
        }
    }

    private fun rows(pieces: List<Piece>): List<List<Piece>> {
        val out = mutableListOf<MutableList<Piece>>()
        for (p in pieces.sortedBy { it.middle }) {
            val row = out.lastOrNull()
            if (row != null && abs(p.middle - row[0].middle) < min(p.height, row[0].height) * 0.5f) row += p else out += mutableListOf(p)
        }
        out.forEach { row -> row.sortBy { it.left } }
        return out
    }

    /** Sotto queste righe, o con righe più corte di così, due blocchi affiancati sono una tabella o un'intestazione. */
    private const val COLUMN_LINES = 3
    private const val COLUMN_LETTERS = 20

    private class Writer(private val width: Float, private val height: Float) {
        private val text = StringBuilder()
        private val boxes = mutableListOf<Float>()

        fun row(words: List<OcrWord>) {
            if (text.isNotEmpty()) blank('\n')
            words.forEachIndexed { i, w ->
                if (i > 0 && !(text.last().isUnspaced && w.text.firstOrNull()?.isUnspaced == true)) blank(' ')
                word(w)
            }
        }

        private fun blank(c: Char) {
            text.append(c)
            repeat(4) { boxes += 0f }
        }

        private fun word(w: OcrWord) {
            val parts = w.symbols.takeIf { s -> s.joinToString("") { it.text } == w.text }
            if (parts == null) w.text.forEachIndexed { i, c -> put(c.toString(), w.corners, i / w.text.length.toFloat(), (i + 1) / w.text.length.toFloat()) }
            else for (s in parts) {
                val at = s.corners.map { along(w.corners, it) }
                put(s.text, w.corners, at.min(), at.max())
            }
        }

        /** A che punto della parola sta [p], da 0 all'inizio a 1 alla fine. */
        private fun along(q: List<Spot>, p: Spot): Float {
            val dx = q[1].x - q[0].x
            val dy = q[1].y - q[0].y
            val square = dx * dx + dy * dy
            return if (square <= 0f) 0f else (((p.x - q[0].x) * dx + (p.y - q[0].y) * dy) / square).coerceIn(0f, 1f)
        }

        /** [s] occupa la parola da [from] a [to], per tutta la sua altezza: così l'evidenziatore viene di uno spessore solo. */
        private fun put(s: String, q: List<Spot>, from: Float, to: Float) {
            fun mix(a: Spot, b: Spot, t: Float) = Spot(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            val c = listOf(mix(q[0], q[1], from), mix(q[0], q[1], to), mix(q[3], q[2], from), mix(q[3], q[2], to))
            for (char in s) {
                text.append(char)
                boxes += (c.minOf { it.x } / width).coerceIn(0f, 1f)
                boxes += (c.minOf { it.y } / height).coerceIn(0f, 1f)
                boxes += (c.maxOf { it.x } / width).coerceIn(0f, 1f)
                boxes += (c.maxOf { it.y } / height).coerceIn(0f, 1f)
            }
        }

        fun page() = PageText(text.toString(), boxes.toFloatArray())
    }
}
