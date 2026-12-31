package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.Mood

/** Come i colori di un livello si mescolano con quelli sotto; [key] è il nome che hanno nei PSD. */
enum class Blend(val key: String) {
    NORMAL("norm"), MULTIPLY("mul "), SCREEN("scrn"), OVERLAY("over"), SOFT_LIGHT("sLit"), LIGHTEN("lite"), DARKEN("dark"), DIFFERENCE("diff"), COLOR("colr"), LUMINOSITY("lum "),
    // questi si trovano nei file di altri programmi: si conservano, ma non si propongono
    HUE("hue "), SATURATION("sat "), HARD_LIGHT("hLit"), DODGE("div "), BURN("idiv"), ADD("lddg"), LINEAR_BURN("lbrn"), EXCLUSION("smud"), SUBTRACT("fsub"), DIVIDE("fdiv"),
    VIVID_LIGHT("vLit"), LINEAR_LIGHT("lLit"), PIN_LIGHT("pLit"), HARD_MIX("hMix");

    /** Qui il riempimento cambia il colore prima di fonderlo; nelle altre vale quanto l'opacità. */
    val filled get() = this in FILLED

    companion object {
        val OFFERED = entries.take(10)
        private val FILLED = setOf(BURN, LINEAR_BURN, DODGE, ADD, VIVID_LIGHT, LINEAR_LIGHT, HARD_MIX, DIFFERENCE)
        fun of(key: String) = entries.find { it.key == key }
    }
}

/** I punti di un livello o di una maschera: il file [name] nella cartella della bozza (vedi [PixelFile]). [clear]: ha punti trasparenti. */
data class PixelRef(val name: String, val width: Int, val height: Int, val clear: Boolean = true) {
    /**
     * I punti di quelli che vivono solo in memoria (vedi [PixelStore.loose]): ci sono finché qualcuno usa questo. Si leggono da qui: un campo che nessuno legge R8 lo
     * toglie, e nella versione pubblicata i punti sparivano mentre li si disegnava.
     */
    internal var held: LoosePixels? = null

    val box get() = Box(0.0, 0.0, width.toDouble(), height.toDouble())
}

/** Dove un livello si vede: bianco sì, nero no. [place] porta i suoi punti a quelli dell'immagine; fuori vale [outside], da 0 a 255. */
data class Mask(val pixels: PixelRef, val place: Affine = STILL, val outside: Int = 0, val on: Boolean = true)

val STILL = Affine.move(0.0, 0.0)

/** Che cosa c'è in un livello. */
sealed interface Content

/** Un'immagine; [place] porta i suoi punti a quelli dell'immagine intera. [made]: il testo, la forma o il disegno da cui viene. */
data class Picture(val pixels: PixelRef, val place: Affine = STILL, val made: Made? = null) : Content

/** Un gruppo, dal livello più basso. [through]: i suoi livelli si fondono direttamente con quello che c'è sotto il gruppo. */
data class Group(val layers: List<Layer>, val through: Boolean = true) : Content

/** Una regolazione di tutto quello che sta sotto, o del solo livello a cui è agganciata ([Layer.clipped]). */
data class Adjust(val settings: Adjustment) : Content

data class Layer(
    val id: String, val name: String, val content: Content, val opacity: Float = 1f, val blend: Blend = Blend.NORMAL, val visible: Boolean = true, val locked: Boolean = false,
    /** Vale solo dove c'è il livello sotto, il primo che non è agganciato a sua volta. */
    val clipped: Boolean = false, val mask: Mask? = null,
    /** Il riempimento, che gli altri programmi tengono a parte: vedi [Blend.filled]. Qui si conserva, non si cambia. */
    val fill: Float = 1f,
    /** Il colore che lo segna nell'elenco, coi numeri dei PSD ([Tags]); 0: nessuno. Nell'immagine non si vede. */
    val tag: Int = 0,
) {
    /** Quanto copre in tutto, dove le due cose non si possono dire separate. */
    val cover get() = opacity * fill

    /** Senza niente che lo attenui. */
    fun full() = copy(opacity = 1f, fill = 1f)

    val adjustment get() = (content as? Adjust)?.settings

    /** Tutti i file di punti che usa. */
    val files: List<String> get() = listOfNotNull((content as? Picture)?.pixels?.name, mask?.pixels?.name) + (content as? Group)?.layers.orEmpty().flatMap { it.files }

    /** Lui e quelli che contiene. */
    val all: List<Layer> get() = (content as? Group)?.layers.orEmpty().flatMap { it.all } + this

    /** Lo stesso livello dopo che l'immagine si è mossa di [by]. */
    fun moved(by: Affine): Layer = copy(content = when (content) {
        is Picture -> content.copy(place = content.place.then(by))
        is Group -> content.copy(layers = content.layers.map { it.moved(by) })
        else -> content
    }, mask = mask?.copy(place = mask.place.then(by)))
}

