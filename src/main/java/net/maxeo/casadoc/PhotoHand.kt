package net.maxeo.casadoc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.photoedit.Brush
import net.maxeo.casadoc.photoedit.Joining
import net.maxeo.casadoc.photoedit.Region
import net.maxeo.casadoc.photoedit.Spot

/** Come si sceglie una zona. */
enum class Picking { RECTANGLE, ELLIPSE, LASSO, WAND, BRUSH }

/** Che cosa si disegna. */
enum class Pen { BRUSH, PENCIL, ERASER, LINE, ARROW, RECTANGLE, ELLIPSE }

/** Come sono regolati selezioni e pennelli: resta mentre si cambia strumento. */
class PhotoHand {
    var picking by mutableStateOf(Picking.RECTANGLE)
    var joining by mutableStateOf(Joining.NEW)

    /** Quanto un colore può essere diverso da quello toccato, da 0 a 1. */
    var tolerance by mutableStateOf(0.35f)

    /** La bacchetta prende quel colore dovunque sia, non solo dove è attaccato. */
    var everywhere by mutableStateOf(false)

    var brush by mutableStateOf(Brush.HEAL)

    /** Quanto è largo il pennello sullo schermo, da 0 a 1: ingrandendo la foto si lavora più di fino. */
    var size by mutableStateOf(0.4f)
    var hardness by mutableStateOf(0.6f)
    var strength by mutableStateOf(0.5f)

    /** Sulla maschera: far riapparire invece di nascondere. */
    var reveal by mutableStateOf(false)

    /** Scontornando: il prossimo tocco tiene, o toglie. */
    var keeping by mutableStateOf(true)

    /** Per clonare: il punto toccato da cui copiare, e poi di quanto è lontano da dove si dipinge. */
    var source by mutableStateOf<Spot?>(null)
    var apart by mutableStateOf<Spot?>(null)

    /** La zona segnata per la toppa, che aspetta di essere trascinata. */
    var patch by mutableStateOf<Region?>(null)

    /** Di quanti punti allargare, stringere o sfumare. */
    var edge by mutableStateOf(10)

    // disegno e testo: il colore vale per tutti e due
    var pen by mutableStateOf(Pen.BRUSH)
    var ink by mutableStateOf(0xff3b30)
    var fill by mutableStateOf<Int?>(null)
    var width by mutableStateOf(0.3f)
    var fineness by mutableStateOf(0.12f)
    var softness by mutableStateOf(0.7f)
    var density by mutableStateOf(1f)

    /** Quanto è spessa la penna, in dp sullo schermo: il raggio. */
    val nib get() = if (pen == Pen.PENCIL) 0.5f + fineness * 6 else 2 + width * width * 70

    /** Il prossimo tocco sulla foto prende il suo colore. */
    var dropper by mutableStateOf<((Int) -> Unit)?>(null)

    fun put() {
        dropper = null
        patch = null
        source = null
        apart = null
    }

    /** Il raggio, in dp. */
    val reach get() = 3 + size * size * 95
}
