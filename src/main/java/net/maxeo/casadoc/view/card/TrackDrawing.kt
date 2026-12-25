package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html

/** Il disegno di un percorso e il suo profilo, in SVG. Niente mappa sotto: l'app non va in rete. */
internal object TrackDrawing {
    private const val WIDTH = 360.0
    private const val MARGIN = 26.0
    private val COLORS = listOf("#1a5fd0", "#c2410c", "#0f766e", "#9333ea", "#a16207", "#be185d")

    private class View(val latitude: Double, val longitude: Double, val scale: Double, val stretch: Double, val height: Double) {
        fun x(lon: Double) = WIDTH / 2 + (near(lon) - longitude) * stretch * scale
        fun y(lat: Double) = height / 2 - (lat - latitude) * scale

        // chi attraversa il Pacifico passa da 180 a -180
        fun near(lon: Double) = if (lon - longitude > 180) lon - 360 else if (lon - longitude < -180) lon + 360 else lon
    }

    fun map(file: TrackFile): String {
        val tracks = file.tracks.filter { it.pieces.isNotEmpty() }
        if (tracks.isEmpty() && file.places.isEmpty()) return ""
        val view = fit(tracks, file.places)
        val out = StringBuilder("<svg class=\"track\" viewBox=\"0 0 360 ${Html.number(view.height)}\" role=\"img\" aria-label=\"${tr(R.string.card_track_drawing)}\">")
        tracks.forEachIndexed { i, t ->
            val color = COLORS[i % COLORS.size]
            val d = t.pieces.joinToString("") { line(it, view, t.area) }
            out.append("<path class=\"way\" d=\"$d\" fill=\"${if (t.area) color else "none"}\" fill-opacity=\".18\" fill-rule=\"evenodd\" stroke=\"$color\" stroke-width=\"${if (t.area) "1.5" else "3"}\" stroke-linejoin=\"round\" stroke-linecap=\"round\"/>")
        }
        for (p in file.places.take(300)) out.append(dot(view, p.latitude, p.longitude, "#6b7280", 3.5))
        if (file.places.size <= 12) for (p in file.places) if (p.name.isNotBlank()) out.append(label(view, p.latitude, p.longitude, p.name, below = false))
        val line = tracks.singleOrNull()?.takeIf { !it.area }
        if (line != null) {
            val first = line.pieces.first()
            val last = line.pieces.last()
            val end = last.size - 1
            val near = Math.hypot(view.x(first.longitude(0)) - view.x(last.longitude(end)), view.y(first.latitude(0)) - view.y(last.latitude(end)))
            out.append(dot(view, last.latitude(end), last.longitude(end), "#c62828", 6.0)).append(dot(view, first.latitude(0), first.longitude(0), "#1b873f", if (near < 6) 4.0 else 6.0))
            // se si torna al punto di partenza le due scritte si coprirebbero
            if (near < 16) out.append(label(view, first.latitude(0), first.longitude(0), tr(R.string.card_start_and_finish), below = true)) else {
                val startBelow = view.y(first.latitude(0)) >= view.y(last.latitude(end))
                out.append(label(view, first.latitude(0), first.longitude(0), tr(R.string.card_start), startBelow)).append(label(view, last.latitude(end), last.longitude(end), tr(R.string.card_finish), !startBelow))
            }
        }
        return out.append(scale(view)).append("</svg>").toString()
    }

    // stessa scala nei due versi: un grado di longitudine vale meno di uno di latitudine, e sempre meno verso i poli
    private fun fit(tracks: List<Track>, places: List<Place>): View {
        val first = tracks.firstOrNull()?.pieces?.first()?.longitude(0) ?: places[0].longitude
        var top = -90.0
        var bottom = 90.0
        var left = Double.MAX_VALUE
        var right = -Double.MAX_VALUE
        fun see(lat: Double, lon: Double) {
            val x = if (lon - first > 180) lon - 360 else if (lon - first < -180) lon + 360 else lon
            top = maxOf(top, lat)
            bottom = minOf(bottom, lat)
            left = minOf(left, x)
            right = maxOf(right, x)
        }
        for (t in tracks) for (p in t.pieces) for (i in 0 until p.size) see(p.latitude(i), p.longitude(i))
        for (p in places) see(p.latitude, p.longitude)
        val stretch = maxOf(0.01, Math.cos(Math.toRadians((top + bottom) / 2)))
        // un punto solo si mostra come se intorno ci fossero cento metri
        val wide = maxOf((right - left) * stretch, 0.001)
        val high = maxOf(top - bottom, 0.0005)
        val height = (high / wide * (WIDTH - 2 * MARGIN) + 2 * MARGIN + 14).coerceIn(170.0, 420.0)
        val scale = minOf((WIDTH - 2 * MARGIN) / wide, (height - 2 * MARGIN - 14) / high)
        return View((top + bottom) / 2 - 7 / scale, (left + right) / 2, scale, stretch, height)
    }

