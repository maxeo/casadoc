package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Html.number
import net.maxeo.casadoc.view.ooxml.XmlNode

/** Un disegno: [path] nella lingua di SVG, che per i tracciati abbreviati è quasi la stessa di XPS. */
internal class Shape(val path: String, val nonZero: Boolean, val transform: String?)

internal object XpsGeometry {
    private const val COMMANDS = "MmLlHhVvCcQqSsAaZz"

    /** Un tracciato abbreviato: «F1 M 0,0 L 10,10 Z». Passano solo comandi e numeri. */
    fun abbreviated(data: String): Shape {
        val s = data.trim()
        val rule = s.startsWith("F") || s.startsWith("f")
        val nonZero = rule && s.drop(1).trimStart().startsWith("1")
        val body = if (rule) s.drop(1).trimStart().drop(1) else s
        val out = StringBuilder(body.length)
        for (c in body) if (c in COMMANDS || c.isDigitAscii() || c in "+-.eE") out.append(c) else if (c == ',' || c.isWhitespace()) out.append(' ')
        return Shape(out.toString(), nonZero, null)
    }

    private fun Char.isDigitAscii() = this in '0'..'9'

    fun of(geometry: XmlNode): Shape {
        val nonZero = geometry["FillRule"].equals("NonZero", true)
        val transform = matrix(geometry["Transform"]) ?: geometry.child("PathGeometry.Transform")?.child("MatrixTransform")?.get("Matrix")?.let(::matrix)
        geometry["Figures"]?.let { return Shape(abbreviated(it).path, nonZero, transform) }
        val out = StringBuilder()
        for (f in geometry.children("PathFigure")) {
            out.append('M').append(points(f["StartPoint"], 1) ?: continue)
            for (s in f.children) when (s.name) {
                "PolyLineSegment" -> points(s["Points"], 1)?.let { out.append('L').append(it) }
                "PolyBezierSegment" -> points(s["Points"], 3)?.let { out.append('C').append(it) }
                "PolyQuadraticBezierSegment" -> points(s["Points"], 2)?.let { out.append('Q').append(it) }
                "ArcSegment" -> {
                    val size = points(s["Size"], 1) ?: continue
                    val to = points(s["Point"], 1) ?: continue
                    out.append('A').append(size).append(' ').append(number(s.double("RotationAngle") ?: 0.0)).append(if (s.bool("IsLargeArc") == true) " 1 " else " 0 ")
                        .append(if (s["SweepDirection"].equals("Clockwise", true)) "1 " else "0 ").append(to)
                }
            }
            if (f.bool("IsClosed") == true) out.append('Z')
        }
        return Shape(out.toString(), nonZero, transform)
    }

    // le coordinate a gruppi di [group] punti: quelle che avanzano farebbero saltare tutto il tracciato
    private fun points(s: String?, group: Int): String? {
        val all = numbers(s)
        val count = all.size - all.size % (group * 2)
        return if (count == 0) null else all.take(count).joinToString(" ", transform = ::number)
    }

    fun numbers(s: String?): List<Double> = s.orEmpty().split(',', ' ', '\n', '\r', '\t').mapNotNull { it.toDoubleOrNull()?.takeIf { n -> n.isFinite() } }

    /** `matrix(…)` di SVG; null se manca o è rovinata. */
    fun matrix(s: String?): String? = numbers(s).takeIf { it.size == 6 }?.let { "matrix(${it.joinToString(" ") { n -> java.math.BigDecimal(n).round(java.math.MathContext(9)).toPlainString() }})" }
}
