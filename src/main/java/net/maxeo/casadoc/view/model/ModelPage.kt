package net.maxeo.casadoc.view.model

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Html

/** La pagina di un modello: informazioni sopra, disegno in mezzo, comandi sotto. I comandi li fa funzionare model.js. */
internal object ModelPage {
    fun model(m: Model): String {
        val g = m.geometry
        val measures = when (g) { is Mesh -> g.measures; is ToolPath -> g.measures }
        val size = List(3) { Formats.measure(measures.max[it] - measures.min[it]) }.joinToString(" × ") + " mm"
        val facts = if (g is Mesh) shape(g) + m.facts else m.facts
        val pieces = when (g) {
            is Mesh -> g.groups.mapIndexed { i, it -> Piece(i, it.name.ifEmpty { tr(R.string.model_piece_number, i + 1) }, Rgba.css(color(it)), true) }
            is ToolPath -> Feature.entries.filter { it in g.used || it == Feature.TRAVEL }.map { Piece(it.ordinal, it.label, css(it), it != Feature.TRAVEL) }
        }
        val buttons = VIEWS + when (g) {
            is Mesh -> listOfNotNull(WIRE, EDGES, FLOOR, CUT, MEASURE, COLOR, PIECES.takeIf { pieces.size > 1 })
            is ToolPath -> listOf(FLOOR, LAYERS, MEASURE, KINDS)
        }
        return head(size, facts, m.thumbnail != null) + stage("<canvas data-model=\"${Html.attribute(Json.compact(data(g, measures)))}\" role=\"img\" aria-label=\"${tr(R.string.model_aria)}\"></canvas>",
            pieces(pieces, tr(if (g is Mesh) R.string.model_objects else R.string.model_paths)) + (if (g is Mesh) colors() + cut() else layers(g as ToolPath))) + bar(buttons)
    }

    fun drawing(d: Drawing): String {
        val size = "${Formats.measure(d.width)} × ${Formats.measure(d.height)} ${d.unit}"
        val pieces = d.layers.mapIndexed { i, (name, color) -> Piece(i, name, color, true) }
        val facts = listOf(Fact(tr(R.string.model_elements), quantity(d.elements.toLong())), Fact(tr(R.string.model_levels), quantity(d.layers.size.toLong())))
        return head(size, facts, false) + stage("<div class=\"paper\" data-scale=\"${d.scale}\" data-unit=\"${d.unit}\">${d.svg}</div>", pieces(pieces, tr(R.string.model_levels))) + bar(listOfNotNull(WHOLE, CLOSER, FARTHER, MEASURE, SHEETS.takeIf { pieces.size > 1 }))
    }

    fun card(c: StepCard): String = "<div class=\"card\"><p class=\"lead\">${tr(R.string.model_no_step_shape)}</p>" +
        "<dl>${c.facts.joinToString("") { "<dt>${Html.text(it.label)}</dt><dd>${Html.text(it.value)}</dd>" }}</dl>" +
        (if (c.products.size > 1) "<h2>${tr(R.string.model_pieces)}</h2><ul>${c.products.joinToString("") { "<li>${Html.text(it)}</li>" }}</ul>" else "") + "</div>"

    private fun shape(m: Mesh): List<Fact> {
        val s = m.measures
        // di una forma aperta il volume non ha senso
        val volume = if (s.closed == false && !s.nearlyClosed) emptyList() else listOf(
            Fact(tr(R.string.model_volume), Formats.scaled(s.volume / 1000, "cm³", "dm³")), Fact(tr(R.string.model_weight), tr(R.string.model_weight_solid, Formats.scaled(s.volume / 1000 * GcodeNotes.PLA, "g", "kg"))))
        return volume + listOf(
            Fact(tr(R.string.model_area), "${Formats.measure(s.area / 100)} cm²"),
            Fact(tr(R.string.model_triangles), quantity(s.triangles)),
            Fact(tr(R.string.model_shape), when {
                s.closed == null -> tr(R.string.model_shape_unchecked)
                s.nearlyClosed -> trCount(R.plurals.model_shape_nearly_closed, s.open, s.open)
                !s.closed -> tr(R.string.model_shape_open)
                s.flipped -> tr(R.string.model_shape_flipped)
                else -> tr(R.string.model_shape_closed)
            }),
        )
    }

