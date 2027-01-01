package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.photoedit.ProjectJson
import net.maxeo.casadoc.photoedit.Trick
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

/** Come si scrivono in un montaggio i file che usa, nel campo [field], e i nomi di effetti e disposizioni. */
internal open class ProjectNames(val field: String, val name: (File) -> String, val file: (String) -> File) {
    open fun word(value: Enum<*>) = value.name

    /** Nei progetti dell'app: i percorsi del telefono. */
    companion object PATHS : ProjectNames("file", File::getPath, ::File)
}

/** I video in lavorazione, un file per progetto in [folder]. Le riprese e i video di partenza stanno dov'erano. */
open class VideoProjects(private val folder: File, private val now: () -> Long = System::currentTimeMillis) {
    /** Dal più recente; quelli che non si leggono si saltano, senza toccarli. */
    @Synchronized fun list(): List<VideoProject> = folder.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull(::read).sortedByDescending { it.changed }

    @Synchronized open fun load(id: String): VideoProject? = read(file(id))

    /** Scrive [project] e lo restituisce con la data di adesso. */
    @Synchronized open fun save(project: VideoProject): VideoProject {
        val saved = project.copy(changed = now())
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("cartella dei progetti")
        val aside = File(folder, "${project.id}.tmp")
        try {
            FileOutputStream(aside).use {
                it.write(Json.write(write(saved)).toByteArray())
                it.fd.sync()
            }
            Files.move(aside.toPath(), file(project.id).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            // resta solo se qualcosa è andato storto, per esempio a disco pieno
            aside.delete()
        }
        return saved
    }

    fun create(name: String, clips: List<Clip> = emptyList()) = save(VideoProject(newId(), name, clips))

    /** Aggiunge un pezzo in fondo a un progetto; null se non c'è più. */
    @Synchronized fun append(id: String, clip: Clip): VideoProject? = append(id, listOf(clip))

    /** I pezzi di una ripresa entrano insieme: è una modifica sola. */
    @Synchronized fun append(id: String, clips: List<Clip>): VideoProject? = load(id)?.let { save(OverlayEdits.settle(it.copy(clips = it.clips + clips))) }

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

        internal fun validId(id: String) = ID.matches(id)

        fun newId() = UUID.randomUUID().toString()

        internal fun write(p: VideoProject, names: ProjectNames = ProjectNames, needs: List<String> = ProjectNeeds.of(p)) = JsonObject(
            "version" to JsonNumber(1L), ProjectNeeds.FIELD to if (needs.isEmpty()) null else JsonArray(needs.map(::JsonText)), "id" to JsonText(p.id), "name" to JsonText(p.name), "changed" to JsonNumber(p.changed),
            "clips" to JsonArray(p.clips.map { c ->
                JsonObject(
                    "id" to JsonText(c.id), names.field to JsonText(names.name(c.file)), "start" to JsonNumber(c.start), "end" to JsonNumber(c.end), "still" to flag(c.still),
                    "second" to c.second?.let {
                        JsonObject(writeLook(it.look, names).fields + mapOf(
                            names.field to JsonText(names.name(it.file)), "offset" to JsonNumber(it.offset),
                            "moves" to JsonArray(it.moves.map { move -> JsonObject("at" to JsonNumber(move.at), "look" to writeLook(move.look, names)) }),
                        ) + listOfNotNull(it.effects?.let { own -> "effects" to effects(own, names) }, ZoneJson.write(it.zones, names)?.let { "zones" to it }, KeepJson.write(it.keep, names)?.let { KeepJson.FIELD to it }))
                    },
                    "framing" to c.framing?.let {
                        JsonObject("initial" to writeFraming(it.initial), "moves" to JsonArray(it.moves.map { move ->
                            JsonObject("at" to JsonNumber(move.at), "framing" to writeFraming(move.framing))
                        }))
                    },
                    "effects" to effects(c.effects, names),
                    "transition" to c.transition?.let { JsonObject("kind" to JsonText(names.word(it.kind)), "length" to JsonNumber(it.length)) },
                    "sound" to sound(c.sound), "made" to c.made?.let { writeMade(it, names) }, "turn" to turn(c.pose), "mirror" to only(c.pose.mirror), "speed" to speed(c), "zones" to ZoneJson.write(c.zones, names),
                    "patches" to PatchJson.write(c.patches, names), KeepJson.FIELD to KeepJson.write(c.keep, names),
                )
            }),
            "titles" to JsonArray(p.titles.map {
                JsonObject("id" to JsonText(it.id), "text" to JsonText(it.text), "start" to JsonNumber(it.start), "end" to JsonNumber(it.end), "x" to number(it.x), "y" to number(it.y),
                    "style" to it.style?.orNull()?.let { style -> writeStyle(style, names) }, "caption" to only(it.caption))
            }),
            "sounds" to JsonArray(p.sounds.map {
                JsonObject("id" to JsonText(it.id), names.field to JsonText(names.name(it.file)), "at" to JsonNumber(it.at), "start" to JsonNumber(it.start), "end" to JsonNumber(it.end), "gain" to number(it.gain), "duck" to flag(it.duck), "track" to track(it.track),
                    "recorded" to only(it.recorded), "clean" to only(it.clean), "voice" to only(it.voice), "fadeIn" to fade(it.fadeIn), "fadeOut" to fade(it.fadeOut))
            }),
            // sempre, anche vuoti: salvando un documento quello che manca resterebbe com'era
            "overlays" to JsonArray(p.overlays.map { o ->
                JsonObject(writeLook(o.look, names).fields + mapOf(
                    "id" to JsonText(o.id), names.field to JsonText(names.name(o.file)), "at" to JsonNumber(o.at), "start" to JsonNumber(o.start), "end" to JsonNumber(o.end),
                    "still" to flag(o.still), "moves" to JsonArray(o.moves.map { JsonObject("at" to JsonNumber(it.at), "look" to writeLook(it.look, names)) }),
                    "sound" to sound(o.sound), "effects" to effects(o.effects, names),
                ) + listOfNotNull(track(o.track)?.let { "track" to it }, o.made?.let { "made" to writeMade(it, names) }, turn(o.pose)?.let { "turn" to it }, only(o.pose.mirror)?.let { "mirror" to it }, speed(o)?.let { "speed" to it }, ZoneJson.write(o.zones, names)?.let { "zones" to it },
                    PatchJson.write(o.patches, names)?.let { "patches" to it }, KeepJson.write(o.keep, names)?.let { KeepJson.FIELD to it }))
            }),
            "hiddenFirst" to flag(p.hiddenFirst), "hiddenSecond" to flag(p.hiddenSecond), "mutedFirst" to flag(p.mutedFirst),
            "hiddenTracks" to tracks(p.hiddenTracks), "mutedTracks" to tracks(p.mutedTracks), "mutedSounds" to tracks(p.mutedSounds),
            "shape" to p.shape?.let { JsonText(names.word(it)) }, "fill" to only(p.fill), "fadeIn" to fade(p.fadeIn), "fadeOut" to fade(p.fadeOut),
        )

        /** I campi che ci sono solo se servono: salvando un documento, quelli che non si scrivono si tolgono. */
        internal val OPTIONAL = listOf(ProjectNeeds.FIELD, "hiddenTracks", "mutedTracks", "mutedSounds", "shape", "fill", "fadeIn", "fadeOut")

        /** La traccia si scrive solo se non è la prima, e gli elenchi se non sono vuoti: con una B e un audio il file è quello di prima. */
        private fun track(n: Int) = if (n == 1) null else JsonNumber(n.toLong())

        private fun tracks(all: Set<Int>) = if (all.isEmpty()) null else JsonArray(all.sorted().map { JsonNumber(it.toLong()) })

        private fun fade(length: Long) = if (length > 0) JsonNumber(length) else null

        private fun readFade(o: JsonObject, name: String) = ((o[name] as? JsonNumber)?.raw?.toLongOrNull() ?: 0).coerceIn(0, Fades.MAX)

        private fun turn(pose: Pose) = if (pose.turn == 0) null else JsonNumber(pose.turn.toLong())

        private fun readPose(o: JsonObject) = Pose.of((o["turn"] as? JsonNumber)?.raw?.toIntOrNull() ?: 0, o.flag("mirror"))

        private fun speed(s: FileSpan) = if (s.speed == 1f) null else number(s.speed)

        /** Fuori dai limiti vale il limite; una foto non ne ha una. */
        private fun readSpeed(o: JsonObject) = if (o.flag("still")) 1f else Speed.of((o["speed"] as? JsonNumber)?.double?.toFloat() ?: 1f)

        private fun readTrack(value: JsonValue?) = (value as? JsonNumber)?.raw?.toIntOrNull()?.takeIf { it >= 1 }

        private fun JsonObject.tracks(name: String) = (this[name] as? JsonArray)?.items.orEmpty().mapNotNull(::readTrack).toSet()

        private fun effects(all: List<Effect>, names: ProjectNames) =
            JsonArray(all.map { writeEffect(it, names) })

        private fun readEffects(o: JsonObject) = o.list("effects").mapNotNull(::readEffect)

        private fun sound(s: ClipSound) = JsonObject("gain" to number(s.gain), "muted" to flag(s.muted), "clean" to flag(s.clean), "voice" to flag(s.voice))

        private fun readSound(o: JsonObject) = (o["sound"] as? JsonObject)?.let { ClipSound(it.float("gain"), it.flag("muted"), it.flag("clean"), it.flag("voice")) } ?: ClipSound()

        private fun writeMade(m: MadePhoto, names: ProjectNames) = JsonObject("original" to JsonText(names.name(m.original)), "layers" to JsonText(names.name(m.layers)))

        /** Di una foto soltanto. Se non si capisce si lascia: quello che si vede è il file del pezzo. */
        private fun readMade(o: JsonObject, names: ProjectNames) = (o["made"] as? JsonObject)?.takeIf { o.flag("still") }?.let {
            try {
                MadePhoto(names.file(it.string("original")), names.file(it.string("layers")))
            } catch (e: JsonException) {
                null
            }
        }

        private fun readMoves(o: JsonObject) = o.list("moves").mapNotNull { m -> (m["look"] as? JsonObject)?.let { PairMove(m.long("at"), readLook(it)) } }.sortedBy { it.at }.distinctBy { it.at }

        /** Quello che una versione più nuova sa fare e questa no (un effetto, una transizione) si salta; ma se il progetto dice in `needs` che così si rovinerebbe, non si legge. Una zona nascosta che non si capisce non si salta mai ([ZoneJson]), e nemmeno la parte da tenere ([KeepJson]). */
        internal fun read(value: JsonValue, names: ProjectNames = ProjectNames): VideoProject {
            val p = value as? JsonObject ?: throw JsonException("progetto")
            if (ProjectNeeds.unknown(p).isNotEmpty()) throw JsonException(ProjectNeeds.FIELD)
            return VideoProject(p.string("id"), p.string("name"), p.list("clips").map { c ->
                Clip(
                    c.string("id"), names.file(c.string(names.field)), c.long("start"), c.long("end"), c.flag("still"),
                    (c["second"] as? JsonObject)?.let { s ->
                        SecondView(names.file(s.string(names.field)), s.long("offset"), readLook(s), readMoves(s), if (s["effects"] == null) null else readEffects(s), zones = ZoneJson.read(s), keep = KeepJson.read(s))
                    },
                    readEffects(c),
                    (c["transition"] as? JsonObject)?.let { t -> named<TransitionKind>(t["kind"].text)?.let { Transition(it, t.long("length")) } },
                    readSound(c),
                    (c["framing"] as? JsonObject)?.let { f ->
                        FramingTrack(readFraming(f["initial"]), f.list("moves").map { FramingMove(it.long("at"), readFraming(it["framing"])) }
                            .sortedBy { it.at }.distinctBy { it.at })
                    },
                    readMade(c, names),
                    readPose(c),
                    readSpeed(c),
                    ZoneJson.read(c),
                    PatchJson.read(c, names),
                    KeepJson.read(c),
                ).also { if (it.length <= 0) throw JsonException("pezzo vuoto") }
            }, p.list("titles").map { Title(it.string("id"), it.string("text"), it.long("start"), it.long("end"), it.float("x"), it.float("y"), readStyle(it["style"]), it.flag("caption")) },
                p.list("sounds").map { Sound(it.string("id"), names.file(it.string(names.field)), it.long("at"), it.long("start"), it.long("end"), it.float("gain"), it.flag("duck"), readTrack(it["track"]) ?: 1,
                    it.flag("recorded"), it.flag("clean"), it.flag("voice"), readFade(it, "fadeIn"), readFade(it, "fadeOut")) }, p.long("changed"),
                p.list("overlays").map { o ->
                    Overlay(o.string("id"), names.file(o.string(names.field)), o.long("at"), o.long("start"), o.long("end"), o.flag("still"), readLook(o), readMoves(o), readSound(o), readEffects(o), readTrack(o["track"]) ?: 1, readMade(o, names), readPose(o), readSpeed(o), ZoneJson.read(o),
                        PatchJson.read(o, names), KeepJson.read(o))
                }.filter { it.length > 0 }, p.flag("hiddenFirst"), p.flag("hiddenSecond"), p.flag("mutedFirst"), p.tracks("hiddenTracks") - 1, p.tracks("mutedTracks"), p.tracks("mutedSounds"),
                named<VideoShape>(p["shape"].text), p.flag("fill"), readFade(p, "fadeIn"), readFade(p, "fadeOut"))
                .let(SoundEdits::settle).let(Tracks::compact)
        }

        /** Le regolazioni si scrivono solo dove servono: senza, il file è quello di prima. */
        private fun writeEffect(e: Effect, names: ProjectNames) = JsonObject(
            "kind" to JsonText(names.word(e.kind)), "start" to JsonNumber(e.start), "end" to JsonNumber(e.end),
            "amount" to number(e.amount).takeIf { e.amount != 1f },
            "tuning" to e.tuning.takeIf { e.kind == EffectKind.COLOR }?.let {
                JsonObject("brightness" to number(it.brightness), "contrast" to number(it.contrast), "saturation" to number(it.saturation), "warmth" to number(it.warmth))
            },
            "key" to e.key.takeIf { e.kind == EffectKind.KEY }?.let {
                JsonObject("color" to JsonText("#%06x".format(it.color)), "tolerance" to number(it.tolerance), "softness" to number(it.softness), "spill" to number(it.spill))
            },
            "grade" to e.grade.takeIf { e.kind == EffectKind.GRADE }?.let { all -> JsonArray(all.map(::writeGraded)) },
            "style" to e.style.takeIf { e.kind == EffectKind.STYLE }?.let { JsonText(names.word(it)) },
            "size" to e.size.takeIf { e.kind == EffectKind.STYLE }?.let(::number),
        )

        /** Le regolazioni si scrivono come nei file dell'editor di foto. */
        private fun writeGraded(g: Graded) = ProjectJson.adjustment(g.adjustment).let { if (g.strength == 1f) it else it.with("strength", number(g.strength)) }

        /** Una regolazione che qui non si capisce si salta, come un effetto. */
        private fun readGraded(o: JsonObject): Graded? {
            val a = runCatching { ProjectJson.adjustment(o) }.getOrNull()?.takeIf(Grade::takes) ?: return null
            return Graded(a, o.float("strength", 1f).coerceIn(0f, 1f))
        }

        private fun readEffect(o: JsonObject): Effect? {
            val kind = named<EffectKind>(o["kind"].text) ?: return null
            val tuning = (o["tuning"] as? JsonObject)?.takeIf { kind == EffectKind.COLOR }?.let { t ->
                fun part(name: String) = t.float(name, 0f).coerceIn(-1f, 1f)
                ColorTuning(part("brightness"), part("contrast"), part("saturation"), part("warmth"))
            }
            val key = (o["key"] as? JsonObject)?.takeIf { kind == EffectKind.KEY }?.let { k ->
                val plain = ColorKey()
                fun part(name: String, fallback: Float) = k.float(name, fallback).coerceIn(0f, 1f)
                ColorKey(k["color"].text?.takeIf(COLOR::matches)?.drop(1)?.toInt(16) ?: plain.color,
                    part("tolerance", plain.tolerance), part("softness", plain.softness), part("spill", plain.spill))
            }
            val grade = if (kind != EffectKind.GRADE) emptyList() else o.list("grade").mapNotNull(::readGraded).distinctBy { it.adjustment::class }
            val style = if (kind != EffectKind.STYLE) Trick.DOTS else named<Trick>(o["style"].text)?.takeIf { it in EffectKind.STYLES } ?: return null
            val size = if (kind != EffectKind.STYLE) .3f else o.float("size", .3f).coerceIn(0f, 1f)
            return Effect(kind, o.long("start"), o.long("end"), o.float("amount", 1f).coerceIn(0f, 1f), tuning ?: ColorTuning(), key ?: ColorKey(), grade, style, size)
        }

        private val COLOR = Regex("#[0-9a-fA-F]{6}")

        internal fun encode(look: PairLook): String = Json.write(writeLook(look, ProjectNames))

        internal fun decodeLook(text: String?): PairLook? = runCatching { readLook(Json.parse(text!!) as JsonObject) }.getOrNull()

        /** Un effetto da solo, senza i suoi tempi; per leggerlo non servono. */
        internal fun effect(e: Effect) = writeEffect(e, ProjectNames).without("start").without("end")
        internal fun effect(o: JsonObject) = readEffect(o.with("start", JsonNumber(0L)).with("end", JsonNumber(0L)))
        internal fun look(l: PairLook) = writeLook(l, ProjectNames)
        internal fun look(o: JsonObject) = readLook(o)
        internal fun style(s: TitleStyle) = writeStyle(s, ProjectNames)
        internal fun style(o: JsonObject) = readStyle(o) ?: TitleStyle()

        private fun writeLook(look: PairLook, names: ProjectNames) = JsonObject(
            "layout" to JsonText(names.word(look.layout)), "x" to number(look.x), "y" to number(look.y), "swapped" to flag(look.swapped),
            "shape" to JsonText(names.word(look.shape)), "size" to number(look.size), "corner" to number(look.corner),
            "border" to JsonText(names.word(look.border)), "first" to writeFraming(look.first), "other" to writeFraming(look.other),
            "split" to number(look.split), "tilt" to number(look.tilt),
            // solo se ci sono: coi movimenti registrati le disposizioni sono migliaia
            "feather" to look.feather.takeIf { it != 0f }?.let(::number), "opacity" to look.opacity.takeIf { it != 1f }?.let(::number),
        )

        private fun readLook(o: JsonObject) = PairLook(
            named<PairLayout>(o["layout"].text) ?: PairLayout.INSET,
            o.float("x", .78f).coerceIn(0f, 1f), o.float("y", .28f).coerceIn(0f, 1f), o.flag("swapped"),
            named<PairShape>(o["shape"].text) ?: PairShape.TALL, o.float("corner", 0f).coerceIn(0f, 1f),
            o.float("size", .32f).coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE),
            named<PairBorder>(o["border"].text) ?: PairBorder.WHITE, readFraming(o["first"]), readFraming(o["other"]),
            o.float("split", .5f).coerceIn(PairLook.MIN_SPLIT, 1 - PairLook.MIN_SPLIT), o.float("tilt", 0f),
            o.float("feather", 0f).coerceIn(0f, 1f), o.float("opacity", 1f).coerceIn(0f, 1f),
        )

