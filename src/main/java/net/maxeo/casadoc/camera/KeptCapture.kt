package net.maxeo.casadoc.camera

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File
import java.io.FileOutputStream

/**
 * Una ripresa finita e non ancora salvata, scritta accanto ai suoi filmati: lo stato dell'attività non basta, perché Android lo prende prima
 * che la ripresa si chiuda, lo butta se l'app si chiude del tutto e non accetta una lista lunga di movimenti.
 */
internal class KeptCapture(val request: CameraRequest, val name: String, val place: List<String>, val project: VideoProject) {
    fun write(file: File) {
        val text = Json.write(JsonObject(
            "request" to words(request.encode()), "name" to JsonText(name), "place" to words(place), "project" to VideoProjects.write(project),
        ))
        val temp = File(file.parentFile, "${file.name}.part")
        FileOutputStream(temp).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        check(temp.renameTo(file))
    }

    companion object {
        /** Accanto alla ripresa [video]. */
        fun file(video: File) = File(video.parentFile, "${video.nameWithoutExtension}.json")

        /** Quella rimasta in [folder] coi filmati interi. Le altre descrizioni si tolgono: i loro filmati sono già andati al loro posto. */
        fun find(folder: File): KeptCapture? = folder.listFiles { f -> f.extension == "json" }.orEmpty().sortedByDescending { it.lastModified() }
            .firstNotNullOfOrNull { file -> read(file) ?: null.also { file.delete() } }

        private fun read(file: File): KeptCapture? = runCatching {
            val o = Json.parse(file.readText()) as JsonObject
            KeptCapture(checkNotNull(CameraRequest.decode(texts(o["request"]))), checkNotNull(o["name"].text), texts(o["place"]),
                VideoProjects.read(checkNotNull(o["project"]))).takeIf { kept -> kept.project.files.all { it.length() > 0 } }
        }.getOrNull()

        private fun words(values: List<String>) = JsonArray(values.map(::JsonText))

        private fun texts(value: Any?) = (value as JsonArray).items.map { (it as JsonText).value }
    }
}
