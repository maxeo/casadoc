package net.maxeo.casadoc.video

import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Trick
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
    /** I pezzi liberi sopra la striscia A, in ordine di tempo: ognuno nella sua traccia (vedi [Tracks]), dove due non si sovrappongono mai. */
    val overlays: List<Overlay> = emptyList(),
    /** Non si vede la striscia A, o la B; nemmeno esportando. */
    val hiddenFirst: Boolean = false,
    val hiddenSecond: Boolean = false,
    /** Tutto l'audio della striscia A è spento. */
    val mutedFirst: Boolean = false,
    /** Le altre tracce video nascoste, dalla 2 in su. */
    val hiddenTracks: Set<Int> = emptySet(),
    /** Le tracce video, B compresa, e quelle audio che non si sentono. */
    val mutedTracks: Set<Int> = emptySet(),
    val mutedSounds: Set<Int> = emptySet(),
    /** La forma del video; null se è quella del primo pezzo. */
    val shape: VideoShape? = null,
    /** I pezzi riempiono il video tagliando i lati, invece di starci interi con le bande; le inquadrature fatte a mano vincono. */
    val fill: Boolean = false,
    /** Quanto ci mette a comparire dal nero, immagine e audio, e a sparire nel nero; 0 se non lo fa. Vedi [Fades]. */
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
) {
    /** Se la traccia video [track] non si vede. */
    fun hidden(track: Int) = if (track == Tracks.SECOND) hiddenSecond else track in hiddenTracks

    // contati una volta sola: trascinando la striscia si chiedono migliaia di volte al secondo, e coi pezzi crescono anche le domande
    val length = clips.sumOf { it.length }

    /** Dove comincia ogni pezzo. */
    val starts: List<Long> by lazy(LazyThreadSafetyMode.PUBLICATION) { clips.runningFold(0L) { at, clip -> at + clip.length }.dropLast(1) }

    /** I file che si vedono e si sentono, ognuno una volta sola anche se ne vengono più pezzi: se ne manca uno il video non è intero. */
    val media get() = (clips.flatMap { listOfNotNull(it.file, it.second?.file) } + clips.flatMap { c -> c.patches.map { it.file } } +
        overlays.flatMap { o -> listOf(o.file) + o.patches.map { it.file } } + sounds.map { it.file }).distinct()

    /** Tutti i file del progetto: anche quelli che nel video non ci sono, ma servono a cambiare ancora le foto ([MadePhoto]). */
    val files get() = (media + clips.flatMap { it.made?.files.orEmpty() } + overlays.flatMap { it.made?.files.orEmpty() }).distinct()

    /** Il file da cui viene tutto, se una ripresa appena fatta è com'è stata registrata (il primo pezzo può cominciare qualche istante dopo); null se bisogna montarla. */
    val asRecorded: File? get() = clips.firstOrNull()?.file?.takeIf {
        titles.isEmpty() && overlays.isEmpty() && shape == null && !fill && fadeIn == 0L && fadeOut == 0L && !hiddenFirst && !mutedFirst && files.size == 1 && clips.all { c -> c == Clip(c.id, it, c.start, c.end) } && clips.zipWithNext().all { (a, b) -> a.end == b.start }
    }

    fun plus(clip: Clip) = copy(clips = clips + clip)

    /** Lo stesso montaggio, coi file che dà [to]. */
    fun withFiles(to: (File) -> File) = copy(
        clips = clips.map { c -> c.copy(file = to(c.file), second = c.second?.let { it.copy(file = to(it.file)) }, made = c.made?.to(to), patches = c.patches.to(to)) },
        sounds = sounds.map { it.copy(file = to(it.file)) },
        overlays = overlays.map { it.copy(file = to(it.file), made = it.made?.to(to), patches = it.patches.to(to)) },
    )

    private fun List<FramePatch>.to(to: (File) -> File) = map { it.copy(file = to(it.file)) }

    private fun MadePhoto.to(to: (File) -> File) = MadePhoto(to(original), to(layers))
}

/** Da [start] a [end] di [file]; per una foto ([still]) contano solo come durata. */
data class Clip(
    val id: String,
    val file: File,
    override val start: Long,
    override val end: Long,
    val still: Boolean = false,
    val second: SecondView? = null,
    val effects: List<Effect> = emptyList(),
    /** Il passaggio dal pezzo prima a questo, a cavallo del taglio: la durata del video non cambia. */
    val transition: Transition? = null,
    val sound: ClipSound = ClipSound(),
    val framing: FramingTrack? = null,
    /** Solo per una foto: da dove viene, se è stata cambiata nell'editor avanzato. */
    val made: MadePhoto? = null,
    /** Vale anche per l'altra ripresa. */
    val pose: Pose = Pose(),
    /** Vale anche per l'altra ripresa; una foto va sempre a 1. */
    override val speed: Float = 1f,
    /** Quello che di questa ripresa non si deve vedere; l'altra ha le sue ([SecondView.zones]). */
    val zones: List<HiddenZone> = emptyList(),
    /** I fotogrammi ritoccati di questa ripresa, non dell'altra: si vedono sotto le zone. */
    val patches: List<FramePatch> = emptyList(),
    /** L'unica parte di questa ripresa che si vede; null se si vede tutta. */
    val keep: Keep? = null,
) : FileSpan {
    /** I file che servono a questo pezzo. */
    val files get() = listOfNotNull(file, second?.file) + made?.files.orEmpty() + patches.map { it.file }
}