    /** Quello che serve a model.js per chiedere la geometria e metterla in vista. */
    private fun data(g: Geometry, s: Measures): JsonObject {
        val common = arrayOf("min" to numbers(s.min), "max" to numbers(s.max), "part" to JsonNumber(Geometry.PART.toLong()))
        return when (g) {
            is Mesh -> JsonObject(*common, "kind" to JsonText("mesh"), "vertices" to JsonNumber(g.positions.size / 3L), "indices" to JsonNumber(g.indices.size.toLong()), "edges" to JsonNumber(g.edges.size.toLong()),
                "colors" to JsonBool(g.colors != null), "uv" to JsonBool(g.uv != null), "closed" to JsonBool(s.closed != false && !s.flipped),
                "groups" to JsonArray(g.groups.map { JsonArray(listOf(color(it).toLong() and 0xffffffL, it.texture.toLong(), it.first.toLong(), it.count.toLong(), it.firstEdge.toLong(), it.edges.toLong()).map(::JsonNumber)) }))
            is ToolPath -> JsonObject(*common, "kind" to JsonText("path"), "points" to JsonNumber(g.count.toLong()), "layers" to JsonArray(g.layers.map { JsonNumber(it.toLong()) }), "heights" to JsonArray(g.heights.map { JsonNumber(Html.number(it.toDouble())) }),
                "height" to JsonNumber(Html.number(g.thickness())),
                "palette" to JsonArray(Feature.entries.map { JsonNumber(it.color.toLong()) }))
        }
    }

    private fun color(g: MeshGroup) = if (g.color == 0) Palette.at(0) else g.color

    private fun numbers(a: DoubleArray) = JsonArray(a.map { JsonNumber(it.toFloat().toDouble()) })

    private fun css(f: Feature) = "#%06x".format(f.color)

