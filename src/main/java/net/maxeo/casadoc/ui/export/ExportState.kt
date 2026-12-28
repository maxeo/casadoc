package net.maxeo.casadoc.ui.export

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.export.ExportChoice
import net.maxeo.casadoc.export.ExportFormat
import net.maxeo.casadoc.export.ExportSource
import net.maxeo.casadoc.export.ExportText
import net.maxeo.casadoc.export.Exporter
import net.maxeo.casadoc.export.FormatOptions
import net.maxeo.casadoc.export.Preset
import net.maxeo.casadoc.export.Resample
import net.maxeo.casadoc.export.Sizing
import net.maxeo.casadoc.export.bestQuality
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/** Un formato coi livelli, proposto da chi apre la schermata: [density] se ci si possono scrivere i punti per pollice. */
class LayeredChoice(val id: String, val label: Int, val detail: Int, val density: Boolean)

/** Il peso del file che uscirebbe: [exact] se è proprio lui, e [unreachable] se il peso massimo non si raggiunge. */
class Weighed(val bytes: Long, val quality: Int, val exact: Boolean, val unreachable: Boolean)

/** Le scelte di una schermata «Salva con nome». Formato e opzioni si ricordano, misure e nome no. */
class ExportState(context: Context, val source: ExportSource, val exif: ByteArray?, private val work: File, val layered: List<LayeredChoice>,
    /** Da dove si parte finché nessuno ha scelto: il formato coi livelli [keep], o senza quello un'immagine finita in [first]. */
    keep: String?, first: ExportFormat,
    /** Il nome che nascerebbe scrivendo questo (null: niente), col formato coi livelli o con l'estensione dell'immagine finita. */
    private val naming: (String?, String?, String) -> String,
) {
    private val prefs = context.getSharedPreferences("export", 0)
    val formats = Exporter.formats()

    var layers by mutableStateOf(layered.find { it.id == prefs.getString("layered", null) }?.id ?: keep ?: layered.firstOrNull()?.id)
        private set
    var picture by mutableStateOf(formats.find { it.name == prefs.getString("picture", null) } ?: first)
        private set
    // si ricorda solo un formato toccato: quello proposto dipende dalla foto, e salvarlo così com'è non vuol dire volerlo sempre
    private var chosen = prefs.contains("layers")
    /** Si sta salvando coi livelli. */
    var withLayers by mutableStateOf(layered.isNotEmpty() && prefs.getBoolean("layers", keep != null))
        private set
    var options by mutableStateOf(remembered(picture))
        private set
    var sizing by mutableStateOf(Sizing(source.width, source.height))
    /** Il nome scritto a mano; null finché nel campo c'è quello proposto. */
    var typed by mutableStateOf<String?>(null)
    /** Il nome proposto e quello che avrà davvero il file. */
    var proposed by mutableStateOf("")
        private set
    var real by mutableStateOf("")
        private set
    var presets by mutableStateOf(ExportText.presets(prefs.getString("presets", "").orEmpty()))
        private set
    /** I punti per pollice del file a livelli. */
    var layeredDpi by mutableStateOf(prefs.getInt("layered-dpi", 0).takeIf { it > 0 })
        private set

    /** Quanti punti può avere un'immagine in memoria: ognuno occupa quattro byte, e la metà di quella libera resta al telefono. */
    val points = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .let { ((it.availMem - it.threshold) / 2 / 4).coerceIn(8_000_000, 220_000_000) }

    private fun remembered(f: ExportFormat) = prefs.getString("options-${f.name}", null)?.let(ExportText::options) ?: FormatOptions()

    fun pick(id: String) {
        layers = id
        withLayers = true
        chosen = true
    }

    fun pick(f: ExportFormat) {
        if (f != picture) options = remembered(f)
        picture = f
        withLayers = false
        chosen = true
    }

    fun change(o: FormatOptions) {
        options = o
    }

    fun density(dpi: Int?) {
        layeredDpi = dpi
    }

    fun take(p: Preset) {
        if (p.format !in formats) return
        picture = p.format
        withLayers = false
        chosen = true
        options = p.options
        sizing = p.size(sizing)
    }

    /** Le scelte di adesso col nome [name]: le misure entrano solo se cambiate. */
    fun keep(name: String) {
        val percent = sizing.percent.takeIf { !sizing.same && sizing.locked }
        keep(presets.filter { it.name != name } + Preset(name, picture, options, percent))
    }

    fun rename(p: Preset, name: String) = keep(presets.map { if (it === p) p.copy(name = name) else it })
    fun forget(p: Preset) = keep(presets - p)

    private fun keep(all: List<Preset>) {
        presets = all
        prefs.edit().putString("presets", ExportText.write(all)).apply()
    }

    val problem get() = if (withLayers) null else sizing.problem(picture.longest, points)

    /** Rifà i nomi per le scelte di adesso; guarda i file che ci sono, quindi fuori dal thread principale. */
    fun name() {
        val layer = layers.takeIf { withLayers }
        proposed = naming(null, layer, picture.extension)
        real = typed?.trim()?.takeIf { it.isNotEmpty() }?.let { naming(it, layer, picture.extension) } ?: proposed
    }

    /** La scelta fatta, da ricordare e da salvare. */
    fun choose(): ExportChoice {
        val named = typed?.trim()?.takeIf { it.isNotEmpty() && it != proposed }
        prefs.edit().apply { if (chosen) putBoolean("layers", withLayers).putString("layered", layers).putString("picture", picture.name) }
            .putInt("layered-dpi", layeredDpi ?: 0).putString("options-${picture.name}", ExportText.write(options)).apply()
        return if (withLayers) ExportChoice.Layered(layers!!, layeredDpi, named) else ExportChoice.Flat(picture, options, sizing.width, sizing.height, named)
    }

    // ---------------------------------------------------------------- anteprima e peso: bloccanti

    private fun <T> temporary(format: ExportFormat, use: (File) -> T): T {
        work.mkdirs()
        val file = File(work, "${UUID.randomUUID()}.${format.extension}")
        try {
            return use(file)
        } finally {
            file.delete()
        }
    }

    private fun weigh(from: ExportSource, format: ExportFormat, o: FormatOptions, w: Int, h: Int, step: () -> Unit) =
        temporary(format) { f -> Exporter.write(from, format, o, w, h, exif, work, f) { step() }; f.length() }

    /** Il peso a queste scelte: l'immagine intera se è piccola, se no dei pezzi presi qua e là. */
    fun weight(format: ExportFormat, o: FormatOptions, w: Int, h: Int, step: () -> Unit): Weighed = source.together { weight(it, format, o, w, h, step) }

    private fun weight(source: ExportSource, format: ExportFormat, o: FormatOptions, w: Int, h: Int, step: () -> Unit): Weighed {
        val exact = w.toLong() * h <= EXACT
        val weigh: (Int) -> Long = { q ->
            val with = o.copy(quality = q)
            if (exact) weigh(source, format, with, w, h, step) else sampled(source, format, with, w, h, step)
        }
        val most = o.maxBytes?.takeIf { format.quality && !o.lossless }
            ?: return Weighed(weigh(o.quality), o.quality, exact, false)
        val quality = bestQuality(most, weigh)
        return Weighed(weigh(quality ?: 1), quality ?: 1, exact, quality == null)
    }

    private fun sampled(source: ExportSource, format: ExportFormat, o: FormatOptions, w: Int, h: Int, step: () -> Unit): Long {
        // la stessa parte dell'immagine a ogni misura: si prende in punti di partenza e si porta a quella d'arrivo
        val sx = source.width.toDouble() / w
        val sy = source.height.toDouble() / h
        val side = minOf(SAMPLE, w, h)
        val pw = (side * sx).roundToInt().coerceIn(1, source.width)
        val ph = (side * sy).roundToInt().coerceIn(1, source.height)
        fun at(x: Double, y: Double, size: Int) = weigh(source.part(((source.width - pw) * x).roundToInt(), ((source.height - ph) * y).roundToInt(), if (size == side) pw else 1, if (size == side) ph else 1), format, o, size, size, step)
        val header = at(0.0, 0.0, 1)
        val bytes = SPOTS.sumOf { (x, y) -> (at(x, y, side) - header).coerceAtLeast(1) }
        return header + bytes * (w.toLong() * h) / (side.toLong() * side * SPOTS.size)
    }

    /** Il file che uscirebbe, riletto: tutta l'immagine a misura di schermo, o il suo centro in ([x], [y]), da 0 a 1, a grandezza vera. */
    fun preview(format: ExportFormat, o: FormatOptions, w: Int, h: Int, zoom: Boolean, x: Float, y: Float, step: () -> Unit): Bitmap? {
        val (from, pw, ph) = if (zoom) {
            val outW = minOf(w, SCREEN)
            val outH = minOf(h, SCREEN)
            val srcW = (outW.toDouble() * source.width / w).roundToInt().coerceIn(1, source.width)
            val srcH = (outH.toDouble() * source.height / h).roundToInt().coerceIn(1, source.height)
            Triple(source.part(((source.width - srcW) * x).roundToInt(), ((source.height - srcH) * y).roundToInt(), srcW, srcH), outW, outH)
        } else {
            val s = minOf(1.0, SCREEN.toDouble() / maxOf(w, h))
            Triple(source, (w * s).roundToInt().coerceAtLeast(1), (h * s).roundToInt().coerceAtLeast(1))
        }
        // quello che il telefono non sa rileggere non perde niente: si guarda lo stesso risultato in PNG, e il PDF nel suo JPG
        // a misura piena il modo di ridimensionare non cambia il file: per guardarlo non serve disegnare tutta l'immagine
        val seen = if (!zoom && w == source.width && h == source.height) o.copy(resample = Resample.SOFT) else o
        val (shown, with) = when (format) {
            ExportFormat.TIFF, ExportFormat.TGA, ExportFormat.BMP -> ExportFormat.PNG to FormatOptions(transparent = format != ExportFormat.BMP && o.transparent, background = o.background, resample = seen.resample)
            ExportFormat.PDF -> ExportFormat.JPG to seen.copy(dpi = null)
            else -> format to seen
        }
        return temporary(shown) { f ->
            Exporter.write(from, shown, with, pw, ph, null, work, f) { step() }
            BitmapFactory.decodeFile(f.path)
        }
    }

    private companion object {
        const val EXACT = 4_000_000L
        const val SCREEN = 1280
        const val SAMPLE = 384
        val SPOTS = listOf(0.1 to 0.1, 0.9 to 0.1, 0.5 to 0.5, 0.3 to 0.7, 0.9 to 0.9)
    }
}
