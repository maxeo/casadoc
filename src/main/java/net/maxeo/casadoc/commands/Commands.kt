package net.maxeo.casadoc.commands

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import kotlin.math.abs

/** Un comando che non si può fare: [field] è il valore che manca o non va; null se il comando non c'è. */
class BadCommand(val command: String, val field: String? = null) : Exception("$command ${field.orEmpty()}")

/**
 * Un valore di un comando: come si chiama, che cos'è ([kind]) e fin dove va ([limits], da mostrare a chi lo sceglie). Quello che viene da fuori e non sta nei
 * limiti si rifiuta; quello dell'app ci si riporta, perché un dito può andare un poco oltre.
 */
class Field<T : Any>(
    val name: String, val kind: String, val limits: JsonObject = JsonObject(), val optional: Boolean = false,
    internal val write: (T) -> JsonValue, internal val fit: (T) -> T = { it }, internal val read: (JsonValue) -> T?,
) {
    infix fun of(value: T?) = Given(this, value)

    /** Lo stesso, ma può mancare. */
    fun maybe() = Field(name, kind, limits, true, write, fit, read)

    companion object {
        fun flag(name: String) = Field(name, "flag", write = { v: Boolean -> JsonBool(v) }) { (it as? JsonBool)?.value }

        fun number(name: String, range: ClosedFloatingPointRange<Float>) = Field(name, "number", limits(range.start.toDouble(), range.endInclusive.toDouble()), write = { v: Float -> JsonNumber(v.toString()) }, fit = { it.coerceIn(range) }) { v -> v.number?.toFloat()?.takeIf { it in range } }

        fun whole(name: String, range: IntRange) = Field(name, "whole", limits(range.first.toDouble(), range.last.toDouble()), write = { v: Int -> JsonNumber(v.toLong()) }, fit = { it.coerceIn(range) }) { v -> v.number?.takeIf { it % 1.0 == 0.0 && it >= range.first && it <= range.last }?.toInt() }

        /** Un tempo o una durata, in microsecondi. */
        fun time(name: String, range: LongRange = 0..DAY) = Field(name, "time", limits(range.first.toDouble(), range.last.toDouble()), write = { v: Long -> JsonNumber(v) }, fit = { it.coerceIn(range) }) { v -> v.number?.takeIf { it % 1.0 == 0.0 && it >= range.first && it <= range.last }?.toLong() }

        fun text(name: String, most: Int, blank: Boolean = false) = Field(name, "text", JsonObject("most" to JsonNumber(most.toLong())), write = { v: String -> JsonText(v) }, fit = { it.take(most) }) { v -> v.text?.takeIf { it.length <= most && (blank || it.isNotBlank()) } }

        /** Il nome di una cosa che c'è già: se non c'è, il comando non fa niente. */
        fun id(name: String) = Field(name, "id", write = { v: String -> JsonText(v) }) { v -> v.text?.takeIf { it.length in 1..ID } }

        fun ids(name: String, most: Int = 2000, each: Int = ID) = Field(name, "ids", JsonObject("most" to JsonNumber(most.toLong())), write = { v: List<String> -> JsonArray(v.map(::JsonText)) }) { v -> (v as? JsonArray)?.items?.takeIf { it.size in 1..most }?.map { x -> x.text?.takeIf { it.length in 1..each } ?: return@Field null } }

        fun color(name: String) = Field(name, "color", write = { v: Int -> JsonText("#%06x".format(v and 0xffffff)) }, fit = { it and 0xffffff }) { v -> v.text?.takeIf(COLOR::matches)?.substring(1)?.toInt(16) }

        fun <E : Enum<E>> choice(name: String, all: List<E>) = Field(name, "choice", JsonObject("of" to JsonArray(all.map { JsonText(it.name) })), write = { v: E -> JsonText(v.name) }) { v -> all.find { it.name == v.text } }

        fun spot(name: String) = Field(name, "spot", write = { v: Spot -> numbers(v.x, v.y) }) { v -> v.numbers(2)?.let { Spot(it[0], it[1]) } }

        /** Una linea: le coordinate una dopo l'altra. */
        fun line(name: String, least: Int = 1, most: Int = 20_000) = Field(name, "line", limits(least.toDouble(), most.toDouble()), write = { v: List<Spot> -> numbers(*v.flatMap { listOf(it.x, it.y) }.toDoubleArray()) }, fit = { it.take(most) }) { v ->
            (v as? JsonArray)?.items?.size?.takeIf { it % 2 == 0 && it / 2 in least..most }?.let { v.numbers(it) }?.let { n -> List(n.size / 2) { Spot(n[it * 2], n[it * 2 + 1]) } }
        }

        fun box(name: String) = Field(name, "box", write = { v: Box -> numbers(v.left, v.top, v.right, v.bottom) }) { v -> v.numbers(4)?.takeIf { it[2] > it[0] && it[3] > it[1] }?.let { Box(it[0], it[1], it[2], it[3]) } }

        /** Come si muove: i sei numeri di [Affine]; quello che schiaccia tutto su una linea, o ingrandisce senza misura, non si accetta. */
        fun way(name: String) = Field(name, "way", write = { v: Affine -> numbers(v.a, v.b, v.c, v.d, v.e, v.f) }) { v -> v.numbers(6)?.let { Affine(it[0], it[1], it[2], it[3], it[4], it[5]) }?.takeIf { w -> abs(w.a * w.e - w.b * w.d) in 1e-6..1e6 } }

        /** Un oggetto con una forma sua: [read] lo controlla, e lancia se non va. */
        fun <T : Any> data(name: String, kind: String, limits: JsonObject = JsonObject(), write: (T) -> JsonValue, read: (JsonObject) -> T?) = Field(name, kind, limits, write = write) { v -> (v as? JsonObject)?.let { o -> runCatching { read(o) }.getOrNull() } }

        /** Quanto può essere lungo il nome di un file per chi lo manda: dal browser è tutto il suo posto. */
        const val PLACE = 4000
        private const val ID = 200
        private const val DAY = 86_400_000_000L
        private const val FAR = 1e6
        private val COLOR = Regex("#[0-9a-fA-F]{6}")

        private fun limits(from: Double, to: Double) = JsonObject("from" to JsonNumber(from), "to" to JsonNumber(to))
        private fun numbers(vararg v: Double) = JsonArray(v.map { JsonNumber(it) })
        private val JsonValue.number get() = (this as? JsonNumber)?.double?.takeIf { it.isFinite() }
        private fun JsonValue.numbers(count: Int) = (this as? JsonArray)?.items?.takeIf { it.size == count }?.map { x -> x.number?.takeIf { abs(it) <= FAR } ?: return null }
    }
}