    private fun head(size: String, facts: List<Fact>, picture: Boolean) = "<header class=\"facts\">${if (picture) "<img src=\"res/thumbnail\" alt=\"${tr(R.string.model_preview)}\">" else ""}<div><b class=\"size\">$size</b>" +
        "<ul>${facts.joinToString("") { "<li><span>${Html.text(it.label)}</span> ${Html.text(it.value)}</li>" }}</ul></div></header>"

    private fun stage(drawing: String, panels: String) = "<div class=\"stage\">$drawing<svg class=\"marks\" aria-hidden=\"true\"></svg><p class=\"hint\" role=\"status\" hidden></p></div>$panels"

    private class Piece(val index: Int, val name: String, val color: String, val on: Boolean)

    private fun pieces(all: List<Piece>, title: String) = "<div class=\"panel\" data-panel=\"pieces\" aria-label=\"$title\" hidden>${all.joinToString("") {
        "<label class=\"piece\"><input type=\"checkbox\" data-piece=\"${it.index}\"${if (it.on) " checked" else ""}><i style=\"background:${it.color}\"></i><span>${Html.text(it.name)}</span></label>"
    }}</div>"

    private fun layers(p: ToolPath) = "<div class=\"panel\" data-panel=\"layers\"><label class=\"slider\"><output></output><input type=\"range\" data-layer min=\"1\" max=\"${p.layers.size}\" value=\"${p.layers.size}\" aria-label=\"${tr(R.string.model_layer)}\"></label></div>"

    private fun colors() = "<div class=\"panel swatches\" data-panel=\"color\" aria-label=\"${tr(R.string.model_color)}\" hidden><button type=\"button\" data-color=\"\" aria-pressed=\"true\">${tr(R.string.model_color_own)}</button>${
        listOf(R.string.model_color_blue to "#8ab4f8", R.string.model_color_white to "#e8e8e8", R.string.model_color_gray to "#9a9da3", R.string.model_color_black to "#46464b", R.string.model_color_red to "#d9534f", R.string.model_color_orange to "#f29d4b", R.string.model_color_yellow to "#f2cf4a", R.string.model_color_green to "#5fb878", R.string.model_color_pink to "#f191b8", R.string.model_color_wood to "#c49a6c").joinToString("") { (name, c) ->
            "<button type=\"button\" data-color=\"$c\" aria-pressed=\"false\" aria-label=\"${tr(name)}\" style=\"--c:$c\"></button>"
        }}</div>"

    private fun cut() = "<div class=\"panel\" data-panel=\"cut\" hidden><div class=\"axes\" role=\"group\" aria-label=\"${tr(R.string.model_cut_direction)}\"><button type=\"button\" data-axis=\"2\" aria-pressed=\"true\">${tr(R.string.model_height)}</button><button type=\"button\" data-axis=\"0\" aria-pressed=\"false\">${tr(R.string.model_width)}</button><button type=\"button\" data-axis=\"1\" aria-pressed=\"false\">${tr(R.string.model_depth)}</button></div>" +
        "<label class=\"slider\"><output></output><input type=\"range\" data-cut min=\"0\" max=\"1000\" value=\"500\" aria-label=\"${tr(R.string.model_cut_position)}\"></label></div>"

    /** [kind] dice a model.js che cosa fa: una vista, un interruttore, un riquadro da aprire o un'azione. */
    private class Button(val kind: String, val value: String, @StringRes val label: Int, val icon: String, val on: Boolean = false)

    private fun bar(buttons: List<Button>): String {
        val (views, rest) = buttons.partition { it.kind == "view" }
        return "<nav class=\"bar\">" + listOf(views, rest).filter { it.isNotEmpty() }.joinToString("") { row ->
            "<div class=\"row\">${row.joinToString("") { b ->
                "<button type=\"button\" data-${b.kind}=\"${b.value}\"${if (b.kind == "act" || b.kind == "view") "" else " aria-pressed=\"${b.on}\""}><svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"${b.icon}\"/></svg>${tr(b.label)}</button>"
            }}</div>"
        } + "</nav>"
    }

    private const val CUBE = "M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9"
    private const val STACK = "M12 4l9 4.5-9 4.5-9-4.5zM3 12.5l9 4.5 9-4.5M3 16.5l9 4.5 9-4.5"
    private val VIEWS = listOf(
        Button("view", "corner", R.string.model_view_corner, CUBE),
        Button("view", "top", R.string.model_view_top, "M5 9h14v11H5zM12 2v5M9.5 4.5L12 7l2.5-2.5"),
        Button("view", "front", R.string.model_view_front, "M5 4h14v11H5zM12 22v-5M9.5 19.5L12 17l2.5 2.5"),
        Button("view", "side", R.string.model_view_side, "M4 5h11v14H4zM22 12h-5M19.5 9.5L17 12l2.5 2.5"),
    )
    private val WIRE = Button("toggle", "wire", R.string.model_wire, "M4 4h16v16H4zM4 12h16M12 4v16M4 12l8-8M4 20L20 4M12 20l8-8")
    private val EDGES = Button("toggle", "edges", R.string.model_edges, CUBE)
    private val FLOOR = Button("toggle", "floor", R.string.model_floor, "M7 7h10l5 11H2zM12 7v11M4.5 12.5h15", true)
    private val CUT = Button("toggle", "cut", R.string.model_cut_button, "M4 8l8-4.5L20 8v8.5L12 21l-8-4.5zM2 12.5h20")
    private val MEASURE = Button("toggle", "measure", R.string.model_measure, "M3 16.5L16.5 3 21 7.5 7.5 21zM7 12.5l2 2M10 9.5l3 3M13 6.5l2 2")
    private val COLOR = Button("panel", "color", R.string.model_color, "M12 3c4 5 6 7.5 6 11a6 6 0 0 1-12 0c0-3.5 2-6 6-11z")
    private val PIECES = Button("panel", "pieces", R.string.model_objects, STACK)
    private val KINDS = Button("panel", "pieces", R.string.model_paths, "M4 6h2M4 12h2M4 18h2M10 6h10M10 12h10M10 18h10")
    private val SHEETS = Button("panel", "pieces", R.string.model_levels, STACK)
    private val LAYERS = Button("panel", "layers", R.string.model_print_layers, STACK, true)
    private val WHOLE = Button("act", "whole", R.string.model_whole, "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5")
    private val CLOSER = Button("act", "closer", R.string.model_closer, "M12 5v14M5 12h14")
    private val FARTHER = Button("act", "farther", R.string.model_farther, "M5 12h14")
}