/**
 * La ripresa dell'altra fotocamera, intera anche lei e senza audio: l'istante t del file del pezzo è l'istante t + [offset] di questo.
 */
data class SecondView(
    val file: File,
    val offset: Long,
    override val look: PairLook = PairLook(),
    override val moves: List<PairMove> = emptyList(),
    /** I suoi effetti, coi tempi del file del pezzo; null se ha quelli del pezzo. */
    val effects: List<Effect>? = null,
    /** Come si mette dritta; null se come il pezzo. Ce l'ha solo chi viene da un pezzo di un'altra traccia, e non si scrive. */
    val pose: Pose? = null,
    /** Le sue zone nascoste, coi tempi del file del pezzo. */
    val zones: List<HiddenZone> = emptyList(),
    /** I fotogrammi ritoccati, coi tempi del file del pezzo. Come [pose], non si scrivono. */
    val patches: List<FramePatch> = emptyList(),
    /** Come in [Clip.keep], coi tempi del file del pezzo. */
    val keep: Keep? = null,
) : PairTrack {
    constructor(file: File, offset: Long, layout: PairLayout, x: Float, y: Float, swapped: Boolean) :
        this(file, offset, PairLook(layout, x, y, swapped))

    override fun with(look: PairLook, moves: List<PairMove>) = copy(look = look, moves = moves)
}

/** Una ripresa sopra un'altra: come stanno insieme, istante per istante. Chi modifica le disposizioni non deve sapere da dove viene. */
interface PairTrack {
    val look: PairLook
    val moves: List<PairMove>

    fun with(look: PairLook, moves: List<PairMove>): PairTrack
}

/**
 * Un pezzo sopra la striscia A, nella traccia [track]: da [start] a [end] di [file], a partire da [at] nel montaggio. Movimenti ed effetti hanno i tempi del suo file, così
 * lo seguono dovunque lo si sposti. Può finire dopo la striscia A: quello che avanza non si vede, ma resta.
 */
data class Overlay(
    val id: String,
    val file: File,
    val at: Long,
    override val start: Long,
    override val end: Long,
    val still: Boolean = false,
    override val look: PairLook = PairLook(),
    override val moves: List<PairMove> = emptyList(),
    val sound: ClipSound = ClipSound(),
    val effects: List<Effect> = emptyList(),
    val track: Int = Tracks.SECOND,
    /** Come in [Clip.made]. */
    val made: MadePhoto? = null,
    val pose: Pose = Pose(),
    /** Come in [Clip.speed]. */
    override val speed: Float = 1f,
    /** Come in [Clip.zones]. */
    val zones: List<HiddenZone> = emptyList(),
    /** Come in [Clip.patches]. */
    val patches: List<FramePatch> = emptyList(),
    /** Come in [Clip.keep]. */
    val keep: Keep? = null,
) : PairTrack, FileSpan {
    val files get() = listOf(file) + made?.files.orEmpty() + patches.map { it.file }

    /** Dove finisce nel montaggio. */
    val until get() = at + length

    override fun with(look: PairLook, moves: List<PairMove>) = copy(look = look, moves = moves)
}

/** Da [start] a [end], coi tempi del file del pezzo. */
data class Effect(
    val kind: EffectKind, val start: Long, val end: Long,
    /** L'intensità, da 0 a 1. */
    val amount: Float = 1f,
    /** Solo per [EffectKind.COLOR]. */
    val tuning: ColorTuning = ColorTuning(),
    /** Solo per [EffectKind.KEY]. */
    val key: ColorKey = ColorKey(),
    /** Solo per [EffectKind.GRADE]: le regolazioni dell'editor di foto, nell'ordine in cui si applicano, una per tipo. */
    val grade: List<Graded> = emptyList(),
    /** Solo per [EffectKind.STYLE]: quale disegno, e quanto sono grandi i suoi pezzi, da 0 a 1. */
    val style: Trick = Trick.DOTS,
    val size: Float = .3f,
) {
    /** Lo stesso effetto, coi tempi di un altro. */
    fun during(start: Long, end: Long) = copy(start = start, end = end)

    fun sameStyle(to: Effect) = to.during(start, end) == this
}