        private fun writeFraming(f: Framing) = JsonObject("x" to number(f.x), "y" to number(f.y), "zoom" to number(f.zoom))

        private fun readFraming(value: JsonValue?): Framing {
            val f = value as? JsonObject ?: return Framing()
            return Framing(f.float("x", .5f).coerceIn(0f, 1f), f.float("y", .5f).coerceIn(0f, 1f), f.float("zoom", 1f).coerceIn(1f, 4f))
        }

        /** Solo quello che è diverso dallo stile di sempre. */
        private fun writeStyle(s: TitleStyle, names: ProjectNames): JsonObject {
            val plain = TitleStyle()
            return JsonObject(
                "size" to if (s.size == plain.size) null else number(s.size), "color" to if (s.color == plain.color) null else JsonNumber(s.color.toLong()),
                "back" to if (s.back == plain.back) null else JsonText(names.word(s.back)), "bold" to if (s.bold) null else flag(false),
                "align" to if (s.align == plain.align) null else JsonText(names.word(s.align)),
            )
        }

        /** Un valore che non si conosce resta quello di sempre. */
        private fun readStyle(value: JsonValue?): TitleStyle? {
            val o = value as? JsonObject ?: return null
            val plain = TitleStyle()
            return TitleStyle(
                (o["size"] as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(TitleStyle.SIZE) ?: plain.size,
                (o["color"] as? JsonNumber)?.double?.toInt()?.coerceIn(0, 0xFFFFFF) ?: plain.color,
                named<TitleBack>(o["back"].text) ?: plain.back, (o["bold"] as? JsonBool)?.value ?: plain.bold, named<TitleAlign>(o["align"].text) ?: plain.align,
            ).orNull()
        }

        private inline fun <reified T : Enum<T>> named(name: String?) = enumValues<T>().find { it.name.equals(name, ignoreCase = true) }
        private fun flag(on: Boolean) = JsonBool(on)

        /** Si scrive solo se è acceso: senza, il file è quello di prima. */
        private fun only(on: Boolean) = if (on) flag(true) else null
        private fun number(value: Float) = JsonNumber(value.toString())
        private fun JsonObject.string(name: String) = this[name].text ?: throw JsonException(name)
        private fun JsonObject.long(name: String) = (this[name] as? JsonNumber)?.raw?.toLongOrNull() ?: throw JsonException(name)
        private fun JsonObject.float(name: String) = (this[name] as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: throw JsonException(name)
        private fun JsonObject.float(name: String, fallback: Float) = if (this[name] == null) fallback else float(name)
        private fun JsonObject.flag(name: String) = (this[name] as? JsonBool)?.value ?: false
        private fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()
    }
}