/** I colori con cui si segnano i livelli nell'elenco, nell'ordine dei PSD dal numero 1. */
object Tags {
    private val COLORS = listOf(0xe5534b, 0xf0883e, 0xe3b341, 0x57ab5a, 0x539bf5, 0x986ee2, 0x909dab, 0x4cc3a5, 0x5c6bc0, 0xd6409f, 0xf062b8)

    /** Quelli che ci sono in ogni versione di Photoshop: si propongono questi, gli altri si conservano. */
    const val OFFERED = 7

    fun known(tag: Int) = if (tag in 1..COLORS.size) tag else 0
    fun color(tag: Int): Int? = COLORS.getOrNull(tag - 1)
}

/** Un'immagine a livelli, dal più basso. Non si cambia mai: ogni modifica ne fa un'altra, e i punti stanno in file che non cambiano nemmeno loro. */
data class PhotoProject(
    val width: Int, val height: Int, val layers: List<Layer>,
    /** I colori sono Display P3 e non sRGB. */
    val wide: Boolean = false,
    /** Punti per pollice, da riscrivere come si sono trovati. */
    val density: Float = 72f,
    /** La zona scelta: pennelli e regolazioni nuove valgono solo lì. Nei file finiti non c'è. */
    val selection: Mask? = null,
) {
    val box get() = Box(0.0, 0.0, width.toDouble(), height.toDouble())
    val files get() = layers.flatMapTo(LinkedHashSet()) { it.files }.also { all -> selection?.let { all += it.pixels.name } }

    /** Tutti i livelli, anche dentro i gruppi, dal più basso; un gruppo viene dopo quelli che contiene. */
    val all: List<Layer> by lazy { layers.flatMap { it.all } }
    fun find(id: String?) = all.find { it.id == id }

    companion object {
        /** Il lato più lungo di un PSD. */
        const val LONGEST = 30_000
        const val POINTS = 120_000_000L
    }
}

/** Le regolazioni; quelle con [Colors] cambiano un punto per volta, le altre guardano anche i vicini o dove sta. */
sealed interface Adjustment {
    /** Non cambia niente. */
    val neutral: Boolean
}

/** Luce e colori: gli stessi conti del ritocco veloce, più ombre e luci. Valori da -1 a 1. */
data class Light(val light: Float = 0f, val contrast: Float = 0f, val shadows: Float = 0f, val highlights: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f) : Adjustment {
    override val neutral get() = this == Light()
}

/** I livelli di un canale: da 0 a 255, e [gamma] da 0,1 a 9,99. */
data class Range(val black: Int = 0, val gamma: Float = 1f, val white: Int = 255, val outBlack: Int = 0, val outWhite: Int = 255)

data class Levels(val all: Range = Range(), val red: Range = Range(), val green: Range = Range(), val blue: Range = Range()) : Adjustment {
    override val neutral get() = this == Levels()
}

/** Un punto di una curva, da 0 a 255. */
data class Knot(val x: Int, val y: Int)

data class Curves(val all: List<Knot> = LINE, val red: List<Knot> = LINE, val green: List<Knot> = LINE, val blue: List<Knot> = LINE) : Adjustment {
    override val neutral get() = this == Curves()

    companion object {
        val LINE = listOf(Knot(0, 0), Knot(255, 255))

        /** I punti che può avere ogni canale: con uno di più Photoshop butta via la curva. */
        const val MOST = 16
    }
}

/** Tinta in gradi, saturazione e luminosità da -100 a 100. */
data class Shift(val hue: Int = 0, val saturation: Int = 0, val lightness: Int = 0)

