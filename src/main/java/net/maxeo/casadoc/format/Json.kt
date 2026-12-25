package net.maxeo.casadoc.format

/**
 * JSON scritto qui: rigoroso (RFC 8259), senza sorprese con i file altrui. I campi restano nel loro ordine e i numeri
 * come sono scritti, così riscrivendo un file i dati che l'app non conosce tornano uguali. Oltre [Json.MAX_DEPTH]
 * livelli si rifiuta, invece di finire lo stack.
 */
sealed interface JsonValue

data object JsonNull : JsonValue
data class JsonBool(val value: Boolean) : JsonValue
data class JsonText(val value: String) : JsonValue
data class JsonArray(val items: List<JsonValue>) : JsonValue

data class JsonNumber(val raw: String) : JsonValue {
    constructor(value: Long) : this(value.toString())
    constructor(value: Double) :
        this(if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString())

    /** Infinito se non ci sta (1e999): chi legge controlla. */
    val double: Double get() = raw.toDouble()
}

data class JsonObject(val fields: Map<String, JsonValue> = emptyMap()) : JsonValue {
    constructor(vararg fields: Pair<String, JsonValue?>) :
        this(LinkedHashMap<String, JsonValue>().apply { for ((k, v) in fields) if (v != null) put(k, v) })

    /** Il campo; null se manca o vale null. */
    operator fun get(name: String): JsonValue? = fields[name]?.takeIf { it !== JsonNull }

    /** Una copia col campo cambiato (al suo posto) o aggiunto in fondo. */
    fun with(name: String, value: JsonValue): JsonObject = JsonObject(LinkedHashMap(fields).apply { put(name, value) })

    fun without(name: String): JsonObject = JsonObject(LinkedHashMap(fields).apply { remove(name) })
}

val JsonValue?.text: String? get() = (this as? JsonText)?.value

class JsonException(message: String) : Exception(message)

object Json {
    const val MAX_DEPTH = 64

    fun parse(text: String): JsonValue = Parser(text.removePrefix("\uFEFF")).document()

    /** JSON leggibile, rientrato di due spazi, con l'a capo in fondo. */
    fun write(value: JsonValue): String = StringBuilder().also { write(value, it, 0) }.append('\n').toString()

    /** JSON senza spazi. */
    fun compact(value: JsonValue): String = StringBuilder().also { write(value, it, null) }.toString()

    // level: il rientro, o null per il JSON senza spazi
    private fun write(v: JsonValue, out: StringBuilder, level: Int?) {
        val next = level?.plus(1)
        fun line(n: Int?) {
            if (n == null) return
            out.append('\n')
            repeat(n) { out.append("  ") }
        }
        when (v) {
            JsonNull -> out.append("null")
            is JsonBool -> out.append(v.value)
            is JsonNumber -> out.append(v.raw)
            is JsonText -> quote(v.value, out)
            is JsonArray -> {
                if (v.items.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                v.items.forEachIndexed { i, x ->
                    if (i > 0) out.append(',')
                    line(next)
                    write(x, out, next)
                }
                line(level)
                out.append(']')
            }
            is JsonObject -> {
                if (v.fields.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                var first = true
                for ((k, x) in v.fields) {
                    if (!first) out.append(',')
                    first = false
                    line(next)
                    quote(k, out)
                    out.append(if (level == null) ":" else ": ")
                    write(x, out, next)
                }
                line(level)
                out.append('}')
            }
        }
    }

    private fun quote(s: String, out: StringBuilder) {
        out.append('"')
        s.forEachIndexed { i, c ->
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                // caratteri di controllo e metà di coppie: in UTF-8 si perderebbero
                c < ' ' || c.isHighSurrogate() && s.getOrNull(i + 1)?.isLowSurrogate() != true ||
                    c.isLowSurrogate() && s.getOrNull(i - 1)?.isHighSurrogate() != true ->
                    out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
    }

    private class Parser(private val s: String) {
        private var at = 0

        fun document(): JsonValue {
            val v = value(0)
            space()
            if (at != s.length) fail()
            return v
        }

        private fun fail(): Nothing = throw JsonException("JSON non valido al carattere ${at + 1}")

        private fun peek(): Char? = s.getOrNull(at)

        private fun space() {
            while (at < s.length && (s[at] == ' ' || s[at] == '\n' || s[at] == '\r' || s[at] == '\t')) at++
        }

        private fun value(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) fail()
            space()
            return when (peek()) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> JsonText(string())
                't' -> word("true", JsonBool(true))
                'f' -> word("false", JsonBool(false))
                'n' -> word("null", JsonNull)
                else -> number()
            }
        }

        private fun word(w: String, v: JsonValue): JsonValue {
            if (!s.startsWith(w, at)) fail()
            at += w.length
            return v
        }

        private fun obj(depth: Int): JsonObject {
            val out = LinkedHashMap<String, JsonValue>()
            at++
            space()
            if (peek() == '}') {
                at++
                return JsonObject(out)
            }
            while (true) {
                space()
                if (peek() != '"') fail()
                val name = string()
                space()
                if (peek() != ':') fail()
                at++
                out[name] = value(depth + 1)
                space()
                val c = peek()
                if (c != ',' && c != '}') fail()
                at++
                if (c == '}') return JsonObject(out)
            }
        }

        private fun array(depth: Int): JsonArray {
            val out = ArrayList<JsonValue>()
            at++
            space()
            if (peek() == ']') {
                at++
                return JsonArray(out)
            }
            while (true) {
                out.add(value(depth + 1))
                space()
                val c = peek()
                if (c != ',' && c != ']') fail()
                at++
                if (c == ']') return JsonArray(out)
            }
        }

        private fun string(): String {
            at++
            val out = StringBuilder()
            while (true) {
                val c = peek() ?: fail()
                if (c < ' ') fail()
                at++
                if (c == '"') return out.toString()
                if (c != '\\') {
                    out.append(c)
                    continue
                }
                val e = peek() ?: fail()
                at++
                when (e) {
                    '"', '\\', '/' -> out.append(e)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        var code = 0
                        repeat(4) {
                            val x = peek()
                            val d = if (x != null && x < '\u0080') Character.digit(x, 16) else -1
                            if (d < 0) fail()
                            code = code * 16 + d
                            at++
                        }
                        out.append(code.toChar())
                    }
                    else -> fail()
                }
            }
        }

        private fun number(): JsonNumber {
            val from = at
            fun digits() {
                val a = at
                while (at < s.length && s[at] in '0'..'9') at++
                if (a == at) fail()
            }
            if (peek() == '-') at++
            if (peek() == '0') at++ else digits()
            if (peek() == '.') {
                at++
                digits()
            }
            if (peek() == 'e' || peek() == 'E') {
                at++
                if (peek() == '+' || peek() == '-') at++
                digits()
            }
            return JsonNumber(s.substring(from, at))
        }
    }
}
