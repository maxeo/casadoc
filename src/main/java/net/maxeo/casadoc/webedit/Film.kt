package net.maxeo.casadoc.webedit

import java.io.OutputStream

/** Un montaggio che si guarda nel browser mentre va: un MP4 a pezzi, fatto man mano che serve. Da qualunque thread. */
interface Film : AutoCloseable {
    /** Da che istante del montaggio comincia davvero: anche un po' prima di quello chiesto. */
    val from: Long

    /** Quanto spostare i tempi che ci sono dentro per avere quelli del montaggio. */
    val offset: Long

    /** Bloccante: comincia, e dà il tipo coi codec quando ci sono i primi byte. Lancia se non si riesce; null se intanto è stato fermato o [alive] dice di no. */
    fun start(alive: () -> Boolean): String?

    /** Il browser è arrivato a [at]: si va avanti solo di qualche secondo oltre. */
    fun reached(at: Long)

    /** Scrive fino alla fine; se si ferma prima lancia, così il browser sa che manca qualcosa. */
    fun write(out: OutputStream, alive: () -> Boolean)

    /** Ferma tutto, senza aspettare. */
    override fun close()
}
