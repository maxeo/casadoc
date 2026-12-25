package net.maxeo.casadoc.view.ooxml

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/** x' = a·x + c·y + e, y' = b·x + d·y + f, come in SVG. */
internal class Matrix(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun x(x: Double, y: Double) = a * x + c * y + e

    fun y(x: Double, y: Double) = b * x + d * y + f

    /** Prima questa, poi [n]. */
    fun then(n: Matrix) = Matrix(n.a * a + n.c * b, n.b * a + n.d * b, n.a * c + n.c * d, n.b * c + n.d * d, n.x(e, f), n.y(e, f))

    val determinant get() = a * d - b * c
    val scale get() = sqrt(abs(determinant))
    val scaleX get() = hypot(a, b)
    val scaleY get() = hypot(c, d)

    companion object {
        val IDENTITY = Matrix(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
    }
}

/** Con [color] null non disegna. */
internal class Pen(val color: String?, val width: Double = 0.0, val style: Int = 0)

/** [fill] è un colore o il richiamo a una trama; null non riempie. */
internal class Brush(val fill: String?)

internal class Font(val height: Double = 0.0, val weight: Int = 400, val italic: Boolean = false, val underline: Boolean = false, val strike: Boolean = false, val charset: Int = 0, val face: String = "Arial", val angle: Double = 0.0) {
    /** Un'altezza positiva è quella della riga, una negativa quella del carattere. */
    val size get() = if (height < 0) -height else height * 0.85
    val symbol get() = face.equals("Symbol", true)
}

/** Una regione di ritaglio, in punti del disegno: [boxes] sono rettangoli sinistra, alto, destra, basso. */
internal class Region(val boxes: List<DoubleArray>)

/** Un ritaglio: rettangoli ([boxes]) o un tracciato ([path], con la sua regola), dentro quello di [outer]. */
internal class Clip(val boxes: List<DoubleArray>?, val path: String, val winding: Boolean, val outer: Clip?) {
    /** Il numero del clipPath, scritto solo se serve: 0 finché non c'è. */
    var id = 0
    val depth: Int = (outer?.depth ?: 0) + 1
}

/** Quello che i comandi SAVEDC e RESTOREDC mettono da parte e riprendono. */
internal data class State(
    var pen: Pen = Pen("#000000"),
    var brush: Brush = Brush("#ffffff"),
    var font: Font = Font(),
    var textColor: String = "#000000",
    var backColor: String = "#ffffff",
    var opaque: Boolean = true,
    var align: Int = 0,
    var winding: Boolean = false,
    var clockwise: Boolean = false,
    var clip: Clip? = null,
    var x: Double = 0.0,
    var y: Double = 0.0,
    var mode: Int = 1,
    var windowX: Double = 0.0,
    var windowY: Double = 0.0,
    var windowWidth: Double = 1.0,
    var windowHeight: Double = 1.0,
    var viewX: Double = 0.0,
    var viewY: Double = 0.0,
    var viewWidth: Double = 1.0,
    var viewHeight: Double = 1.0,
    var world: Matrix = Matrix.IDENTITY,
    /** Dalle misure del disegno ai punti del dispositivo; lo rifà [MetafileCanvas.remap]. */
    var matrix: Matrix = Matrix.IDENTITY,
)
