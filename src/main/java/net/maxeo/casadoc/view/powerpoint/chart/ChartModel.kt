package net.maxeo.casadoc.view.powerpoint.chart

/** Il grafico già ridotto a dati e stili: il disegno parte solo da qui, senza rileggere il file. */
internal class Chart(
    /** Gruppi di serie dello stesso tipo, nell'ordine del file. */
    val plots: List<ChartPlot>,
    val axes: List<ChartAxis>,
    val title: ChartTitle?,
    val legend: ChartLegend?,
    val background: String?,
    val border: ChartLine?,
    val text: ChartTextStyle,
    val plotBackground: String?,
    /** Dove sta il tracciato (x, y, larghezza, altezza), in frazioni del grafico; null se lo si sceglie noi. */
    val plotLayout: Box?,
    /** [plotLayout] non comprende le etichette degli assi. */
    val innerLayout: Boolean,
    val date1904: Boolean,
    /** Aveva più dati di quanti se ne leggono. */
    val truncated: Boolean,
)

internal enum class ChartKind {
    AREA, BAR, PIE, DOUGHNUT, RADAR, LINE, SCATTER, BUBBLE;

    val round get() = this == PIE || this == DOUGHNUT

    /** Due valori per punto invece di una categoria e un valore. */
    val xy get() = this == SCATTER || this == BUBBLE
}

internal enum class Grouping { STANDARD, STACKED, PERCENT }

internal class ChartPlot(
    val kind: ChartKind,
    val series: List<ChartSeries>,
    val axisIds: List<String>,
    val labels: ChartLabels?,
    val grouping: Grouping = Grouping.STANDARD,
    /** Barre coricate. */
    val horizontal: Boolean = false,
    /** Spazio fra i gruppi di barre e sovrapposizione dentro il gruppo, in percentuale di una barra. */
    val gapWidth: Double = 150.0,
    val overlap: Double = 0.0,
    /** Un colore per ogni punto invece che per serie. */
    val varyColors: Boolean = false,
    val firstAngle: Double = 0.0,
    /** Il foro della ciambella, in percentuale del raggio. */
    val hole: Double = 50.0,
    /** Le linee hanno i simboli anche se la serie non lo dice. */
    val markers: Boolean = true,
    /** `scatterStyle` o `radarStyle`. */
    val style: String = "",
    val bubbleScale: Double = 100.0,
    /** Le bolle crescono col diametro invece che con l'area. */
    val bubbleByWidth: Boolean = false,
)

internal class ChartSeries(
    /** Decide il colore automatico. */
    val index: Int,
    val name: String?,
    val categories: List<String>,
    val values: List<Double?>,
    val xValues: List<Double?> = emptyList(),
    val sizes: List<Double?> = emptyList(),
    val format: String? = null,
    /** Colore CSS, [NONE] se vuoto, null se automatico. */
    val fill: String? = null,
    val line: ChartLine? = null,
    /** Il tratto è stato tolto apposta. */
    val noLine: Boolean = false,
    val smooth: Boolean = false,
    val marker: ChartMarker? = null,
    val labels: ChartLabels? = null,
    /** I punti con un aspetto loro. */
    val points: Map<Int, ChartPoint> = emptyMap(),
    val trends: List<ChartTrend> = emptyList(),
)

internal class ChartPoint(val fill: String?, val line: ChartLine?, val marker: ChartMarker?)

/** Un tratto; [color] null se è quello automatico. */
internal class ChartLine(val width: Double, val color: String?, val dash: Dash = Dash.SOLID)

internal enum class Dash { SOLID, DASHED, DOTTED }

internal class ChartMarker(val symbol: String, val size: Double, val fill: String?, val stroke: String?)

/** Una linea di tendenza lineare. */
internal class ChartTrend(val name: String?, val line: ChartLine?, val forward: Double, val backward: Double, val intercept: Double?, val equation: Boolean, val rSquared: Boolean)

internal class ChartLabels(
    val value: Boolean,
    val category: Boolean,
    val series: Boolean,
    val percent: Boolean,
    val size: Boolean,
    /** `t`, `b`, `l`, `r`, `ctr`, `inEnd`, `inBase`, `outEnd`, `bestFit`; null se automatica. */
    val position: String?,
    val separator: String,
    val format: String?,
    val style: ChartTextStyle,
    /** Il testo scritto a mano, con i campi (`VALUE`, `SERIESNAME`…) ancora da riempire. */
    val custom: List<LabelPart> = emptyList(),
    /** Le etichette dei punti diverse da quelle della serie. */
    val points: Map<Int, ChartLabels> = emptyMap(),
) {
    val visible get() = value || category || series || percent || size || custom.isNotEmpty()
}

internal class LabelPart(val field: String?, val text: String)

internal class ChartAxis(
    val id: String,
    /** Asse di numeri; falso per le categorie. */
    val numeric: Boolean,
    /** `b`, `t`, `l`, `r`. */
    val position: String,
    val deleted: Boolean = false,
    val min: Double? = null,
    val max: Double? = null,
    val majorUnit: Double? = null,
    val reversed: Boolean = false,
    val format: String? = null,
    /** L'altro asse passa fra le categorie (barre) invece che sulle categorie (aree). */
    val between: Boolean = true,
    val hideLabels: Boolean = false,
    val grid: ChartLine? = null,
    val line: ChartLine? = null,
    val style: ChartTextStyle = ChartTextStyle(),
    val title: ChartTitle? = null,
) {
    val labelled get() = !deleted && !hideLabels
}

/** [position] è l'angolo in alto a sinistra in frazioni del grafico, null se automatica; [overlay] non toglie spazio al tracciato. */
internal class ChartTitle(val text: String, val style: ChartTextStyle, val overlay: Boolean = false, val position: Pair<Double, Double>? = null)

internal class ChartLegend(val position: String, val overlay: Boolean, val style: ChartTextStyle, val hidden: Set<Int>)

/** I valori che mancano sono quelli del grafico intero. La dimensione è in punti. */
internal class ChartTextStyle(val size: Double? = null, val color: String? = null, val bold: Boolean? = null, val italic: Boolean? = null, val font: String? = null)

/** Un rettangolo in pixel. */
internal class Box(val x: Double, val y: Double, val width: Double, val height: Double) {
    val right get() = x + width
    val bottom get() = y + height
    val centerX get() = x + width / 2
    val centerY get() = y + height / 2
}

/** Un riempimento o un tratto tolto apposta. */
internal const val NONE = "none"
