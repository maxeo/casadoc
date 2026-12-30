package net.maxeo.casadoc.video

/**
 * Come si vede un pezzo a un certo istante: gli effetti accesi e la transizione in corso. Anteprima ed esportazione chiedono a questo, così
 * vedono la stessa cosa.
 */
data class Look(
    val effects: List<Effect> = emptyList(),
    val transition: TransitionKind? = null,
    /** Da 0, dove la transizione comincia o finisce, a 1 sul taglio. */
    val amount: Float = 0f,
    /** Vero nella seconda metà, dopo il taglio: si viene dal pezzo prima. */
    val incoming: Boolean = false,
    /** Per i lampi: acceso o spento. */
    val flash: Boolean = false,
) {
    val plain get() = effects.isEmpty() && transition == null
}

/** I tempi di un pezzo nel montaggio, e le transizioni ai suoi due tagli. */
class ClipLooks(project: VideoProject, val index: Int, /** Gli effetti di un pezzo, che si possono cambiare mentre si guarda. */ private val effectsOf: (Clip) -> List<Effect> = Clip::effects) {
    private val clip = project.clips[index]
    private val start = project.starts[index]
    val length = clip.length
    /** Metà della transizione all'inizio e alla fine; 0 se non c'è. */
    private val head = clip.transition?.takeIf { index > 0 }?.let { it.kind to half(project, index, it) }
    private val tail = project.clips.getOrNull(index + 1)?.transition?.let { it.kind to half(project, index + 1, it) }
    val opening get() = head?.first
    val closing get() = tail?.first

    /** Gli effetti accesi sul bordo degli altri due pezzi: l'ultimo istante di quello prima e il primo del seguente. */
    private val previous = project.clips.getOrNull(index - 1)
    private val next = project.clips.getOrNull(index + 1)
    val effectsBefore get() = previous?.let { it.effectsAt(it.end - 1) }.orEmpty()
    val effectsAfter get() = next?.let { it.effectsAt(it.start) }.orEmpty()

    /** I fermi che hanno già i loro colori (vedi PairStill): non si rimettono. */
    val bakedBefore get() = baked(previous, effectsBefore)
    val bakedAfter get() = baked(next, effectsAfter)

    /** L'istante del file del pezzo, per quello che cambia a ogni fotogramma. */
    fun fileTime(local: Long) = clip.fileAt(local)

    /** All'istante [local] dall'inizio del pezzo. */
    fun at(local: Long): Look {
        val fileTime = clip.fileAt(local)
        val on = clip.effectsAt(fileTime)
        val montage = start + local
        head?.let { (kind, h) ->
            if (h > 0 && local < h) return Look(on, kind, 1f - local.toFloat() / h, true, flash(montage))
        }
        tail?.let { (kind, h) ->
            if (h > 0 && length - local <= h) return Look(on, kind, 1f - (length - local).toFloat() / h, false, flash(montage))
        }
        return Look(on)
    }

    /** Gli effetti accesi all'istante [time] del file. */
    private fun Clip.effectsAt(time: Long): List<Effect> = effectsOf(this).at(time)

    private fun flash(montage: Long) = (montage * 12 / 1_000_000) % 2 == 1L

    companion object {
        /** Se nel fermo di [clip] gli effetti [on] vanno messi ripresa per ripresa, prima di comporle. Anche con una parte da tenere: fuori il nero deve restare nero. */
        fun baked(clip: Clip?, on: List<Effect>) = on.textured || clip?.second?.effects != null || clip?.keep != null || clip?.second?.keep != null

        /** Metà della durata vera di una transizione: mai più di metà del più corto dei due pezzi. */
        fun half(p: VideoProject, index: Int, t: Transition): Long = minOf(t.length, Edits.longestTransition(p, index)) / 2

        /** Il tratto del montaggio coperto dalla transizione del taglio prima di [index]. */
        fun span(p: VideoProject, index: Int): LongRange? {
            val t = p.clips.getOrNull(index)?.transition ?: return null
            if (index == 0) return null
            val h = half(p, index, t)
            val cut = p.starts[index]
            return (cut - h)..(cut + h)
        }
    }
}

/** Quelli accesi all'istante [time] del file, uno per tipo. */
fun List<Effect>.at(time: Long): List<Effect> = filter { time >= it.start && time < it.end && it.amount > 0 }.distinctBy { it.kind }

/** Ce n'è almeno uno che non è solo un colore o una sfocatura. */
val List<Effect>.textured get() = any { it.kind.textured }

/**
 * I colori degli effetti accesi messi insieme in una sola matrice 4×5 (ultima colonna in unità 0–255), nell'ordine di [EffectKind]:
 * sono le stesse matrici dell'anteprima della fotocamera, così il montaggio dà gli stessi colori.
 */
fun colorMatrix(effects: List<Effect>): FloatArray {
    var m = EffectColors.matrix(EffectKind.BLUR) // quella che non cambia niente
    for (effect in effects.sortedBy { it.kind }) if (effect.kind != EffectKind.BLUR && !effect.kind.textured) m = combine(EffectColors.matrix(effect), m)
    return m
}

/** [a] dopo [b]: la matrice che fa prima [b] e poi [a]. */
private fun combine(a: FloatArray, b: FloatArray): FloatArray {
    val r = FloatArray(20)
    for (i in 0 until 4) {
        for (j in 0 until 5) {
            var s = if (j == 4) a[i * 5 + 4] else 0f
            for (k in 0 until 4) s += a[i * 5 + k] * b[k * 5 + j]
            r[i * 5 + j] = s
        }
    }
    return r
}