/** Un valore per il suo campo. */
class Given internal constructor(val field: Field<*>, val value: Any?)

/** I valori di un comando, già controllati. */
class Values internal constructor(private val all: Map<String, Any>) {
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> maybe(f: Field<T>) = all[f.name] as T?
    operator fun <T : Any> get(f: Field<T>): T = checkNotNull(maybe(f)) { f.name }
}

/**
 * Una cosa che si può fare in un editor. [S] è la sessione su cui si fa; [live]: si può mandare anche a metà gesto, e i passi restano uno solo. Quello che fa sta
 * in [act], che riceve anche se il gesto è ancora in corso.
 */
class Command<S>(val name: String, val fields: List<Field<*>>, val live: Boolean, internal val act: S.(Values, Boolean) -> Unit) {
    /** Il comando pronto, coi valori dell'app. */
    operator fun invoke(vararg given: Given): Order<S> {
        val by = given.associateBy { it.field.name }
        return Order(this, Values(fields.mapNotNull { f -> fitted(f, by[f.name]?.value)?.let { f.name to it } }.toMap()))
    }

    private fun <T : Any> fitted(f: Field<T>, v: Any?): T? {
        @Suppress("UNCHECKED_CAST")
        if (v != null) return f.fit(v as T)
        require(f.optional) { "$name: manca ${f.name}" }
        return null
    }

    internal fun read(o: JsonObject): Order<S> {
        o.fields.keys.firstOrNull { k -> k != DO && fields.none { it.name == k } }?.let { throw BadCommand(name, it) }
        return Order(this, Values(fields.mapNotNull { f ->
            val v = o[f.name] ?: if (f.optional) return@mapNotNull null else throw BadCommand(name, f.name)
            f.name to (f.read(v) ?: throw BadCommand(name, f.name))
        }.toMap()))
    }

    /** Com'è fatto, per chi lo deve offrire. */
    fun describe() = JsonObject(DO to JsonText(name), "live" to JsonBool(live), "fields" to JsonArray(fields.map { f -> JsonObject(linkedMapOf<String, JsonValue>("name" to JsonText(f.name), "kind" to JsonText(f.kind), "optional" to JsonBool(f.optional)) + f.limits.fields) }))

    companion object {
        /** Il campo col nome del comando. */
        const val DO = "do"
    }
}

/** Un comando coi suoi valori: si fa, o si scrive in JSON. */
class Order<S> internal constructor(val command: Command<S>, val values: Values) {
    fun write() = JsonObject(linkedMapOf<String, JsonValue>(Command.DO to JsonText(command.name)) + command.fields.mapNotNull { f -> written(f)?.let { f.name to it } })
    private fun <T : Any> written(f: Field<T>) = values.maybe(f)?.let(f.write)
}

/** Tutti i comandi di un editor: l'app e il browser modificano solo con questi. */
abstract class Commands<S> {
    private val list = LinkedHashMap<String, Command<S>>()
    val all: Collection<Command<S>> get() = list.values

    protected fun command(name: String, vararg fields: Field<*>, live: Boolean = false, act: S.(Values, Boolean) -> Unit) = Command(name, fields.toList(), live, act).also { check(list.put(name, it) == null) { name } }

    /** Il comando scritto in [v]; [BadCommand] se non è di questi, o se un valore non sta nei suoi limiti. */
    fun read(v: JsonValue): Order<S> {
        val o = v as? JsonObject ?: throw BadCommand("")
        val name = o[Command.DO].text.orEmpty()
        return (list[name] ?: throw BadCommand(name.take(40))).read(o)
    }

    fun describe() = JsonArray(all.map { it.describe() })
}