/** L'ordine è quello in cui i colori si combinano: i nuovi vanno in fondo. */
enum class EffectKind {
    GRAY, SEPIA, BRIGHTER, VIVID, FILM, BLUR,
    COLOR, SHARPEN, GLOW, VIGNETTE, MOSAIC, GRAIN, SPLIT, KEY, GRADE, STYLE;

    /** Lavora sui pixel vicini o sulla posizione: non basta una matrice dei colori. */
    val textured get() = this >= SHARPEN

    companion object {
        /** Quelli che si possono usare già filmando. */
        val CAMERA = listOf(GRAY, SEPIA, BRIGHTER, VIVID, FILM, BLUR)

        /** I disegni di [STYLE]: gli altri dell'editor di foto ([Trick]) il video li ha già come effetti suoi. */
        val STYLES = listOf(Trick.DOTS, Trick.SKETCH, Trick.POSTER, Trick.MOSAIC)

        /** Gli aspetti già pronti: scegliendone uno prende il posto dell'altro. */
        val PRESETS = listOf(GRAY, SEPIA, BRIGHTER, VIVID, FILM)
    }
}

/** Una regolazione dell'editor di foto dentro [EffectKind.GRADE]; [strength] è quanto si vede, come l'intensità di un livello. */
data class Graded(val adjustment: Adjustment, val strength: Float = 1f)

/** Le regolazioni del colore, da -1 a 1; a 0 non cambiano niente. */
data class ColorTuning(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f)

/** Il colore [color] (0xRRGGBB) che diventa trasparente. [spill] è quanto si toglie il suo riflesso da quello che resta. Tutti da 0 a 1. */
data class ColorKey(val color: Int = GREEN, val tolerance: Float = .4f, val softness: Float = .2f, val spill: Float = .6f) {
    companion object {
        const val GREEN = 0x00B140
    }
}

data class Transition(val kind: TransitionKind, val length: Long)

enum class TransitionKind {
    DISSOLVE, BLACK, WIPE, STREAK, FLASH, BLUR;

    /** Mostra il fotogramma fermo del pezzo dall'altra parte del taglio. */
    val usesStill get() = this == DISSOLVE || this == WIPE
}

/** Volume in decibel; [clean] riduce il rumore, [voice] fa risaltare chi parla. */
data class ClipSound(val gain: Float = 0f, val muted: Boolean = false, val clean: Boolean = false, val voice: Boolean = false)

/**
 * Una scritta, coi tempi del montaggio; [x] e [y] sono il suo centro, da 0 a 1. Senza [style] è quella di sempre: bianca, in grassetto, con l'ombra.
 * [caption]: viene da un file di sottotitoli, e lo stile si cambia a tutte insieme.
 */
data class Title(
    val id: String, val text: String, val start: Long, val end: Long, val x: Float = .5f, val y: Float = .5f, val style: TitleStyle? = null, val caption: Boolean = false,
)

enum class TitleBack { NONE, SHADOW, BOX }

enum class TitleAlign { LEFT, CENTER, RIGHT }

/** Come si vede una scritta; [size] è rispetto alla misura di sempre, [color] è `0xRRGGBB`. */
data class TitleStyle(
    val size: Float = 1f, val color: Int = 0xFFFFFF, val back: TitleBack = TitleBack.SHADOW, val bold: Boolean = true, val align: TitleAlign = TitleAlign.CENTER,
) {
    /** Lo stile da tenere in una scritta: quello di sempre non si scrive. */
    fun orNull() = takeIf { it != TitleStyle() }

    companion object {
        /** Piccola, media e grande. */
        val SIZES = listOf(.7f, 1f, 1.4f)
        val SIZE = .5f..2.5f
    }
}

/**
 * Un audio sotto il video: da [start] a [end] di [file], a partire da [at] nel montaggio. [duck]: si abbassa quando qualcuno parla. [recorded]: è una voce
 * registrata guardando il montaggio, e sotto di lei si abbassano gli altri. [clean] e [voice] come in [ClipSound].
 */
data class Sound(val id: String, val file: File, val at: Long, override val start: Long, override val end: Long, val gain: Float = 0f, val duck: Boolean = true,
    val track: Int = 1, val recorded: Boolean = false, val clean: Boolean = false, val voice: Boolean = false,
    /** Come in [VideoProject.fadeIn], ma di questo audio soltanto. */
    val fadeIn: Long = 0, val fadeOut: Long = 0) : FileSpan {
    /** Dove finisce nel montaggio. */
    val until get() = at + length

    /** Se si abbassa davvero: una voce registrata mai, nemmeno sotto un'altra. */
    val ducks get() = duck && !recorded
}
