package net.maxeo.casadoc.video

import java.io.File

/**
 * Un video da montare: dice quali pezzi di quali file si vedono e come. I file di partenza non si toccano mai. Tutti i tempi sono in
 * microsecondi. Quello che riguarda l'immagine di un pezzo sta nel pezzo, coi tempi del suo file: dividendolo o spostandolo lo segue.
 */
data class VideoProject(
    val id: String,
    val name: String,
    val clips: List<Clip> = emptyList(),
    val titles: List<Title> = emptyList(),
    val sounds: List<Sound> = emptyList(),
    /** L'ultima modifica, in millisecondi. */
    val changed: Long = 0,
) {
    val length get() = clips.sumOf { it.length }

    /** Dove comincia ogni pezzo. */
    val starts get() = clips.runningFold(0L) { at, clip -> at + clip.length }.dropLast(1)

    /** I file che usa, ognuno una volta sola anche se ne vengono più pezzi. */
    val files get() = (clips.flatMap { listOfNotNull(it.file, it.second?.file) } + sounds.map { it.file }).distinct()

    /** Il file da cui viene tutto, se una ripresa appena fatta è com'è stata registrata (il primo pezzo può cominciare qualche istante dopo); null se bisogna montarla. */
    val asRecorded: File? get() = clips.firstOrNull()?.file?.takeIf {
        titles.isEmpty() && files.size == 1 && clips.all { c -> c == Clip(c.id, it, c.start, c.end) } && clips.zipWithNext().all { (a, b) -> a.end == b.start }
    }

    fun plus(clip: Clip) = copy(clips = clips + clip)

    /** Lo stesso montaggio, coi file che dà [to]. */
    fun withFiles(to: (File) -> File) = copy(
        clips = clips.map { c -> c.copy(file = to(c.file), second = c.second?.let { it.copy(file = to(it.file)) }) },
        sounds = sounds.map { it.copy(file = to(it.file)) },
    )
}

/** Da [start] a [end] di [file]; per una foto ([still]) contano solo come durata. */
data class Clip(
    val id: String,
    val file: File,
    val start: Long,
    val end: Long,
    val still: Boolean = false,
    val second: SecondView? = null,
    val effects: List<Effect> = emptyList(),
    /** Il passaggio dal pezzo prima a questo, a cavallo del taglio: la durata del video non cambia. */
    val transition: Transition? = null,
    val sound: ClipSound = ClipSound(),
    val framing: FramingTrack? = null,
) {
    val length get() = end - start
}

/**
 * La ripresa dell'altra fotocamera, intera anche lei e senza audio: l'istante t del file del pezzo è l'istante t + [offset] di questo.
 */
data class SecondView(
    val file: File,
    val offset: Long,
    val look: PairLook = PairLook(),
    val moves: List<PairMove> = emptyList(),
) {
    constructor(file: File, offset: Long, layout: PairLayout, x: Float, y: Float, swapped: Boolean) :
        this(file, offset, PairLook(layout, x, y, swapped))

    /** In qualche momento non si vede [alone] e basta. */
    fun beyond(alone: PairLayout) = look.layout != alone || moves.any { it.look.layout != alone }
}

/** Da [start] a [end], coi tempi del file del pezzo. */
data class Effect(val kind: EffectKind, val start: Long, val end: Long)

enum class EffectKind { GRAY, SEPIA, BRIGHTER, VIVID, FILM, BLUR }

data class Transition(val kind: TransitionKind, val length: Long)

enum class TransitionKind {
    DISSOLVE, BLACK, WIPE, STREAK, FLASH, BLUR;

    /** Mostra il fotogramma fermo del pezzo dall'altra parte del taglio. */
    val usesStill get() = this == DISSOLVE || this == WIPE
}

/** Volume in decibel; [clean] riduce il rumore, [voice] fa risaltare chi parla. */
data class ClipSound(val gain: Float = 0f, val muted: Boolean = false, val clean: Boolean = false, val voice: Boolean = false)

/** Una scritta, coi tempi del montaggio; [x] e [y] sono il suo centro, da 0 a 1. */
data class Title(val id: String, val text: String, val start: Long, val end: Long, val x: Float = .5f, val y: Float = .5f)

/** Un audio sotto il video: da [start] a [end] di [file], a partire da [at] nel montaggio. [duck]: si abbassa quando qualcuno parla. */
data class Sound(val id: String, val file: File, val at: Long, val start: Long, val end: Long, val gain: Float = 0f, val duck: Boolean = true)
