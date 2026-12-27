package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.InputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** G-code: il percorso dell'ugello, coi nomi dei tratti e le note di PrusaSlicer, OrcaSlicer, Bambu Studio e Cura. */
class GcodeReader private constructor(limit: Int) {
    private val path = ToolPathBuilder(limit)
    private val notes = GcodeNotes()
    private var x = 0.0
    private var y = 0.0
    private var z = 0.0
    private var e = 0.0
    private var absolute = true
    private var absoluteE = true
    private var unit = 1.0
    private var feature = Feature.OTHER
    private var width = 0.45
    private var fed = 0.0
    private var most = 0.0

    // i valori delle lettere del comando che si sta leggendo
    private val values = DoubleArray(26)

    private fun read(s: LineScanner) {
        while (s.next()) when (val c = s.peek()) {
            ';'.code -> note(s)
            0 -> {}
            else -> {
                if (c == 'N'.code) { // «N12 G1 …»: il numero di riga
                    s.at++
                    s.number(false)
                    s.peek()
                }
                command(s)
            }
        }
    }

    private fun command(s: LineScanner) {
        if (s.at >= s.length) return
        val letter = s.line[s.at++].toInt() and 0xdf
        if (letter != 'G'.code && letter != 'M'.code) return
        val number = s.number(false)
        val code = if (number.isNaN()) return else if (number == 92.0 || number % 1.0 == 0.0) number.toInt() else return
        if (letter == 'M'.code) {
            if (code == 82) absoluteE = true
            if (code == 83) absoluteE = false
            return
        }
        when (code) {
            0, 1, 2, 3 -> move(s, code)
            20 -> unit = 25.4
            21 -> unit = 1.0
            90 -> {
                absolute = true
                absoluteE = true
            }
            91 -> {
                absolute = false
                absoluteE = false
            }
            92 -> {
                words(s)
                x = value('X') ?: x
                y = value('Y') ?: y
                z = value('Z') ?: z
                e = value('E') ?: e
            }
        }
    }

    private fun words(s: LineScanner) {
        values.fill(Double.NaN)
        while (true) {
            val c = s.peek() and 0xdf
            if (c !in 65..90) return
            s.at++
            val v = s.number(false)
            values[c - 65] = v
            // una lettera senza numero («X» in G28 X) o un testo: si va avanti
            if (v.isNaN()) while (s.at < s.length && s.line[s.at] > 32 && s.line[s.at] != ';'.code.toByte()) s.at++
        }
    }

    private fun value(letter: Char) = values[letter - 'A'].takeIf { !it.isNaN() }?.times(unit)

    private fun move(s: LineScanner, code: Int) {
        words(s)
        fun to(letter: Char, from: Double) = value(letter)?.let { if (absolute) it else from + it } ?: from
        val nx = to('X', x)
        val ny = to('Y', y)
        val nz = to('Z', z)
        val pushed = value('E')?.let { v -> (if (absoluteE) v - e else v).also { e = if (absoluteE) v else e + v } } ?: 0.0
        fed += pushed
        if (fed > most) most = fed
        val moved = nx != x || ny != y || code > 1
        when {
            moved && pushed > 0 -> if (code > 1) arc(nx, ny, nz, code == 2) else path.extrude(nx, ny, nz, feature, width)
            moved || nz != z -> path.travel(nx, ny, nz)
        }
        x = nx
        y = ny
        z = nz
    }

    private fun arc(nx: Double, ny: Double, nz: Double, clockwise: Boolean) {
        var i = value('I') ?: 0.0
        var j = value('J') ?: 0.0
        val r = value('R')
        if (r != null) {
            // il centro sta sull'asse del segmento, dalla parte che dicono il verso e il segno del raggio
            val dx = nx - x; val dy = ny - y
            val d = hypot(dx, dy)
            val h = sqrt(maxOf(0.0, r * r - d * d / 4)) * (if (clockwise) -1 else 1) * r.sign
            i = dx / 2 - if (d > 0) dy / d * h else 0.0
            j = dy / 2 + if (d > 0) dx / d * h else 0.0
        }
        val radius = hypot(i, j)
        if (!(radius > 1e-6 && radius < 1e5)) return path.extrude(nx, ny, nz, feature, width)
        val cx = x + i; val cy = y + j
        val start = atan2(-j, -i)
        var sweep = atan2(ny - cy, nx - cx) - start
        if (clockwise && sweep >= -1e-9) sweep -= 2 * PI
        if (!clockwise && sweep <= 1e-9) sweep += 2 * PI
        val steps = ceil(abs(sweep) / (2 * acos(1 - minOf(0.02 / radius, 0.5)))).toInt().coerceIn(1, 360)
        for (k in 1 until steps) {
            val a = start + sweep * k / steps
            path.extrude(cx + radius * cos(a), cy + radius * sin(a), z + (nz - z) * k / steps, feature, width)
        }
        path.extrude(nx, ny, nz, feature, width)
    }

    private fun note(s: LineScanner) {
        s.at++
        while (s.at < s.length && s.line[s.at] == ' '.code.toByte()) s.at++
        val from = s.at
        fun after(text: String) = s.has(text).also { if (it) s.at += text.length }
        when {
            after("TYPE:") || after("FEATURE:") -> feature = Feature.of(s.rest())
            after("WIDTH:") || after("LINE_WIDTH:") -> s.number().let { if (it > 0) width = it }
            after("LAYER_CHANGE") || after("CHANGE_LAYER") -> path.layer()
            after("LAYER:") -> if (!s.number().isNaN()) path.layer()
            after("HEIGHT:") || after("Z:") || after("LAYER_HEIGHT:") -> {}
            else -> {
                s.at = from
                notes.line(s.rest())
            }
        }
    }

    private fun build(thumbnail: PageResource?, plates: Int): Model {
        if (path.empty) throw UnreadableException(tr(R.string.model_no_path))
        val p = path.build()
        return Model(p, notes.facts(most, p.layers.size), listOfNotNull(
            tr(R.string.model_path_simplified).takeIf { path.thinned },
            trCount(R.plurals.model_plates, plates, plates).takeIf { plates > 1 },
        ), thumbnail = thumbnail ?: notes.thumbnail())
    }

    companion object {
        fun read(file: File, limit: Int = ToolPathBuilder.LIMIT): Model = read(file.content(), limit)

        fun read(file: Content, limit: Int = ToolPathBuilder.LIMIT): Model {
            val head = ByteArray(4)
            file.stream().use { it.fill(head) }
            if (String(head, Charsets.ISO_8859_1) != "GCDE") return read(file.stream(), limit = limit)
            return BinaryGcode(file).use { b ->
                val reader = GcodeReader(limit)
                b.read({ k, v -> reader.notes.pair(k, v) }) { reader.read(LineScanner(it)) }
                reader.build(b.thumbnail, 1)
            }
        }

        fun read(input: InputStream, thumbnail: PageResource? = null, plates: Int = 1, limit: Int = ToolPathBuilder.LIMIT): Model {
            val reader = GcodeReader(limit)
            LineScanner(input).use(reader::read)
            return reader.build(thumbnail, plates)
        }
    }
}
