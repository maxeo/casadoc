package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.view.PageResource

/**
 * Un modello letto. [facts] sono le informazioni in più che il formato porta con sé (tempo di stampa, materiale…),
 * [images] le immagini delle superfici, [thumbnail] l'anteprima fatta dal programma che ha scritto il file.
 */
class Model(
    val geometry: Geometry,
    val facts: List<Fact> = emptyList(),
    val warnings: List<String> = emptyList(),
    val images: List<PageResource> = emptyList(),
    val thumbnail: PageResource? = null,
)

class Fact(val label: String, val value: String)

/** Una quantità; le migliaia si separano come nelle misure ([Formats.measure]). */
internal fun quantity(n: Long): String = Formats.measure(n.toDouble(), 0)

/** Il tipo di un'immagine dai primi byte; null se il visore non la mostra. */
fun imageType(b: ByteArray): String? = when {
    b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
    b.size > 3 && b[0] == 0xff.toByte() && b[1] == 0xd8.toByte() -> "image/jpeg"
    b.size > 12 && String(b, 0, 4, Charsets.ISO_8859_1) == "RIFF" && String(b, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
    else -> null
}
