package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text

/**
 * Le zone nascoste in un progetto. Qui, al contrario di effetti e passaggi, quello che non si capisce non si salta: il progetto non si legge, e un documento si
 * apre in sola lettura. Coprire tutto sembrerebbe prudente, ma salvando si perderebbe per sempre che cosa c'era da nascondere.
 */
internal object ZoneJson {
    private const val FIELD = "zones"

    /** Null se non ce ne sono: allora il file è quello di prima. */
    fun write(zones: List<HiddenZone>, names: ProjectNames): JsonArray? = if (zones.isEmpty()) null else JsonArray(zones.map { z ->
        JsonObject(
            "id" to JsonText(z.id), "start" to JsonNumber(z.start), "end" to JsonNumber(z.end), "kind" to JsonText(names.word(z.kind)), "shape" to JsonText(names.word(z.shape)),
            "points" to points(z.points),
            "keys" to JsonArray(z.keys.map { k ->
                JsonObject("at" to JsonNumber(k.at), "x" to number(k.x), "y" to number(k.y), "scale" to number(k.scale), "turn" to number(k.turn), "points" to k.points?.let(::points))
            }),
        )
    })

    private fun number(value: Float) = JsonNumber(value.toString())

    /** Uno dopo l'altro, x e y: con le coppie peserebbero il doppio. */
    private fun points(all: List<PairPoint>) = JsonArray(all.flatMap { listOf(number(it.x), number(it.y)) })

    fun read(o: JsonObject): List<HiddenZone> {
        val all = o[FIELD] ?: return emptyList()
        val zones = items(all).map(::zone)
        if (zones.size > HiddenZone.MOST || zones.distinctBy { it.id }.size < zones.size) throw JsonException(FIELD)
        return zones
    }

    private fun items(value: JsonValue?): List<JsonValue> = (value as? JsonArray)?.items ?: throw JsonException(FIELD)

    private fun zone(value: JsonValue): HiddenZone {
        val o = value as? JsonObject ?: throw JsonException(FIELD)
        val shape = named<ZoneShape>(o["shape"])
        val points = points(o["points"])
        // l'ordine si rimette a posto; due correzioni nello stesso istante no, perché non si sa quale vale
        val keys = items(o["keys"]).map(::key).sortedBy { it.at }
        val zone = HiddenZone(o["id"].text ?: throw JsonException(FIELD), long(o, "start"), long(o, "end"), named<ZoneKind>(o["kind"]), shape, points, keys).untwisted()
        if (!ZoneEdits.sound(zone)) throw JsonException(FIELD)
        return zone
    }

    private fun key(value: JsonValue): ZoneKey {
        val o = value as? JsonObject ?: throw JsonException(FIELD)
        return ZoneKey(long(o, "at"), float(o["x"]), float(o["y"]), float(o["scale"]), float(o["turn"]), o["points"]?.let(::points))
    }

    private fun points(value: JsonValue?): List<PairPoint> {
        val all = items(value).map(::float)
        if (all.isEmpty() || all.size % 2 != 0) throw JsonException(FIELD)
        return all.chunked(2) { (x, y) -> PairPoint(x, y) }
    }

    private fun long(o: JsonObject, name: String) = (o[name] as? JsonNumber)?.raw?.toLongOrNull() ?: throw JsonException(FIELD)

    private fun float(value: JsonValue?) = (value as? JsonNumber)?.double?.toFloat()?.takeIf { it.isFinite() } ?: throw JsonException(FIELD)

    private inline fun <reified T : Enum<T>> named(value: JsonValue?): T = enumValues<T>().find { it.name.equals(value.text, ignoreCase = true) } ?: throw JsonException(FIELD)
}