    // i punti più vicini di mezzo pixel non si vedono: si saltano, tranne l'ultimo
    private fun line(p: Points, view: View, closed: Boolean): String {
        val out = StringBuilder()
        var x = Double.NaN
        var y = Double.NaN
        for (i in 0 until p.size) {
            val nextX = view.x(p.longitude(i))
            val nextY = view.y(p.latitude(i))
            if (i > 0 && i < p.size - 1 && Math.hypot(nextX - x, nextY - y) < 0.5) continue
            x = nextX
            y = nextY
            out.append(if (i == 0) 'M' else 'L').append(tenth(x)).append(' ').append(tenth(y))
        }
        return if (closed) out.append('Z').toString() else out.toString()
    }

    private fun dot(view: View, lat: Double, lon: Double, color: String, radius: Double) =
        "<circle cx=\"${tenth(view.x(lon))}\" cy=\"${tenth(view.y(lat))}\" r=\"${Html.number(radius)}\" fill=\"$color\" stroke=\"#fff\" stroke-width=\"1.5\"/>"

    private fun label(view: View, lat: Double, lon: Double, text: String, below: Boolean): String {
        val short = if (text.length > 24) text.take(23) + "…" else text
        // la scritta resta dentro il disegno: un carattere è largo circa sei punti
        val half = short.length * 3.1 + 4
        val x = view.x(lon).coerceIn(minOf(half, WIDTH / 2), maxOf(WIDTH - half, WIDTH / 2))
        return "<text x=\"${tenth(x)}\" y=\"${tenth(view.y(lat) + if (below) 19 else -10)}\" text-anchor=\"middle\" class=\"name\">${Html.text(short)}</text>"
    }

    private fun scale(view: View): String {
        val metersPerUnit = 111_195.0 / view.scale
        val meters = nice(metersPerUnit * WIDTH / 3)
        val length = meters / metersPerUnit
        val y = view.height - 8
        return "<path class=\"scale\" d=\"M12 ${tenth(y - 5)}v5h${tenth(length)}v-5\" fill=\"none\" stroke-width=\"1.5\"/><text x=\"${tenth(18 + length)}\" y=\"${tenth(y)}\">${distance(meters)}</text>"
    }

    /** Il più grande fra 1, 2, 5, 10, 20, 50… che non supera [max]. */
    private fun nice(max: Double): Double {
        val ten = Math.pow(10.0, Math.floor(Math.log10(max)))
        return listOf(5, 2, 1).first { it * ten <= max * 1.0000001 || it == 1 } * ten
    }

    fun distance(meters: Double): String = if (meters < 1000) "${Cards.number(meters, 0)} m" else "${Cards.number(meters / 1000, if (meters < 100_000 && meters % 1000 != 0.0) 1 else 0)} km"

    /** Quote sulla strada fatta; niente se il percorso è fermo o senza quote. */
    fun profile(sums: TrackSums): String {
        val total = sums.distances.lastOrNull() ?: return ""
        if (sums.heights.size < 3 || total < 50) return ""
        val low = sums.lowest
        val high = sums.highest
        // un percorso in piano non deve sembrare una montagna
        val span = maxOf(high - low, 20.0)
        val left = 44.0
        val right = WIDTH - 10
        val top = 12.0
        val bottom = 112.0
        fun y(h: Double) = bottom - (h - low) / span * (bottom - top)
        // una media ogni due punti dello schermo
        val slots = 160
        val sum = DoubleArray(slots)
        val count = IntArray(slots)
        for (i in sums.heights.indices) (sums.distances[i] / total * (slots - 1)).toInt().coerceIn(0, slots - 1).let {
            sum[it] += sums.heights[i]
            count[it]++
        }
        val line = (0 until slots).filter { count[it] > 0 }.joinToString("L") { "${tenth(left + (right - left) * it / (slots - 1))} ${tenth(y(sum[it] / count[it]))}" }
        val grid = (if (high - low < 5) listOf(low) else listOf(low, (low + high) / 2, high)).joinToString("") {
            "<path class=\"level\" d=\"M44 ${tenth(y(it))}H350\"/><text x=\"40\" y=\"${tenth(y(it) + 4)}\" text-anchor=\"end\">${Cards.number(it, 0)} m</text>"
        }
        return "<h3>${tr(R.string.card_profile_heights)}</h3><svg class=\"profile\" viewBox=\"0 0 360 132\" role=\"img\" aria-label=\"${tr(R.string.card_heights_along)}\">$grid<path class=\"way\" d=\"M${line}L350 112L44 112Z\" fill=\"#1a5fd0\" fill-opacity=\".14\"/>" +
            "<path class=\"way\" d=\"M$line\" fill=\"none\" stroke=\"#1a5fd0\" stroke-width=\"2\" stroke-linejoin=\"round\"/><text x=\"44\" y=\"127\">0</text><text x=\"350\" y=\"127\" text-anchor=\"end\">${distance(total)}</text></svg>"
    }

    private fun tenth(n: Double) = Html.number(Math.round(n * 10) / 10.0)
}
