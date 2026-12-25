package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.Geometries
import net.maxeo.casadoc.view.powerpoint.ShapeOutline
import net.maxeo.casadoc.view.powerpoint.ShapePen
import net.maxeo.casadoc.view.powerpoint.model.Geometry

/** I contorni delle forme: quelle predefinite, chiamate col nome che hanno in pptx, e quelle disegnate a mano. */
internal object PptGeometry {
    const val PICTURE = 75

    /** Le scritte di WordArt. */
    val WORD_ART = 136..175

    fun outline(shape: PptShape, width: Double, height: Double, cut: () -> Unit): ShapeOutline {
        free(shape, width, height, cut)?.let { return it }
        fun rounded(amount: Double) = ShapeOutline(Geometry.ROUND_RECT, cornerRadius = minOf(width, height) * amount.coerceIn(0.0, 0.5))
        return when (val name = NAMES[shape.type]) {
            null -> ShapeOutline(Geometry.RECT)
            "line" -> ShapeOutline(Geometry.LINE)
            "ellipse" -> ShapeOutline(Geometry.ELLIPSE)
            "roundRect" -> rounded((shape[ADJUST] ?: 3600) / UNITS)
            "terminator" -> rounded(0.5)
            else -> {
                val preset = adjustments(shape)
                val connector = Geometries.connector(name, preset, width, height)
                if (connector != null && (width < 1 || height < 1)) ShapeOutline(Geometry.LINE)
                else (connector ?: Geometries.preset(name))?.let { ShapeOutline(Geometry.PATH, it) } ?: ShapeOutline(Geometry.RECT)
            }
        }
    }

    /** Le maniglie di un connettore, scritte come in pptx. */
    private fun adjustments(shape: PptShape): XmlNode {
        val guides = (0..2).mapNotNull { i -> shape.own(ADJUST + i)?.let { XmlNode("gd", arrayOf("name", "adj${i + 1}", "fmla", "val ${Math.round(it / UNITS * 100_000)}")) } }
        return XmlNode("prstGeom", emptyArray()).apply { children = listOf(XmlNode("avLst", emptyArray()).apply { children = guides }) }
    }

    private fun free(shape: PptShape, width: Double, height: Double, cut: () -> Unit): ShapeOutline? {
        val points = shape.array(VERTICES, 2)?.takeIf { it.size >= 2 } ?: return null
        val left = shape[0x140] ?: 0
        val top = shape[0x141] ?: 0
        val spanX = ((shape[0x142] ?: UNITS.toInt()).toDouble() - left).takeIf { it > 0 } ?: return null
        val spanY = ((shape[0x143] ?: UNITS.toInt()).toDouble() - top).takeIf { it > 0 } ?: return null
        val pen = ShapePen(left.toDouble(), top.toDouble(), width / spanX, height / spanY, width, height)
        var at = 0
        fun take(count: Int): List<Double> {
            val end = minOf(points.size, at + count)
            return points.subList(at, end).flatMap { listOf(it[0].toDouble(), it[1].toDouble()) }.also { at = end }
        }
        // comincia con i conti già fatti: troppi punti non si disegnano
        if (points.size > MAX_POINTS) {
            cut()
            return null
        }
        val segments = shape.data(SEGMENTS)?.takeIf { it.size >= 6 }
        if (segments == null) {
            val kind = shape[0x144] ?: 1
            pen.draw("M", take(1))
            pen.draw(if (kind == 2 || kind == 3) "C" else "L", take(points.size))
            if (kind == 1 || kind == 3) pen.draw("Z", emptyList())
            return pen.outline()
        }
        for (i in 0 until minOf(segments.u16(0), (segments.size - 6) / 2)) {
            val v = segments.u16(6 + i * 2)
            val count = v and 0x1FFF
            when (v ushr 13) {
                0 -> pen.draw("L", take(maxOf(1, count)))
                1 -> pen.draw("C", take(maxOf(1, count) * 3))
                2 -> pen.draw("M", take(maxOf(1, count)))
                3 -> pen.draw("Z", emptyList())
                4 -> pen.draw("N", emptyList())
                5 -> escape(v ushr 8 and 0x1F, take(v and 0xFF), pen)
            }
        }
        return pen.outline()
    }

    private fun escape(kind: Int, values: List<Double>, pen: ShapePen) {
        when (val command = ESCAPES.getOrNull(kind).orEmpty()) {
            "" -> {}
            // centro, raggi e angoli, che sono in sedicesimi di bit
            "T", "U" -> pen.draw(command, values.mapIndexed { i, v -> if (i % 6 >= 4) v / 65536 else v })
            else -> pen.draw(command, values)
        }
    }

    private const val UNITS = 21600.0
    private const val ADJUST = 0x147
    private const val VERTICES = 0x145
    private const val SEGMENTS = 0x146
    private const val MAX_POINTS = 60_000
    private val ESCAPES = listOf("", "T", "U", "A", "B", "W", "V", "X", "Y", "Q", "F", "S")

    private val NAMES = mapOf(
        2 to "roundRect", 3 to "ellipse", 4 to "diamond", 5 to "triangle", 6 to "rtTriangle", 7 to "parallelogram", 8 to "trapezoid", 9 to "hexagon", 10 to "octagon", 11 to "plus",
        12 to "star5", 13 to "rightArrow", 15 to "homePlate", 20 to "line", 32 to "line", 33 to "bentConnector2", 34 to "bentConnector3", 35 to "bentConnector4", 36 to "bentConnector5",
        37 to "curvedConnector2", 38 to "curvedConnector3", 39 to "curvedConnector4", 40 to "curvedConnector5", 55 to "chevron", 56 to "pentagon", 61 to "wedgeRectCallout",
        62 to "wedgeRoundRectCallout", 66 to "leftArrow", 67 to "downArrow", 68 to "upArrow", 106 to "cloud", 110 to "flowChartDecision", 111 to "parallelogram", 116 to "terminator",
        117 to "hexagon", 120 to "ellipse", 176 to "roundRect", 187 to "star4",
    )
}
