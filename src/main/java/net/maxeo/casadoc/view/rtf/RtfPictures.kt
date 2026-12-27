package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.Pictures
import java.io.ByteArrayOutputStream

/** Un'immagine mentre la si incontra: dov'è nel file, e quanto è grande. Le misure del file sono in ventesimi di punto. */
internal class RtfPicture {
    var start = -1L
    var end = -1L
    var binary = false
    var bitmap = false
    var metafile = false
    private val values = HashMap<String, Int>()

    /** Vero se la parola parlava dell'immagine. */
    fun word(word: String, number: Int?): Boolean {
        when (word) {
            "dibitmap", "wbitmap" -> bitmap = true
            "wmetafile", "emfblip" -> metafile = true
            "pngblip", "jpegblip" -> {}
            "picw", "pich", "picwgoal", "pichgoal", "picscalex", "picscaley", "piccropl", "piccropr", "piccropt", "piccropb" -> values[word] = number ?: 0
            else -> return false
        }
        return true
    }

    val width: Double get() = size("picw", "picscalex", "piccropl", "piccropr")
    val height: Double get() = size("pich", "picscaley", "piccropt", "piccropb")

    private fun value(name: String) = (values[name] ?: 0).toDouble()

    // la misura voluta, meno quello che si taglia; senza, quella naturale: pixel, o centesimi di millimetro per i disegni
    private fun size(name: String, scale: String, before: String, after: String): Double {
        val goal = value("${name}goal").takeIf { it > 0 }?.let { (it - value(before) - value(after)) / 15 } ?: (value(name) * if (metafile) 96 / 2540.0 else 1.0)
        return (goal * (values[scale]?.takeIf { it > 0 } ?: 100) / 100).takeIf { it > 0 }?.coerceAtMost(5000.0) ?: 96.0
    }

    val crop: String get() {
        val sides = listOf("piccropt" to "pich", "piccropr" to "picw", "piccropb" to "pich", "piccropl" to "picw").map { (side, size) -> value("${size}goal").takeIf { it > 0 }?.let { maxOf(0.0, value(side) / it * 100) } ?: 0.0 }
        return if (sides.all { it == 0.0 } || sides[0] + sides[2] >= 100 || sides[1] + sides[3] >= 100) "" else sides.joinToString(" ", "object-view-box:inset(", ");") { Css.number(it) + "%" }
    }
}

/** Le immagini di un RTF: stanno in mezzo al testo, quasi sempre in cifre esadecimali, e si rileggono dal file quando la pagina le chiede. */
internal class RtfPictures(private val file: Content) {
    private val all = ArrayList<RtfPicture>()

    fun address(picture: RtfPicture): String? {
        if (picture.start < 0 || picture.end <= picture.start || all.size >= MAX_PICTURES) return null
        all += picture
        return "res/picture-${all.size}"
    }

    fun resource(name: String): PageResource? {
        val p = name.removePrefix("picture-").toIntOrNull()?.let { all.getOrNull(it - 1) } ?: return null
        val length = p.end - p.start
        if (length > Pictures.MAX_BYTES * if (p.binary) 1L else 2L) return null
        val raw = ByteArray(length.toInt())
        file.input().use {
            it.seek(p.start)
            it.readFully(raw)
        }
        val bytes = if (p.binary) raw else plain(raw)
        return Pictures.resource(if (p.bitmap) Pictures.fromDib(bytes) ?: bytes else bytes)
    }

    private fun plain(hex: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(hex.size / 2)
        var high = -1
        for (b in hex) {
            val digit = Character.digit(b.toInt(), 16)
            if (digit < 0) continue
            high = if (high < 0) digit else {
                out.write((high shl 4) or digit)
                -1
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_PICTURES = 5000
    }
}
