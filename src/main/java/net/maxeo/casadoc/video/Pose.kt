package net.maxeo.casadoc.video

/** Le forme del video fra cui si sceglie: larghezza [w] su altezza [h]. */
enum class VideoShape(val w: Int, val h: Int) {
    VERTICAL(9, 16), SQUARE(1, 1), PORTRAIT(4, 5), HORIZONTAL(16, 9)
}

/**
 * Come si mette dritta l'immagine di un pezzo, prima di tutto il resto: girata di [turn] gradi in senso orario (0, 90, 180 o 270) e poi, con [mirror],
 * specchiata da sinistra a destra. Si aggiunge al giro che il file dichiara di suo, che è già contato. Inquadrature e movimenti sono dell'immagine così.
 */
data class Pose(val turn: Int = 0, val mirror: Boolean = false) {
    val changes get() = turn != 0 || mirror

    /** Con un quarto di giro larghezza e altezza si scambiano. */
    val sideways get() = turn % 180 != 0

    /** La forma del pezzo, larghezza su altezza, da quella del suo file ([file], null se non si sa): si usa questa dovunque conti la forma. */
    fun aspect(file: Float?): Float? = if (sideways) file?.let { 1 / it } else file

    /** Quello che si vede girato ancora di un quarto a destra. Specchiati, per chi guarda è il contrario di quello che si gira sotto. */
    fun turned() = copy(turn = (turn + if (mirror) 270 else 90) % 360)

    /** Quello che si vede specchiato ancora una volta. */
    fun mirrored() = copy(mirror = !mirror)

    /**
     * Il punto del file che finisce in ([x], [y]) del pezzo dritto; tutto da 0 a 1, dall'alto a sinistra.
     */
    fun source(x: Float, y: Float): Pair<Float, Float> {
        val u = if (mirror) 1 - x else x
        return when (turn) {
            90 -> y to 1 - u
            180 -> 1 - u to 1 - y
            270 -> 1 - y to u
            else -> u to y
        }
    }

    /** Dove finisce, nel pezzo dritto, il punto ([x], [y]) del file: il contrario di [source]. */
    fun place(x: Float, y: Float): Pair<Float, Float> {
        val (u, v) = when (turn) {
            90 -> 1 - y to x
            180 -> 1 - x to 1 - y
            270 -> y to 1 - x
            else -> x to y
        }
        return (if (mirror) 1 - u else u) to v
    }

    companion object {
        /** Da un file: un giro che non è di quarti non si fa. */
        fun of(turn: Int, mirror: Boolean) = Pose(Math.floorMod(turn, 360).takeIf { it % 90 == 0 } ?: 0, mirror)
    }
}

/** Come è messo dritto il pezzo [id], di A o di un'altra traccia; null se non c'è. */
fun VideoProject.poseOf(id: String): Pose? = clips.find { it.id == id }?.pose ?: overlays.find { it.id == id }?.pose

/** Lo stesso montaggio col pezzo [id] messo dritto come dice [change]. Le zone nascoste e la parte da tenere girano con l'immagine. */
fun VideoProject.posed(id: String, change: (Pose) -> Pose): VideoProject =
    copy(clips = clips.map { c ->
        if (c.id != id) c else change(c.pose).let { new -> c.copy(pose = new, zones = ZoneEdits.posed(c.zones, c.pose, new), keep = c.keep?.posed(c.pose, new),
            second = c.second?.let { it.copy(zones = ZoneEdits.posed(it.zones, c.pose, new), keep = it.keep?.posed(c.pose, new)) }) }
    }, overlays = overlays.map { o -> if (o.id != id) o else change(o.pose).let { new -> o.copy(pose = new, zones = ZoneEdits.posed(o.zones, o.pose, new), keep = o.keep?.posed(o.pose, new)) } })
