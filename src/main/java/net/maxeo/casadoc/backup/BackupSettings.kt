package net.maxeo.casadoc.backup

import android.content.Context
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.AppTheme
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text

/**
 * Le impostazioni e le posizioni che entrano nella copia. Solo quelle di quest'elenco, col loro tipo e i valori possibili: un valore di un
 * altro tipo farebbe chiudere l'app a ogni avvio, e un numero di giorni inventato svuoterebbe il cestino. Il blocco, i collegamenti ai
 * cloud e l'elenco dei file aperti di recente non ci sono, di proposito.
 */
object BackupSettings {
    private val flag = { v: JsonValue -> (v as? JsonBool)?.value }
    private val word = { v: JsonValue -> v.text?.takeIf { it.length <= 100 } }
    private fun number(allowed: List<Int>) = { v: JsonValue -> (v as? JsonNumber)?.raw?.toIntOrNull()?.takeIf { it in allowed } }

    private val known: Map<String, Map<String, (JsonValue) -> Any?>> = mapOf(
        "settings" to mapOf("theme" to word, "start" to word, "confirmTrash" to flag, "keepTrash" to number(AppSettings.TRASH_DAYS), "keepOpened" to flag, "recentFiles" to flag, "updates" to flag, "updateBeta" to flag, "unusedDays" to number(AppSettings.UNUSED_DAYS),
            "quickFormat" to word, "pdfDown" to flag, "readScans" to flag, "resumeVideo" to flag, "videoJump" to number(AppSettings.JUMPS),
            "holdSpeed" to { v -> (v as? JsonNumber)?.raw?.toFloatOrNull()?.takeIf { it in AppSettings.HOLD_SPEEDS } }, "markdownCode" to flag, "wrapCode" to flag, "readAsText" to flag),
        "library" to mapOf("sort" to word, "descending" to flag),
        "files" to mapOf("order" to word, "descending" to flag, "foldersFirst" to flag, "grid" to flag, "hidden" to flag),
        "apps" to mapOf("sort" to word, "descending" to flag),
    )

    /** Quello di [o] che si può scrivere com'è, senza guai. */
    fun valid(o: JsonObject): Map<String, Map<String, Any>> = known.mapValues { (file, keys) ->
        val own = o[file] as? JsonObject ?: JsonObject()
        keys.mapNotNull { (key, read) -> own[key]?.let(read)?.let { key to it } }.toMap()
    }.filterValues { it.isNotEmpty() }

    fun read(app: CasadocApp): JsonObject = JsonObject(
        "settings" to JsonObject(known.mapValues { (file, keys) ->
            val saved = app.getSharedPreferences(file, Context.MODE_PRIVATE).all
            JsonObject(keys.keys.mapNotNull { key ->
                when (val v = saved[key]) {
                    is Boolean -> key to JsonBool(v)
                    is Int -> key to JsonNumber(v.toLong())
                    is Float -> key to JsonNumber(v.toString())
                    is String -> key to JsonText(v)
                    else -> null
                }
            }.toMap())
        }),
        "positions" to JsonArray(app.positions.lines().map(::JsonText)),
        "spoken" to JsonArray(app.speech.bookmarks.lines().map(::JsonText)),
        "books" to JsonArray(app.bookStore.lines().map(::JsonText)),
    )

    /** Dal thread principale: le posizioni si aggiungono sempre, le impostazioni prendono il posto di quelle di qui solo se lo si è chiesto. */
    fun write(app: CasadocApp, extras: JsonObject, settings: Boolean) {
        fun lines(name: String) = (extras[name] as? JsonArray)?.items.orEmpty().mapNotNull { it.text }.takeLast(1000)
        app.positions.add(lines("positions"))
        app.speech.bookmarks.add(lines("spoken"))
        app.bookStore.add(lines("books"))
        if (!settings) return
        for ((file, values) in valid(extras["settings"] as? JsonObject ?: return)) app.getSharedPreferences(file, Context.MODE_PRIVATE).edit().apply {
            for ((key, v) in values) when (v) {
                is Boolean -> putBoolean(key, v)
                is Int -> putInt(key, v)
                is Float -> putFloat(key, v)
                is String -> putString(key, v)
            }
        }.commit()
        app.reloadSettings()
        // il tema lo ricorda Android
        if (app.settings.theme != AppTheme.SYSTEM) app.settings.choose(app.settings.theme)
    }
}
