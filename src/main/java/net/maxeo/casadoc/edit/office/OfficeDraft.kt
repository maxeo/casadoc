package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import java.io.File

/** Le correzioni in corso, per riprenderle dopo che l'app è stata chiusa: i cambi stanno qui, il file di partenza accanto. */
class OfficeDraft(
    val target: EditTarget, val name: String,
    /** L'impronta del file quando lo si è aperto o salvato. */
    val digest: String,
    val steps: List<Step>,
    /** Quanti [steps] valgono, e quanti ne valevano nel file salvato; -1 se da lì si è andati per un'altra strada. */
    val position: Int, val saved: Int,
    /** Il paragrafo o la cella che si stava correggendo. */
    val chosen: String?,
) {
    fun write(file: File) {
        val o = JsonObject("name" to JsonText(name), "digest" to JsonText(digest), "position" to JsonNumber(position.toLong()), "saved" to JsonNumber(saved.toLong()),
            "chosen" to chosen?.let(::JsonText), "steps" to JsonArray(steps.map { it.json() }), *target.fields())
        val temp = File(file.path + ".new")
        temp.writeText(Json.compact(o))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    companion object {
        const val FILE = "draft.json"

        /** La bozza in [file], o null se non c'è o non si legge. */
        fun read(file: File): OfficeDraft? = runCatching {
            if (!file.isFile) return null
            val o = Json.parse(file.readText()) as JsonObject
            fun number(name: String) = (o[name] as JsonNumber).raw.toInt()
            OfficeDraft(EditTarget.of(o), o["name"].text!!, o["digest"].text!!, (o["steps"] as JsonArray).items.map(Step::of), number("position"), number("saved"), o["chosen"].text)
        }.getOrNull()
    }
}
