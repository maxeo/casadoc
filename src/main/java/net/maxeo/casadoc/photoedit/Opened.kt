package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.gl.Drawing
import kotlin.math.abs

/** Quello che in un file di un altro programma c'era e qui non si può tenere modificabile: prima di salvare si dice, e si salva una copia. */
enum class Lost { TEXT, EFFECTS, SMART, SHAPES, ADJUSTMENTS, BLENDING, DEPTH, COLORS, CHANNELS, LOOK, DAMAGED }

/** Un file a livelli aperto. [whole] è l'immagine come la vedeva chi l'ha salvato, se nel file c'è. */
class Opened(val project: PhotoProject, val lost: Set<Lost>, val whole: PixelRef?) {
    /**
     * Se coi livelli che si sanno leggere l'immagine viene diversa da com'era, [whole] va in cima come un livello in più, di nome [name]: si vede
     * com'era, e nascondendolo si lavora su quelli sotto.
     */
    fun checked(store: PixelStore, drawing: Drawing, name: String): Opened {
        val w = whole ?: return this
        var level = 0
        while (maxOf(PixelFile.half(w.width, level), PixelFile.half(w.height, level)) > SIDE) level++
        // rimpicciolendo, le righe sottili di un disegno cambiano da sole: quello che in piccolo pare diverso si riguarda a grandezza piena
        if (!differs(store, drawing, w, level) || level > 0 && !differs(store, drawing, w, 0)) return this
        // se l'immagine è trasparente, sotto si vedrebbero anche gli altri
        val under = if (w.clear) project.layers.map { it.copy(visible = false) } else project.layers
        return Opened(project.copy(layers = under + Layer(Edits.newId(), name, Picture(w))), lost + Lost.LOOK, w)
    }

    /** Se i livelli e [w], ridotti [level] volte a metà, si distinguono a occhio. */
    private fun differs(store: PixelStore, drawing: Drawing, w: PixelRef, level: Int): Boolean {
        val (pw, ph) = PixelFile.half(w.width, level) to PixelFile.half(w.height, level)
        var sum = 0L
        var far = 0L
        drawing.strips(if (level == 0) project else Edits.resize(project, pw, ph)) { pixels, count, top ->
            val was = store.read(w, level, 0, top, pw, count)
            for (i in 0 until pw * count) {
                val a = pixels[i]
                val b = was[i]
                // stesi sul bianco: dove è trasparente il colore non conta
                val d = (0..16 step 8).maxOf { s -> abs(matted(a, s) - matted(b, s)) }
                sum += d
                if (d > 24) far++
            }
        }
        val n = pw.toLong() * ph
        return sum > n * 2 || far * 200 > n
    }

    private fun matted(c: Int, shift: Int) = (c ushr 24).let { a -> ((c ushr shift and 255) * a + 255 * (255 - a)) / 255 }

    private companion object {
        const val SIDE = 512
    }
}
