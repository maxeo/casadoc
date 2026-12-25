package net.maxeo.casadoc.edit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Come si vede un testo mentre lo si scrive; [script] è il nome in web/src/editor.ts. */
enum class TextMode(val script: String) {
    /** Il Markdown già impaginato: i segni si vedono solo dove sta il cursore. */
    LIVE("live"),

    /** A spaziatura fissa, coi colori della sintassi e i numeri di riga. */
    CODE("code"),
    PLAIN("plain"),
}

/** Quello che serve ai pulsanti; [formats] sono i nomi dei comandi accesi dove sta il cursore. */
data class EditorState(val undo: Boolean = false, val redo: Boolean = false, val searching: Boolean = false, val formats: Set<String> = emptySet())

/**
 * Un testo che si scrive in una pagina web (ui/edit/TextPage.kt), con gli a capo tutti `\n`. La pagina lo manda poco dopo ogni
 * modifica; prima di salvare o di uscire si aspetta [latest]. Se la pagina cade, un'altra riparte da qui.
 */
class LiveText(
    text: String, val name: String, val markdown: Boolean, mode: TextMode,
    /** Dove comincia il cursore. */
    cursor: Int = 0,
    /** I nomi delle immagini che il testo può mostrare. */
    val images: Set<String> = emptySet(),
    private val onChange: () -> Unit,
) {
    /** La pagina che lo mostra; vive con lui e non con la schermata, così girando il telefono restano anche Annulla e il punto. */
    interface Page {
        /** Si fa dare il testo di adesso, che arriva a [received]. */
        suspend fun send()
        fun run(command: String, argument: String? = null)
        fun close()
    }

    var page: Page? = null

    var text = text
        private set
    var selection = cursor to cursor
        private set

    /** Dove comincia la prima riga in vista. */
    var top = 0
        private set
    var state by mutableStateOf(EditorState())
    var mode by mutableStateOf(mode)
        private set

    /** Se si può vedere impaginato: con un testo lungo ogni lettera si farebbe aspettare. */
    val canLive get() = markdown && text.length <= MAX_LIVE

    fun received(text: String, from: Int, to: Int, top: Int) {
        val changed = text != this.text
        this.text = text
        selection = from.coerceIn(0, text.length) to to.coerceIn(0, text.length)
        this.top = top.coerceIn(0, text.length)
        if (changed) onChange()
    }

    /** Il testo con anche le ultime lettere scritte. */
    suspend fun latest(): String {
        page?.send()
        return text
    }

    fun show(mode: TextMode) {
        this.mode = mode
        page?.run("mode", mode.script)
    }

    fun close() {
        page?.close()
        page = null
    }

    companion object {
        const val MAX_LIVE = 60_000

        /** Come si apre un file; [code] è l'ultima scelta fatta per il Markdown. */
        fun modeOf(name: String, length: Int, code: Boolean) = when {
            TextFiles.isMarkdown(name) -> if (code || length > MAX_LIVE) TextMode.CODE else TextMode.LIVE
            TextFiles.isCode(name) -> TextMode.CODE
            else -> TextMode.PLAIN
        }
    }
}
