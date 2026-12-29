package net.maxeo.casadoc.video

import java.io.File

/**
 * Da dove viene una foto cambiata nell'editor avanzato: quella di partenza, che non si tocca mai, e il file coi livelli da cui si continua. Il file del pezzo è
 * il risultato, un'immagine come le altre: chi monta ed esporta non deve sapere niente di questo.
 */
data class MadePhoto(val original: File, val layers: File) {
    val files get() = listOf(original, layers)
}

/** Le foto del montaggio cambiate nell'editor avanzato. Un pezzo si dice col suo id, che resta lo stesso anche passando da una traccia all'altra. */
object PhotoEdits {
    /** Un pezzo che è una foto, su A o su un'altra traccia. */
    class Piece(val id: String, val file: File, val made: MadePhoto?) {
        val original get() = made?.original ?: file
    }

    /** La foto [id]; null se non c'è più, o se è un video. */
    fun find(p: VideoProject, id: String?): Piece? = p.clips.find { it.id == id }?.takeIf { it.still }?.let { Piece(it.id, it.file, it.made) }
        ?: p.overlays.find { it.id == id }?.takeIf { it.still }?.let { Piece(it.id, it.file, it.made) }

    /** Il solo pezzo [id] fa vedere [photo], che si riapre da [layers]; null se la foto non c'è più. */
    fun edited(p: VideoProject, id: String, photo: File, layers: File): VideoProject? = find(p, id)?.let { put(p, id, photo, MadePhoto(it.original, layers)) }

    /** Il pezzo [id] torna alla foto di partenza; null se è già quella. */
    fun original(p: VideoProject, id: String): VideoProject? = find(p, id)?.made?.let { put(p, id, it.original, null) }

    private fun put(p: VideoProject, id: String, file: File, made: MadePhoto?) = p.copy(
        clips = p.clips.map { if (it.id == id) it.copy(file = file, made = made) else it },
        overlays = p.overlays.map { if (it.id == id) it.copy(file = file, made = made) else it },
    )

    /** Il lato lungo del risultato di un'immagine [width]×[height], che come il video non passa il 4K; null se ci sta già. */
    fun side(width: Int, height: Int): Int? {
        val (short, long) = minOf(width, height) to maxOf(width, height)
        val scale = minOf(1.0, ExportPlan.PHOTO_SHORT_SIDE.toDouble() / short, ExportPlan.PHOTO_LONG_SIDE.toDouble() / long)
        return if (scale == 1.0) null else (long * scale).toInt()
    }

    /**
     * [p] senza quello che non si può più rifare: dove la foto di partenza o i livelli non ci sono ([there] dice di no) resta il risultato, che è quello che si
     * vede. Serve a chi copia i file in un documento: una foto tolta dal telefono non deve fermare un montaggio intero.
     */
    fun whole(p: VideoProject, there: (File) -> Boolean): VideoProject {
        fun gone(m: MadePhoto?) = m != null && !m.files.all(there)
        if (p.clips.none { gone(it.made) } && p.overlays.none { gone(it.made) }) return p
        return p.copy(clips = p.clips.map { if (gone(it.made)) it.copy(made = null) else it }, overlays = p.overlays.map { if (gone(it.made)) it.copy(made = null) else it })
    }
}
