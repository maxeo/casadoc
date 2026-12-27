package net.maxeo.casadoc.export

/** Che cosa si è scelto di salvare. */
sealed interface ExportChoice {
    data class Layered(val id: String, val dpi: Int?, val name: String?) : ExportChoice
    data class Flat(val format: ExportFormat, val options: FormatOptions, val width: Int, val height: Int, val name: String?) : ExportChoice
}

/**
 * Un insieme di scelte con un nome, da riprendere: il formato, le sue opzioni e, se scelti, la percentuale o il lato lungo. Le tre pronte hanno
 * [ready] al posto del nome.
 */
data class Preset(val name: String, val format: ExportFormat, val options: FormatOptions, val percent: Int? = null, val side: Int? = null, val ready: Ready? = null) {
    enum class Ready { WEB, SEND, PRINT }

    fun size(sizing: Sizing): Sizing = when {
        percent != null -> sizing.copy(locked = true).percent(percent)
        // chi è già più piccolo resta com'è
        side != null && maxOf(sizing.ofWidth, sizing.ofHeight) > side -> sizing.copy(locked = true).longSide(side)
        else -> sizing.copy(locked = true).original()
    }

    companion object {
        val READY = listOf(
            Preset("", ExportFormat.JPG, FormatOptions(quality = 80, details = Details.NONE, place = false), side = 2048, ready = Ready.WEB),
            Preset("", ExportFormat.JPG, FormatOptions(quality = 85, place = false), side = 1280, ready = Ready.SEND),
            Preset("", ExportFormat.JPG, FormatOptions(quality = 100, dpi = 300), ready = Ready.PRINT),
        )
    }
}

/** Le scelte scritte in una riga di testo, da tenere nelle preferenze. Quello che manca o non si capisce resta com'è di partenza. */
object ExportText {
    fun write(o: FormatOptions): String = listOf(
        "q" to o.quality, "max" to o.maxBytes, "lossless" to o.lossless, "transparent" to o.transparent, "background" to o.background, "few" to o.fewColors, "colors" to o.colors,
        "dither" to o.dither, "edge" to o.edge, "blur" to o.blur, "compress" to o.compress, "sheet" to o.sheet, "dpi" to o.dpi, "resample" to o.resample, "details" to o.details, "place" to o.place,
    ).filter { it.second != null }.joinToString(";") { "${it.first}=${it.second}" }

    fun options(text: String): FormatOptions {
        val v = text.split(';').mapNotNull { part -> part.indexOf('=').takeIf { it > 0 }?.let { part.substring(0, it) to part.substring(it + 1) } }.toMap()
        val d = FormatOptions()
        fun int(key: String, default: Int, range: IntRange) = v[key]?.toIntOrNull()?.coerceIn(range.first, range.last) ?: default
        fun bool(key: String, default: Boolean) = v[key]?.toBooleanStrictOrNull() ?: default
        return FormatOptions(
            quality = int("q", d.quality, 1..100), maxBytes = v["max"]?.toLongOrNull()?.takeIf { it > 0 }, lossless = bool("lossless", d.lossless), transparent = bool("transparent", d.transparent),
            background = int("background", d.background, 0..FormatOptions.WHITE), fewColors = bool("few", d.fewColors), colors = int("colors", d.colors, 2..256), dither = int("dither", d.dither, 0..100),
            edge = int("edge", d.edge, 0..FormatOptions.WHITE), blur = v["blur"]?.toFloatOrNull()?.takeIf { it >= 0 }?.coerceAtMost(2f) ?: d.blur, compress = bool("compress", d.compress),
            sheet = bool("sheet", d.sheet), dpi = v["dpi"]?.toIntOrNull()?.takeIf { it in 1..MAX_DPI }, resample = Resample.entries.find { it.name == v["resample"] } ?: d.resample,
            details = Details.entries.find { it.name == v["details"] } ?: d.details, place = bool("place", d.place),
        )
    }

    /** Una scelta per riga; il nome sta in fondo, e le sue a capo si tolgono. */
    fun write(presets: List<Preset>): String = presets.joinToString("\n") { p ->
        listOf(p.format.name, p.percent?.toString().orEmpty(), p.side?.toString().orEmpty(), write(p.options), p.name.replace('\n', ' ')).joinToString("\t")
    }

    fun presets(text: String): List<Preset> = text.split('\n').mapNotNull { line ->
        val f = line.split('\t', limit = 5)
        if (f.size < 5 || f[4].isBlank()) return@mapNotNull null
        val format = ExportFormat.entries.find { it.name == f[0] } ?: return@mapNotNull null
        Preset(f[4], format, options(f[3]), f[1].toIntOrNull(), f[2].toIntOrNull())
    }

    const val MAX_DPI = 2400
}
