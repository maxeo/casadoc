package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.ShapePath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** I contorni delle forme come tracciati SVG: quelli scritti nel file (`custGeom`) e i più comuni fra i predefiniti. */
internal object Geometries {
    private const val MAX_COMMANDS = 200_000

    /**
     * I tracciati di una geometria scritta nel file. Le formule delle guide non si calcolano: un punto che le usa si salta.
     * [cut] viene chiamato se sono troppi e ci si è fermati prima.
     */
    fun custom(geometry: XmlNode, shapeWidth: Double, shapeHeight: Double, cut: () -> Unit = {}): List<ShapePath> {
        val out = ArrayList<ShapePath>()
        var commands = 0
        for (path in geometry.child("pathLst")?.children("path").orEmpty()) {
            val w = path.px("w") ?: 0.0
            val h = path.px("h") ?: 0.0
            val own = w > 0 && h > 0
            val pen = Pen()
            for (c in path.children) {
                if (++commands > MAX_COMMANDS) break
                pen.draw(c)
            }
            if (pen.data.isNotEmpty()) out += ShapePath(pen.data.toString(), if (own) w else shapeWidth, if (own) h else shapeHeight, path["fill"] != "none", path.bool("stroke") != false)
            if (commands > MAX_COMMANDS) {
                cut()
                break
            }
        }
        return out
    }

    private class Pen {
        val data = StringBuilder()
        private var x = 0.0
        private var y = 0.0

        fun draw(command: XmlNode) {
            when (command.name) {
                "moveTo" -> to('M', command, 1)
                "lnTo" -> to('L', command, 1)
                "quadBezTo" -> to('Q', command, 2)
                "cubicBezTo" -> to('C', command, 3)
                "arcTo" -> arc(command)
                "close" -> data.append('Z')
            }
        }

        private fun to(letter: Char, command: XmlNode, count: Int) {
            val points = command.children("pt").map { Pair((it.double("x") ?: return) / EMU, (it.double("y") ?: return) / EMU) }
            if (points.size != count) return
            data.append(letter).append(points.joinToString(" ") { (px, py) -> "${css(px)},${css(py)}" })
            x = points.last().first
            y = points.last().second
        }

        private fun arc(command: XmlNode) {
            val rx = (command.double("wR") ?: return) / EMU
            val ry = (command.double("hR") ?: return) / EMU
            val start = Math.toRadians((command.double("stAng") ?: return) / 60_000)
            val sweep = Math.toRadians((command.double("swAng") ?: return) / 60_000)
            if (rx <= 0 || ry <= 0 || sweep == 0.0 || !sweep.isFinite() || !start.isFinite()) return
            fun parametric(angle: Double) = parametric(angle, rx, ry)
            val from = parametric(start)
            val centerX = x - rx * cos(from)
            val centerY = y - ry * sin(from)
            val direction = if (sweep > 0) 1 else 0
            if (abs(sweep) >= 2 * PI) {
                // un giro intero non si scrive con un arco solo
                val half = "${css(centerX - rx * cos(from))},${css(centerY - ry * sin(from))}"
                data.append("A${css(rx)},${css(ry)} 0 0 $direction ${half}A${css(rx)},${css(ry)} 0 0 $direction ${css(x)},${css(y)}")
                return
            }
            var delta = parametric(start + sweep) - from
            if (sweep > 0 && delta < 0) delta += 2 * PI
            if (sweep < 0 && delta > 0) delta -= 2 * PI
            x = centerX + rx * cos(from + delta)
            y = centerY + ry * sin(from + delta)
            data.append("A${css(rx)},${css(ry)} 0 ${if (abs(delta) > PI) 1 else 0} $direction ${css(x)},${css(y)}")
        }
    }

    // gli angoli del file sono geometrici, quelli dell'equazione dell'ellisse no
    private fun parametric(angle: Double, rx: Double, ry: Double) = atan2(sin(angle) / ry, cos(angle) / rx)

    /** Un pezzo di anello (`blockArc`), in pixel: con questi sono fatti molti SmartArt. */
    fun blockArc(preset: XmlNode?, width: Double, height: Double): List<ShapePath> {
        val rx = maxOf(width, 1.0) / 2
        val ry = maxOf(height, 1.0) / 2
        val start = (adjustment(preset, "adj1") ?: 10_800_000.0) / 60_000
        val sweep = ((adjustment(preset, "adj2") ?: 0.0) / 60_000 - start).mod(360.0).let { if (it == 0.0) 359.99 else it }
        val thickness = 2 * minOf(rx, ry) * (adjustment(preset, "adj3") ?: 25_000.0).coerceIn(0.0, 50_000.0) / 100_000
        fun point(degrees: Double, inset: Double): String {
            val angle = parametric(Math.toRadians(degrees), rx, ry)
            return "${css(rx + (rx - inset) * cos(angle))},${css(ry + (ry - inset) * sin(angle))}"
        }
        val large = if (sweep > 180) 1 else 0
        val data = "M${point(start, 0.0)}A${css(rx)},${css(ry)} 0 $large 1 ${point(start + sweep, 0.0)}" +
            "L${point(start + sweep, thickness)}A${css(rx - thickness)},${css(ry - thickness)} 0 $large 0 ${point(start, thickness)}Z"
        return listOf(ShapePath(data, 2 * rx, 2 * ry))
    }

