package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text

/**
 * Che cosa deve conoscere chi apre un progetto per non rovinarlo: una versione vecchia salta i campi che non sa e, salvando, li perde. Un progetto dell'app
 * lo dice in `needs`, un Video CasaDoc nel `richiede` del suo manifesto. Chi non conosce uno dei nomi non lo apre, o lo apre in sola lettura.
 */
internal object ProjectNeeds {
    const val FIELD = "needs"

    /**
     * Le novità della 0.4.14, tutte sotto [CasadocFormat.EDITING]: ogni campo nuovo del progetto aggiunge qui la sua condizione, vera se il progetto lo usa,
     * e la stessa in `EDITING_2` di `tools/casadoc.mjs`. Senza, la 0.4.13 aprirebbe il progetto e lo perderebbe salvando.
     */
    private val EDITING: List<(VideoProject) -> Boolean> = listOf(
        // le foto cambiate nell'editor avanzato
        { p -> p.clips.any { it.made != null } || p.overlays.any { it.made != null } },
        // formato del video, pezzi girati e specchiati
        { p -> p.shape != null || p.fill || p.clips.any { it.pose.changes } || p.overlays.any { it.pose.changes } },
        // i pezzi rallentati e accelerati
        { p -> p.clips.any { it.speed != 1f } || p.overlays.any { it.speed != 1f } },
        // il colore e gli stili sui video
        { p -> (p.clips.flatMap { it.effects + it.second?.effects.orEmpty() } + p.overlays.flatMap { it.effects }).any { it.kind == EffectKind.GRADE || it.kind == EffectKind.STYLE } },
        // le scritte con uno stile e i sottotitoli
        { p -> p.titles.any { it.style?.orNull() != null || it.caption } },
        // le zone nascoste: senza, si vedrebbe quello che coprono
        ZoneEdits::any,
        // i fotogrammi ritoccati
        PatchEdits::any,
        // la parte da tenere: senza, si vedrebbe anche il resto
        KeepEdits::any,
        // le dissolvenze agli estremi, e il fermo immagine di due riprese: una foto con sotto un'altra foto
        { p -> p.fadeIn > 0 || p.fadeOut > 0 || p.sounds.any { it.fadeIn > 0 || it.fadeOut > 0 } || p.clips.any { it.still && it.second != null } },
    )

    fun of(p: VideoProject, editing: List<(VideoProject) -> Boolean> = EDITING): List<String> = if (editing.any { it(p) }) listOf(CasadocFormat.EDITING) else emptyList()

    /** I nomi scritti in [o] che questa versione non conosce; un elenco che non si capisce lancia, e il progetto non si apre. */
    fun unknown(o: JsonObject): List<String> {
        val all = o[FIELD] ?: return emptyList()
        return (all as? JsonArray ?: throw JsonException(FIELD)).items.map { it.text ?: throw JsonException(FIELD) }.filter { it !in CasadocFormat.KNOWN_FEATURES }
    }

    /** Se [project], com'è sul disco, è di una versione più nuova di questa. */
    fun newer(project: ByteArray) = try {
        (Json.parse(String(project)) as? JsonObject)?.let(::unknown).orEmpty().isNotEmpty()
    } catch (e: JsonException) {
        false
    }
}
