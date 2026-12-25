package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import java.io.ByteArrayOutputStream

/** Dal byte [at] della voce [part], [old] diventa [new]. */
class Splice(val part: String, val at: Int, val old: ByteArray, val new: ByteArray) {
    constructor(part: String, at: Int, old: String, new: String) : this(part, at, old.toByteArray(), new.toByteArray())
}

/**
 * Un cambio che Annulla toglie tutto insieme. Le posizioni sono quelle di prima del cambio; [place] è il paragrafo o la cella che riguarda,
 * e [structural] dice che dopo quel posto non indica più la stessa cosa.
 */
class Step(val place: String, val structural: Boolean, splices: List<Splice>) {
    val splices = splices.sortedBy { it.at }

    fun apply(parts: MutableMap<String, ByteArray>, back: Boolean = false) {
        for ((part, all) in splices.groupBy { it.part }) {
            var shift = 0
            parts[part] = patch(parts.getValue(part), if (!back) all else all.map { s -> Splice(part, s.at + shift, s.new, s.old).also { shift += s.new.size - s.old.size } })
        }
    }

    fun json() = JsonObject("place" to JsonText(place), "kind" to JsonText(if (structural) "blocks" else "text"), "changes" to JsonArray(splices.map {
        JsonObject("part" to JsonText(it.part), "at" to JsonNumber(it.at.toLong()), "old" to JsonText(String(it.old)), "new" to JsonText(String(it.new)))
    }))

    companion object {
        fun of(v: JsonValue): Step = (v as JsonObject).let { o ->
            Step(o["place"].text!!, o["kind"].text == "blocks", (o["changes"] as JsonArray).items.map { x ->
                (x as JsonObject).let { Splice(it["part"].text!!, (it["at"] as JsonNumber).raw.toInt(), it["old"].text!!, it["new"].text!!) }
            })
        }

        /** [splices] sono in ordine e non si toccano. Se quello che c'è non è quello atteso si ferma: meglio che rovinare il file. */
        fun patch(bytes: ByteArray, splices: List<Splice>): ByteArray {
            val out = ByteArrayOutputStream(maxOf(32, bytes.size + splices.sumOf { it.new.size - it.old.size }))
            var from = 0
            for (s in splices) {
                check(s.at >= from && s.at + s.old.size <= bytes.size && s.old.indices.all { bytes[s.at + it] == s.old[it] }) { "cambio fuori posto" }
                out.write(bytes, from, s.at - from)
                out.write(s.new)
                from = s.at + s.old.size
            }
            out.write(bytes, from, bytes.size - from)
            return out.toByteArray()
        }
    }
}
