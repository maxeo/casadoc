package net.maxeo.casadoc.view.powerpoint.model

/** Dove sta un elemento nel suo contenitore (la slide o il gruppo), in pixel; la rotazione è in gradi, in senso orario. */
class Frame(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    val rotation: Double = 0.0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
) {
    fun rotated(by: Double) = Frame(x, y, width, height, rotation + by, flipH, flipV)
}

enum class Dash(val css: String) { SOLID("solid"), DASHED("dashed"), DOTTED("dotted") }

/** Un bordo o un tratto. */
class Stroke(val width: Double, val color: String, val dash: Dash = Dash.SOLID)

/** Dove porta un collegamento. */
sealed interface Link {
    class Web(val address: String) : Link

    /** Un'altra slide della stessa presentazione, contando da zero. */
    class ToSlide(val index: Int) : Link
}

sealed class SlideElement {
    abstract val frame: Frame
    open val link: Link? get() = null
}

/** I figli sono già nelle coordinate del gruppo, con l'origine nel suo angolo in alto a sinistra. */
class GroupElement(override val frame: Frame, val children: List<SlideElement>, override val link: Link? = null) : SlideElement()

enum class Geometry { RECT, ROUND_RECT, ELLIPSE, LINE, PATH }

/** Un tracciato SVG nelle coordinate [width] × [height], stirate sulla forma. */
class ShapePath(val data: String, val width: Double, val height: Double, val filled: Boolean = true, val stroked: Boolean = true)

class ShapeElement(
    override val frame: Frame,
    val geometry: Geometry = Geometry.RECT,
    /** Solo per [Geometry.PATH]. */
    val paths: List<ShapePath> = emptyList(),
    /** Solo per [Geometry.ROUND_RECT]. */
    val cornerRadius: Double = 0.0,
    val fill: String? = null,
    val line: Stroke? = null,
    val text: TextBody? = null,
    val headArrow: Boolean = false,
    val tailArrow: Boolean = false,
    override val link: Link? = null,
) : SlideElement()

/** Quanto si taglia da ogni lato di un'immagine, in frazioni della sua misura. */
class Crop(val left: Double, val top: Double, val right: Double, val bottom: Double)

enum class Media { VIDEO, AUDIO }

class PictureElement(
    override val frame: Frame,
    /** L'indirizzo `res/…`; null se non si può mostrare: al suo posto c'è un riquadro con [label]. */
    val source: String?,
    val label: String = "",
    val crop: Crop? = null,
    val line: Stroke? = null,
    /** L'immagine è il fotogramma di un filmato, o il simbolo di un suono. */
    val media: Media? = null,
    override val link: Link? = null,
) : SlideElement()

class TableElement(override val frame: Frame, val columns: List<Double>, val rows: List<TableRow>) : SlideElement()

/** Le celle coperte da una fusione non ci sono. */
class TableRow(val height: Double, val cells: List<TableCell>)

class TableCell(
    val text: TextBody,
    val columnSpan: Int = 1,
    val rowSpan: Int = 1,
    val fill: String? = null,
    val left: Stroke? = null,
    val right: Stroke? = null,
    val top: Stroke? = null,
    val bottom: Stroke? = null,
)

/** Un grafico, già disegnato: [svg] entra nella pagina così com'è. */
class ChartElement(override val frame: Frame, val svg: String) : SlideElement()

/** Qualcosa che non si sa disegnare: un riquadro che dice che cosa manca. */
class MissingElement(override val frame: Frame, val label: String) : SlideElement()
