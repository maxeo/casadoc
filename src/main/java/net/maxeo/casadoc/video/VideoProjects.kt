package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** I video in lavorazione, un file per progetto in [folder]. Le riprese e i video di partenza stanno dov'erano. */
class VideoProjects(private val folder: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Dal più recente; quelli che non si leggono si saltano, senza toccarli. */
    @Synchronized fun list(): List<VideoProject> = folder.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull(::read).sortedByDescending { it.changed }

    @Synchronized fun load(id: String): VideoProject? = read(file(id))

    /** Scrive [project] e lo restituisce con la data di adesso. */
    @Synchronized fun save(project: VideoProject): VideoProject {
        val saved = project.copy(changed = now())
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cartella dei progetti")
        val aside = File(folder, "${project.id}.tmp")
        FileOutputStream(aside).use {
            it.write(Json.write(write(saved)).toByteArray())
            it.fd.sync()
        }
        Files.move(aside.toPath(), file(project.id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return saved
    }

    fun create(name: String, clips: List<Clip> = emptyList()) = save(VideoProject(newId(), name, clips))

    /** Aggiunge un pezzo in fondo a un progetto; null se non c'è più. */
    @Synchronized fun append(id: String, clip: Clip): VideoProject? = load(id)?.let { save(it.plus(clip)) }

    /** Toglie il progetto, non i video che usa. */
    @Synchronized fun delete(id: String) {
        file(id).delete()
    }

    private fun file(id: String): File {
        require(ID.matches(id))
        return File(folder, "$id.json")
    }

    private fun read(file: File): VideoProject? = try {
        read(Json.parse(file.readText())).takeIf { it.id == file.nameWithoutExtension }
    } catch (e: IOException) {
        null
    } catch (e: JsonException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        private val ID = Regex("[0-9a-f-]{1,40}")

        fun newId() = UUID.randomUUID().toString()

        internal fun write(p: VideoProject) = JsonObject(
            "version" to JsonNumber(1L), "id" to JsonText(p.id), "name" to JsonText(p.name), "changed" to JsonNumber(p.changed),
            "clips" to JsonArray(p.clips.map { c ->
                JsonObject(
                    "id" to JsonText(c.id), "file" to path(c.file), "start" to JsonNumber(c.start), "end" to JsonNumber(c.end), "still" to flag(c.still),
                    "second" to c.second?.let {
                        JsonObject("file" to path(it.file), "offset" to JsonNumber(it.offset), "layout" to JsonText(it.layout.name), "x" to number(it.x), "y" to number(it.y), "swapped" to flag(it.swapped))
                    },
                    "effects" to JsonArray(c.effects.map { JsonObject("kind" to JsonText(it.kind.name), "start" to JsonNumber(it.start), "end" to JsonNumber(it.end)) }),
                    "transition" to c.transition?.let { JsonObject("kind" to JsonText(it.kind.name), "length" to JsonNumber(it.length)) },
                    "sound" to JsonObject("gain" to number(c.sound.gain), "muted" to flag(c.sound.muted), "clean" to flag(c.sound.clean), "voice" to flag(c.sound.voice)),
                )
            }),
            "titles" to JsonArray(p.titles.map {
                JsonObject("id" to JsonText(it.id), "text" to JsonText(it.text), "start" to JsonNumber(it.start), "end" to JsonNumber(it.end), "x" to number(it.x), "y" to number(it.y))
            }),
            "sounds" to JsonArray(p.sounds.map {
                JsonObject("id" to JsonText(it.id), "file" to path(it.file), "at" to JsonNumber(it.at), "start" to JsonNumber(it.start), "end" to JsonNumber(it.end), "gain" to number(it.gain), "duck" to flag(it.duck))
            }),
        )

        /** Quello che una versione più nuova sa fare e questa no (un effetto, una transizione) si salta. */
        internal fun read(value: JsonValue): VideoProject {
            val p = value as? JsonObject ?: throw JsonException("progetto")
            return VideoProject(p.string("id"), p.string("name"), p.list("clips").map { c ->
                Clip(
                    c.string("id"), File(c.string("file")), c.long("start"), c.long("end"), c.flag("still"),
                    (c["second"] as? JsonObject)?.let { s ->
                        SecondView(File(s.string("file")), s.long("offset"), named<PairLayout>(s["layout"].text) ?: PairLayout.INSET, s.float("x"), s.float("y"), s.flag("swapped"))
                    },
                    c.list("effects").mapNotNull { e -> named<EffectKind>(e["kind"].text)?.let { Effect(it, e.long("start"), e.long("end")) } },
                    (c["transition"] as? JsonObject)?.let { t -> named<TransitionKind>(t["kind"].text)?.let { Transition(it, t.long("length")) } },
                    (c["sound"] as? JsonObject)?.let { ClipSound(it.float("gain"), it.flag("muted"), it.flag("clean"), it.flag("voice")) } ?: ClipSound(),
                ).also { if (it.length <= 0) throw JsonException("pezzo vuoto") }
            }, p.list("titles").map { Title(it.string("id"), it.string("text"), it.long("start"), it.long("end"), it.float("x"), it.float("y")) },
                p.list("sounds").map { Sound(it.string("id"), File(it.string("file")), it.long("at"), it.long("start"), it.long("end"), it.float("gain"), it.flag("duck")) }, p.long("changed"))
        }

        private inline fun <reified T : Enum<T>> named(name: String?) = enumValues<T>().find { it.name == name }
        private fun path(file: File) = JsonText(file.path)
        private fun flag(on: Boolean) = JsonBool(on)
        private fun number(value: Float) = JsonNumber(value.toString())
        private fun JsonObject.string(name: String) = this[name].text ?: throw JsonException(name)
        private fun JsonObject.long(name: String) = (this[name] as? JsonNumber)?.raw?.toLongOrNull() ?: throw JsonException(name)
        private fun JsonObject.float(name: String) = (this[name] as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: throw JsonException(name)
        private fun JsonObject.flag(name: String) = (this[name] as? JsonBool)?.value ?: false
        private fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()
    }
}
