package net.maxeo.casadoc.photoedit

/** Quanti punti di [pixels] ci sono per ogni valore, contando solo quelli che si vedono: rosso, verde e blu, e prima la loro somma. */
internal fun counts(pixels: IntArray): List<IntArray> = List(4) { IntArray(256) }.also { all ->
    for (p in pixels) if (p ushr 24 > 127) for (c in 0..2) (p ushr 16 - c * 8 and 255).let { v ->
        all[c + 1][v]++
        all[0][v]++
    }
}

/** L'immagine fino a quello che sta sotto il livello [id]. */
internal fun PhotoProject.below(id: String): PhotoProject {
    val at = layers.indexOfFirst { l -> l.all.any { it.id == id } }
    return if (at <= 0) this else copy(layers = layers.take(at))
}

/** Il filtro, o con [effects] l'effetto, che si sta cambiando: quello [chosen], se no l'ultimo che c'è. */
internal fun PhotoProject.tried(chosen: Layer?, effects: Boolean): Layer? {
    fun mine(l: Layer) = if (effects) l.adjustment is Style else l.adjustment is Filter
    return chosen?.takeIf(::mine) ?: layers.lastOrNull(::mine)
}

/** Quello che c'è sotto [now]: le prove si fanno lì, e non cambiano mentre se ne prova una. */
internal fun PhotoProject.under(now: Layer?) = copy(selection = null, layers = layers.takeWhile { it.id != now?.id })

/** La prova di [a]; senza, com'è. */
internal fun PhotoProject.trying(a: Adjustment?) = copy(layers = layers + listOfNotNull(a?.let { Layer("sample", "", Adjust(it)) }))

/** Il lato lungo di una prova, e dell'immagine su cui si contano i valori. */
internal const val TRIAL = 180
internal const val COUNTED = 400
