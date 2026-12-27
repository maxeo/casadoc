package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.EOFException
import java.io.File

/** Modelli 3D e disegni tecnici. Ogni formato diventa una sola geometria, che la pagina (model.js) disegna. */
object ModelReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        return try {
            val known = FileTypes.extensionOf(name).takeIf { it in EXTENSIONS }
            when (known ?: guess(file)) {
                "3mf" -> ModelSource(ThreeMfReader.read(file))
                "obj" -> ModelSource(ObjReader.read(file))
                "ply" -> ModelSource(PlyReader.read(file))
                "glb", "gltf" -> ModelSource(GltfReader.read(file))
                "gcode", "bgcode" -> ModelSource(GcodeReader.read(file))
                "dxf" -> DxfReader.read(file).let { FixedSource(ModelPage.drawing(it), it.warnings) }
                "step", "stp" -> FixedSource(ModelPage.card(StepReader.read(file)))
                else -> ModelSource(StlReader.read(file))
            }
        } catch (e: EOFException) {
            throw UnreadableException(tr(R.string.model_incomplete), e)
        }
    }

    /** Il formato di un file arrivato senza estensione, da come comincia. */
    private fun guess(file: Content): String {
        val head = ByteArray(2048)
        val start = String(head, 0, file.stream().use { it.fill(head) }, Charsets.ISO_8859_1)
        return when {
            start.startsWith("glTF") || start.trimStart().startsWith("{") -> "glb"
            start.startsWith("PK") -> "3mf"
            start.startsWith("GCDE") -> "bgcode"
            start.startsWith("ply") -> "ply"
            start.trimStart().startsWith("ISO-10303-21") -> "step"
            Regex("^\\s*0\\s+SECTION").containsMatchIn(start) -> "dxf"
            Regex("(?m)^(G[0-9]+ |M[0-9]+ |; ?generated)").containsMatchIn(start) -> "gcode"
            Regex("(?m)^v +[-0-9.]").containsMatchIn(start) -> "obj"
            else -> "stl"
        }
    }

    private val EXTENSIONS = setOf("stl", "3mf", "obj", "ply", "glb", "gltf", "gcode", "bgcode", "dxf", "step", "stp")
}

private class ModelSource(private val model: Model) : PageSource() {
    override val info = PageInfo(Layout.CANVAS, "model", warnings = model.warnings, script = true)

    override fun html(part: Int) = ModelPage.model(model)

    override fun resource(name: String): PageResource? = when {
        name == "thumbnail" -> model.thumbnail
        name.startsWith("image/") -> name.removePrefix("image/").toIntOrNull()?.let(model.images::getOrNull)
        else -> model.geometry.resource(name)
    }
}

private class FixedSource(private val page: String, warnings: List<String> = emptyList()) : PageSource() {
    override val info = PageInfo(Layout.CANVAS, "model", warnings = warnings, script = true)

    override fun html(part: Int) = page
}