    /** Il contorno di una forma predefinita, coi valori di regolazione predefiniti; null se non si conosce. */
    fun preset(name: String): List<ShapePath>? {
        if (name == "cloud") return listOf(ShapePath(CLOUD, 43200.0, 43200.0))
        if (name == "heart") return listOf(ShapePath(HEART, 48.0, 48.0))
        val points = POLYGONS[name] ?: return null
        return listOf(ShapePath("M" + points.replace(' ', 'L') + "Z", 100.0, 100.0))
    }

    /** Un connettore a gomito o curvo, in pixel; null se [name] è un'altra cosa. */
    fun connector(name: String, preset: XmlNode?, width: Double, height: Double): List<ShapePath>? {
        if (!name.startsWith("bentConnector") && !name.startsWith("curvedConnector")) return null
        fun at(guide: String) = (adjustment(preset, guide) ?: 50_000.0) / 100_000
        val corners = when (name.last()) {
            '2' -> listOf(1.0 to 0.0)
            '3' -> listOf(at("adj1") to 0.0, at("adj1") to 1.0)
            '4' -> listOf(at("adj1") to 0.0, at("adj1") to at("adj2"), 1.0 to at("adj2"))
            else -> listOf(at("adj1") to 0.0, at("adj1") to at("adj2"), at("adj3") to at("adj2"), at("adj3") to 1.0)
        }
        fun point(p: Pair<Double, Double>) = "${css(p.first * width)},${css(p.second * height)}"
        val end = 1.0 to 1.0
        val data = if (name.startsWith("bent")) (corners + end).joinToString("") { "L" + point(it) } else {
            // una curva morbida che passa a metà fra un angolo e il successivo
            corners.zipWithNext { a, b -> "Q${point(a)} ${point((a.first + b.first) / 2 to (a.second + b.second) / 2)}" }.joinToString("") + "Q${point(corners.last())} ${point(end)}"
        }
        return listOf(ShapePath("M0,0$data", maxOf(width, 1.0), maxOf(height, 1.0), filled = false))
    }

    /** Il valore di regolazione [guide] scritto in una forma predefinita (`prstGeom`). */
    fun adjustment(preset: XmlNode?, guide: String): Double? =
        preset?.child("avLst")?.children("gd")?.lastOrNull { it["name"] == guide }?.get("fmla")?.takeIf { it.startsWith("val ") }?.drop(4)?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private const val CLOUD = "M3900,14370A6753,9190 0 0 1 14005,5202A5333,7267 0 0 1 22456,3432A4365,5945 0 0 1 29833,2481A4857,6595 0 0 1 38318,5576A5333,7273 0 0 1 41818,15460" +
        "A6775,9220 0 0 1 37404,30203A5785,7867 0 0 1 28556,36813A6752,9215 0 0 1 16480,39264A7720,10543 0 0 1 5805,35470A4360,5918 0 0 1 2114,25548A4345,5945 0 0 1 3864,14505Z"

    private const val HEART = "M24,12C34,-16 73,12 24,48C-25,12 14,-16 24,12Z"

    private val POLYGONS = mapOf(
        "triangle" to "50,0 100,100 0,100",
        "rtTriangle" to "0,0 0,100 100,100",
        "diamond" to "50,0 100,50 50,100 0,50",
        "flowChartDecision" to "50,0 100,50 50,100 0,50",
        "parallelogram" to "25,0 100,0 75,100 0,100",
        "trapezoid" to "25,0 75,0 100,100 0,100",
        "pentagon" to "50,0 100,38 81,100 19,100 0,38",
        "hexagon" to "25,0 75,0 100,50 75,100 25,100 0,50",
        "octagon" to "29,0 71,0 100,29 100,71 71,100 29,100 0,71 0,29",
        "plus" to "33,0 67,0 67,33 100,33 100,67 67,67 67,100 33,100 33,67 0,67 0,33 33,33",
        "rightArrow" to "0,25 60,25 60,0 100,50 60,100 60,75 0,75",
        "leftArrow" to "100,25 40,25 40,0 0,50 40,100 40,75 100,75",
        "upArrow" to "25,100 25,40 0,40 50,0 100,40 75,40 75,100",
        "downArrow" to "25,0 75,0 75,60 100,60 50,100 0,60 25,60",
        "chevron" to "0,0 70,0 100,50 70,100 0,100 30,50",
        "homePlate" to "0,0 75,0 100,50 75,100 0,100",
        "star4" to "50,0 62,38 100,50 62,62 50,100 38,62 0,50 38,38",
        "star5" to "50,0 61,35 98,35 68,57 79,91 50,70 21,91 32,57 2,35 39,35",
        "wedgeRectCallout" to "0,0 100,0 100,80 40,80 20,100 25,80 0,80",
        "wedgeRoundRectCallout" to "0,0 100,0 100,80 40,80 20,100 25,80 0,80",
    )
}
