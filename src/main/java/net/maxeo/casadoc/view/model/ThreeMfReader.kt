package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.io.File

/** 3MF: gli oggetti del piatto, ognuno al suo posto e col suo colore; se dentro c'è già il G-code di Bambu si mostra quello. */
object ThreeMfReader {
    fun read(file: File, limit: Int = MeshBuilder.LIMIT): Model = read(file.content(), limit)

    fun read(file: Content, limit: Int = MeshBuilder.LIMIT): Model = OfficePackage.open(file).use { pack ->
        val code = pack.names.filter { it.startsWith("Metadata/", true) && it.endsWith(".gcode", true) }.minWithOrNull(compareBy({ it.length }, { it }))
        if (code != null) return GcodeReader.read(pack.open(code)!!, thumbnail(pack), plates = pack.names.count { it.endsWith(".gcode", true) })
        val main = pack.related("", "3dmodel") ?: pack.names.firstOrNull { it.endsWith(".model", true) } ?: throw UnreadableException(tr(R.string.model_damaged, "3MF"))
        val paints = SlicerColors.read(pack)
        val parts = HashMap<String, ThreeMfPart>()
        fun part(name: String) = parts.getOrPut(name.lowercase()) { ThreeMfPart.read(pack, name, paints) }
        val root = part(main)
        val builder = MeshBuilder(limit)
        val scene = Scene(builder, paints, ::part)
        val items = root.items.ifEmpty { root.objects.keys.map { ThreeMfPart.Placed(it, null, IDENTITY) } }
        for (i in items) if (i.printable) scene.place(root, i, null, null, scaled(root.unit), 0)
        // tutto spento: meglio mostrarlo che dire che non c'è niente
        if (builder.total == 0L) for (i in items) scene.place(root, i, null, null, scaled(root.unit), 0)
        val facts = root.metadata.mapNotNull { (k, v) -> LABELS[k]?.let { Fact(tr(it), v) } }
        return Model(builder.build(), facts, builder.warnings(), thumbnail = thumbnail(pack))
    }

    private val LABELS = mapOf("Title" to R.string.common_title, "Designer" to R.string.pdf_author, "Application" to R.string.common_program)

    private fun thumbnail(pack: OfficePackage): PageResource? {
        val name = pack.related("", "thumbnail") ?: pack.names.firstOrNull { it.equals("Metadata/plate_1.png", true) } ?: pack.names.firstOrNull { it.equals("Metadata/thumbnail.png", true) } ?: return null
        if (pack.size(name) > 8 shl 20) return null
        val bytes = pack.bytes(name) ?: return null
        return imageType(bytes)?.let { PageResource(it, bytes) }
    }

    private fun scaled(unit: Double) = DoubleArray(12) { IDENTITY[it] * unit }

    /** Dodici numeri, tre righe per gli assi e una per lo spostamento, come li scrive il 3MF. */
    internal val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0)

    /** Prima [a], poi [b]. */
    private fun product(a: DoubleArray, b: DoubleArray) = DoubleArray(12) { i ->
        val r = i / 3
        val c = i % 3
        a[3 * r] * b[c] + a[3 * r + 1] * b[3 + c] + a[3 * r + 2] * b[6 + c] + if (r == 3) b[9 + c] else 0.0
    }

    private class Scene(private val builder: MeshBuilder, private val paints: SlicerColors, private val part: (String) -> ThreeMfPart) {
        private var visits = 0
        private var pieces = 0

        /** Disegna un oggetto e quelli di cui è fatto; [name] e [extruder] sono quelli dell'oggetto che lo contiene. */
        fun place(from: ThreeMfPart, item: ThreeMfPart.Placed, name: String?, extruder: Int?, outer: DoubleArray, depth: Int) {
            // un file può mettere un oggetto dentro sé stesso, o moltiplicarlo all'infinito
            if (depth > 16 || ++visits > 20_000) throw UnreadableException(tr(R.string.model_too_many_pieces))
            val home = item.path?.let(part) ?: from
            val o = home.objects[item.id] ?: return
            val at = product(item.transform, outer)
            val label = paints.names[item.id]?.takeIf { depth > 0 || o.mesh != null } ?: o.name.ifEmpty { null } ?: name ?: paints.names[item.id]
            val tool = paints.extruders[item.id] ?: extruder
            o.mesh?.let { draw(it, o, label, tool, at) }
            for (c in o.components) place(home, c, label, tool, at, depth + 1)
        }

        private fun draw(mesh: ThreeMfPart.Mesh, o: ThreeMfPart.Item, name: String?, extruder: Int?, m: DoubleArray) {
            pieces++
            val color = o.color.takeIf { it != 0 } ?: paints.filament(extruder ?: if (paints.colors.isEmpty()) 0 else 1)
            builder.separate()
            builder.group("${name ?: tr(R.string.model_object)}${if (o.count++ > 0) " (${o.count})" else ""}", if (color == 0 && pieces > 1) Palette.at(pieces - 1) else color)
            // una trasformazione che specchia rovescia anche le facce
            val mirrored = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6]) < 0
            val v = DoubleArray(9)
            val xyz = mesh.points.xyz
            for (t in 0 until mesh.count) {
                for (k in 0..2) {
                    val i = mesh.triangles[3 * t + if (mirrored && k > 0) 3 - k else k]
                    if (i < 0 || i >= mesh.points.count) v[3 * k] = Double.NaN
                    else for (a in 0..2) v[3 * k + a] = xyz[3 * i] * m[a] + xyz[3 * i + 1] * m[3 + a] + xyz[3 * i + 2] * m[6 + a] + m[9 + a]
                }
                builder.color = mesh.colors?.get(t) ?: 0
                builder.triangle(v)
            }
            builder.color = 0
        }
    }
}