/** Tinta e saturazione: di tutto, e dei sei colori nell'ordine di [Hues]. Con [colorize] tutto prende la tinta (0-360) e la saturazione (0-100) di [all]. */
data class HueSaturation(val all: Shift = Shift(), val each: List<Shift> = List(6) { Shift() }, val colorize: Boolean = false, val bands: List<List<Int>> = Hues.BANDS) : Adjustment {
    override val neutral get() = !colorize && all == Shift() && each.all { it == Shift() }
}

object Hues {
    /** Rossi, gialli, verdi, ciano, blu, magenta: dove un colore comincia, è pieno, smette di esserlo e finisce, in gradi. */
    val BANDS = List(6) { i -> listOf(-45, -15, 15, 45).map { (it + i * 60 + 360) % 360 } }
}

/** Bilanciamento: per ombre, mezzi toni e luci quanto ciano-rosso, magenta-verde e giallo-blu, da -100 a 100. */
data class Balance(val shadows: List<Int> = List(3) { 0 }, val midtones: List<Int> = List(3) { 0 }, val highlights: List<Int> = List(3) { 0 }, val keepLight: Boolean = true) : Adjustment {
    override val neutral get() = (shadows + midtones + highlights).all { it == 0 }
}

/** Bianco e nero: quanto è chiaro ognuno dei sei colori, in percento; [tint] un colore da dare al grigio. */
data class BlackWhite(val each: List<Int> = listOf(40, 60, 40, 60, 20, 80), val tint: Int? = null) : Adjustment {
    override val neutral get() = false
}

data class Exposure(val exposure: Float = 0f, val offset: Float = 0f, val gamma: Float = 1f) : Adjustment {
    override val neutral get() = this == Exposure()
}

data object Invert : Adjustment {
    override val neutral get() = false
}

/** Ogni canale è una somma degli altri: tre righe di rosso, verde, blu e costante, in percento. */
data class Mixer(val rows: List<List<Int>> = List(3) { r -> List(4) { if (it == r) 100 else 0 } }) : Adjustment {
    override val neutral get() = this == Mixer()
}

/** Le regolazioni che guardano i vicini o la posizione: valori da 0 a 1, e misure in proporzione all'immagine. */
sealed interface Effect : Adjustment

data class Sharpen(val amount: Float = 0.5f, val radius: Float = 0.3f) : Effect {
    override val neutral get() = amount == 0f
}

data class Blur(val radius: Float = 0.3f) : Effect {
    override val neutral get() = radius == 0f
}

data class Grain(val amount: Float = 0.4f, val size: Float = 0.3f) : Effect {
    override val neutral get() = amount == 0f
}

/** Negativa schiarisce i bordi. */
data class Vignette(val amount: Float = 0.5f, val size: Float = 0.5f) : Effect {
    override val neutral get() = amount == 0f
    val strength get() = amount * 0.95f

    /** Dove comincia, dal centro (0) agli angoli (1). */
    val from get() = 0.05f + 0.6f * size

    /** Quanto nero, o quanto bianco, c'è in quel punto (da 0 a 1 per lato): come fa lo shader. */
    fun cover(x: Double, y: Double): Double {
        val t = ((kotlin.math.hypot(x * 2 - 1, y * 2 - 1) / 1.4142 - from) / 0.8).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t) * kotlin.math.abs(strength)
    }
}

/** Uno dei filtri pronti. */
data class Filter(val mood: Mood) : Adjustment {
    override val neutral get() = false
}

enum class Trick { GLOW, PIXELS, MOSAIC, SPLIT, DOTS, SKETCH, POSTER }

/** Gli effetti: quanto si vede, e quanto sono grandi i pezzi o è largo l'alone. */
data class Style(val kind: Trick, val amount: Float = 1f, val size: Float = 0.3f) : Effect {
    override val neutral get() = amount == 0f
}

/** I livelli con quelli agganciati a ciascuno. */
fun List<Layer>.clippings(): List<List<Layer>> {
    val out = ArrayList<MutableList<Layer>>()
    for (l in this) if (l.clipped && out.lastOrNull()?.first()?.let { it.content !is Adjust } == true) out.last() += l else out += mutableListOf(l)
    return out
}
