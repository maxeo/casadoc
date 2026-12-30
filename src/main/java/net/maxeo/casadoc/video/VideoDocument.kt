package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.text
import java.io.File
import java.util.UUID

/** `video.json`, il montaggio di un Video CasaDoc (docs/casadoc-format.md, §8): i file si dicono con l'id del loro allegato. */
object VideoDocument {
    const val VERSION = 1
    const val COVER = "images/cover.jpg"

    /** Oltre cento giorni non è un video: i conti sui tempi restano lontani dal limite dei numeri. */
    private const val LONGEST = 10_000_000_000_000L
    private const val MAX_TEXT = 20_000

    /**
     * Il montaggio scritto in [data], di un casadoc estratto in [folder]; null se non si legge o non torna. Un pezzo che cita un allegato che
     * non c'è resta, con un file che manca: l'editor lo mostra così.
     */
    fun read(data: ByteArray, id: String, name: String, folder: File, attachments: List<ManifestItem>): VideoProject? = try {
        val files = attachments.associate { it.id to File(folder, it.file) }
        val o = parse(data)
        if ((o["version"] as? JsonNumber)?.double != VERSION.toDouble()) null
        else VideoProjects.read(o.with("id", JsonText(id)).with("name", JsonText(name)).with("changed", JsonNumber(0L)),
            Names({ it.name }, { x -> if (CasadocFormat.validItemId(x)) files[x] ?: File(folder, "attachments/$x") else throw JsonException("source") })).let(::checked)
    } catch (e: JsonException) {
        null
    } catch (e: CasadocException) {
        null
    }

    internal fun parse(data: ByteArray) = Json.parse(CasadocFormat.utf8(data, CasadocFormat.VIDEO)) as? JsonObject ?: throw JsonException("oggetto")

    /** [project] da scrivere: [sources] dà l'id dell'allegato di ogni file; un file che non c'è più ha un id che non porta a niente. */
    fun write(project: VideoProject, sources: Map<File, String>, unused: Collection<String>): JsonObject {
        val o = VideoProjects.write(project, Names({ sources[it] ?: lost(it) }, ::File))
        return o.without("id").without("name").without("changed").without(ProjectNeeds.FIELD).with("cover", JsonText(COVER))
            .let { if (unused.isEmpty()) it else it.with("unused", JsonArray(unused.map(::JsonText))) }
    }

    /** Quanti byte pesa [p] scritto: più di [CasadocFormat.MAX_JSON_BYTES] non si salva. */
    fun weight(p: VideoProject) = Json.write(write(p, emptyMap(), emptyList())).toByteArray().size

    /** Gli allegati che il montaggio ha smesso di usare, tenuti finché l'editor è aperto. */
    internal fun unused(o: JsonObject) = (o["unused"] as? JsonArray)?.items.orEmpty().mapNotNull { it.text }

    /** I nomi che dipendono dal montaggio, e che [requires] rifà a ogni salvataggio. */
    val FEATURES = setOf(CasadocFormat.TRACKS, CasadocFormat.EDITING)

    /**
     * Quello che va in `richiede`: [needs], e le tracce, perché una versione che conosce solo la B e una traccia audio, salvando, perderebbe le altre.
     */
    fun requires(project: VideoProject, needs: List<String> = ProjectNeeds.of(project)): List<String> =
        (if (project.overlays.any { it.track > 1 } || project.sounds.any { it.track > 1 }) listOf(CasadocFormat.TRACKS) else emptyList()) + needs

    private fun lost(file: File) = file.name.takeIf(CasadocFormat::validItemId) ?: UUID.nameUUIDFromBytes(file.path.toByteArray()).toString()

    private class Names(name: (File) -> String, file: (String) -> File) : ProjectNames("source", name, file) {
        override fun word(value: Enum<*>) = value.name.lowercase()
    }

    private fun span(start: Long, end: Long) = start in 0 until end && end <= LONGEST

    /**
     * Quello che viene da un file non è fidato: tempi e misure devono stare dove l'editor li metterebbe. Un effetto, una scritta o un audio che
     * non torna si lascia, un pezzo sbagliato invece cambierebbe tutto il video, e una zona nascosta mostrerebbe quello che copre: allora il montaggio non si legge.
     */
    private fun checked(p: VideoProject): VideoProject {
        if (p.clips.distinctBy { it.id }.size < p.clips.size) throw JsonException("clips")
        // prima che un pezzo sbagliato se ne vada con le sue zone
        for (o in p.overlays) hidden(o.zones)
        // una forma da tenere fuori dai tempi possibili nemmeno: senza si vedrebbe tutto
        if (KeepEdits.all(p).values.any { k -> k.keys.any { it.at !in -LONGEST..LONGEST } }) throw JsonException(KeepJson.FIELD)
        return p.copy(
            clips = p.clips.map { c ->
                if (!span(c.start, c.end) || c.second?.let { it.offset in -LONGEST..LONGEST } == false) throw JsonException("clips")
                hidden(c.zones + c.second?.zones.orEmpty())
                c.copy(effects = c.effects.filter { span(it.start, it.end) }, second = c.second?.let { s -> s.copy(effects = s.effects?.filter { span(it.start, it.end) }) }, transition = c.transition?.takeIf { it.length in 1..LONGEST },
                    sound = c.sound.copy(gain = gain(c.sound.gain)), patches = patches(c.patches))
            },
            titles = p.titles.filter { span(it.start, it.end) && it.text.length <= MAX_TEXT }.distinctBy { it.id }
                .map { it.copy(x = it.x.coerceIn(0f, 1f), y = it.y.coerceIn(0f, 1f)) },
            sounds = p.sounds.filter { span(it.start, it.end) && it.at in 0..LONGEST }.distinctBy { it.id }.map { it.copy(gain = gain(it.gain)) },
            overlays = p.overlays.filter { span(it.start, it.end) && it.at in 0..LONGEST }.distinctBy { it.id }
                .map { o -> o.copy(sound = o.sound.copy(gain = gain(o.sound.gain)), effects = o.effects.filter { span(it.start, it.end) }, patches = patches(o.patches)) },
        ).let(OverlayEdits::settle).let(Tracks::compact)
    }

    /** Una zona nascosta fuori dai tempi possibili non si può lasciare: si vedrebbe quello che copre. */
    private fun hidden(zones: List<HiddenZone>) {
        if (zones.any { z -> (z.keys.map { it.at } + z.start + z.end).any { it !in -LONGEST..LONGEST } }) throw JsonException("zones")
    }

    private fun patches(all: List<FramePatch>) = all.filter { PatchEdits.sound(it, LONGEST) }.take(PatchEdits.MOST)

    private fun gain(value: Float) = value.coerceIn(-60f, 24f)
}
