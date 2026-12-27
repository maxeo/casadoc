package net.maxeo.casadoc.export

/** I formati di un'immagine finita, e che cosa si può scegliere per ognuno. [common] sono quelli in vista, gli altri stanno sotto «Altri formati». */
enum class ExportFormat(
    val extension: String, val mime: String, val common: Boolean,
    val quality: Boolean = false, val transparency: Boolean = false, val density: Boolean = false, val longest: Int = Int.MAX_VALUE,
) {
    JPG("jpg", "image/jpeg", true, quality = true, density = true, longest = 65_500),
    PNG("png", "image/png", true, transparency = true, density = true),
    WEBP("webp", "image/webp", true, quality = true, transparency = true, longest = 16_383),
    AVIF("avif", "image/avif", true, quality = true),
    HEIC("heic", "image/heic", true, quality = true),
    GIF("gif", "image/gif", true, transparency = true, longest = 65_535),
    PDF("pdf", "application/pdf", false, quality = true),
    TIFF("tif", "image/tiff", false, transparency = true, density = true),
    BMP("bmp", "image/bmp", false),
    TGA("tga", "image/x-tga", false, transparency = true, longest = 65_535),
}

/** Come si passa a un'altra misura: [SHARP] tiene i contorni, [DOTS] copia i punti senza sfumarli. */
enum class Resample { SOFT, SHARP, DOTS }

/** Quali dati della foto vanno nel file. */
enum class Details { ALL, AUTHOR, NONE }

/**
 * Le scelte di un formato: si ricordano una per formato. [maxBytes] vince su [quality]; [background] e [edge] sono colori 0xRRGGBB, il primo al
 * posto del trasparente, il secondo quello con cui si fondono i bordi quando il trasparente è tutto o niente.
 */
data class FormatOptions(
    val quality: Int = 92,
    val maxBytes: Long? = null,
    val lossless: Boolean = false,
    val transparent: Boolean = true,
    val background: Int = WHITE,
    /** PNG a pochi colori; la GIF lo è sempre. */
    val fewColors: Boolean = false,
    val colors: Int = 256,
    /** Sfumatura dei passaggi, da 0 a 100. */
    val dither: Int = 100,
    val edge: Int = WHITE,
    /** Sfocatura leggera che alleggerisce il JPG, da 0 a 2. */
    val blur: Float = 0f,
    val compress: Boolean = true,
    /** PDF su un foglio A4 col margine, invece che grande come l'immagine. */
    val sheet: Boolean = false,
    /** Punti per pollice; null lascia il file senza, com'è di solito. */
    val dpi: Int? = null,
    val resample: Resample = Resample.SOFT,
    val details: Details = Details.ALL,
    val place: Boolean = true,
) {
    companion object {
        const val WHITE = 0xffffff
    }
}
