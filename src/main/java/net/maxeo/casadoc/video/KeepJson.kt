package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText

/**
 * «Tieni» in un progetto: la forma è scritta e letta da [ZoneJson], senza quello che qui non serve. Come una zona nascosta, se non si capisce non si salta: si vedrebbe tutto quello che
 * si era lasciato fuori.
 */
internal object KeepJson {
    const val FIELD = "keep"
    private const val SOFT = "soft"
    private val OWN = listOf("shape", "points", "keys")

    /** Null se non c'è: allora il file è quello di prima. */
    fun write(keep: Keep?, names: ProjectNames): JsonObject? = keep?.let { k ->
        val zone = ZoneJson.write(listOf(k.zone(0, 1)), names)!!.items.single() as JsonObject
        JsonObject(zone.fields.filterKeys { it in OWN }).with(SOFT, JsonNumber(k.soft.toString()))
    }

    fun read(o: JsonObject): Keep? {
        val keep = (o[FIELD] ?: return null) as? JsonObject ?: throw JsonException(FIELD)
        val zone = JsonObject(keep.fields.filterKeys { it in OWN }).with("id", JsonText(Keep.ID)).with("start", JsonNumber(0L)).with("end", JsonNumber(1L)).with("kind", JsonText(ZoneKind.COVER.name))
        val soft = (keep[SOFT] as? JsonNumber)?.double?.toFloat()?.takeIf { it in 0f..1f } ?: throw JsonException(FIELD)
        return Keep.of(ZoneJson.read(JsonObject("zones" to JsonArray(listOf(zone)))).single(), soft)
    }
}
