package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.view.text.Cue
import net.maxeo.casadoc.view.text.SubtitleReader
import net.maxeo.casadoc.view.text.TextFile
import java.io.File
import java.io.IOException

/** I sottotitoli presi da un file: scritte normali, in basso, che si correggono una per una e cambiano stile tutte insieme. */
internal object Captions {
    /** Dove sta il centro: in basso, lasciando il margine. */
    const val Y = .88f
    private const val LENGTH = 3_000_000L
    private const val MAX_LETTERS = 500
    private const val MAX_BYTES = 5_000_000

    /** Le battute di [file], anche in una codifica vecchia; nessuna se non si legge o è troppo grande per essere un file di sottotitoli. */
    fun read(file: File): List<Cue> = try {
        if (file.length() > MAX_BYTES) emptyList() else SubtitleReader.parse(TextFile(file.readBytes()).whole())
    } catch (e: IOException) {
        emptyList()
    }

    /**
     * Le battute di [cues], in millisecondi, come scritte di [p]: chi non dice quando finisce dura fino alla battuta dopo, al più tre secondi.
     * Quello che cade oltre la fine del video si lascia. Lo stile è quello dei sottotitoli che ci sono già.
     */
    fun from(p: VideoProject, cues: List<Cue>, newId: () -> String): List<Title> {
        val style = p.titles.firstOrNull { it.caption }?.style
        val inOrder = cues.sortedBy { it.start }
        val starts = inOrder.map { it.start }.distinct()
        return inOrder.mapNotNull { cue ->
            if (cue.start < 0 || cue.start >= p.length / 1000) return@mapNotNull null
            val start = cue.start * 1000
            val said = if (cue.end > cue.start) cue.end else {
                val next = starts.binarySearch(cue.start).let { starts.getOrNull(it + 1) }
                minOf(next ?: Long.MAX_VALUE, cue.start + LENGTH / 1000)
            }
            val end = minOf(said, p.length / 1000 + 1).times(1000).coerceAtMost(p.length)
            if (end - start < Edits.SHORTEST) null else Title(newId(), cue.text.take(MAX_LETTERS), start, end, .5f, Y, style, caption = true)
        }
    }

    /** Se il montaggio scritto sta ancora nel limite di un Video CasaDoc: si chiede prima di aggiungere. */
    fun fits(p: VideoProject) = Json.write(VideoDocument.write(p, emptyMap(), emptyList())).toByteArray().size <= CasadocFormat.MAX_JSON_BYTES

    fun style(p: VideoProject, style: TitleStyle?) = p.copy(titles = p.titles.map { if (it.caption) it.copy(style = style) else it })

    fun remove(p: VideoProject) = p.copy(titles = p.titles.filterNot { it.caption })
}
