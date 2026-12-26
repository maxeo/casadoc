package net.maxeo.casadoc.studio

import android.media.MediaCodecList
import java.io.File

/**
 * I decodificatori dei pezzi sopra A, divisi fra quelli che si vedono: prima quelli del telefono, che sono pochi, poi quelli software. Se non basta
 * nemmeno questo si usano a turno, chiudendo quello fermo da più tempo: più piano, ma non manca niente. Tutto sul thread di OpenGL.
 */
internal class Decoders(
    /** Quanti di quelli del telefono al massimo: gli altri servono a Media3 e a chi scrive il video. */
    private val hardware: Int = Int.MAX_VALUE,
) {
    /** Chi ne tiene uno: può restare senza, e chiederlo di nuovo. */
    interface Holder

    private class Lent(val frames: TakeFrames, val software: Boolean)

    // dal meno usato di recente
    private val lent = LinkedHashMap<Holder, Lent>()

    /** Quello di [holder], aperto adesso se non c'era; null se per averlo bisogna toglierlo a un altro e [steal] è falso. */
    fun of(holder: Holder, file: File, patience: Int, steal: Boolean): TakeFrames? {
        lent.remove(holder)?.let {
            lent[holder] = it
            return it.frames
        }
        while (true) {
            val problem = try {
                return open(file, patience).also { lent[holder] = it }.frames
            } catch (e: Exception) {
                e
            }
            val other = lent.keys.firstOrNull() ?: throw problem
            if (!steal) return null
            close(other)
        }
    }

    /** Quanti ce ne sono adesso. */
    val open get() = lent.size

    fun close(holder: Holder) {
        lent.remove(holder)?.frames?.release()
    }

    private fun open(file: File, patience: Int): Lent {
        var first: Exception? = null
        if (lent.values.count { !it.software } < hardware) try {
            return Lent(TakeFrames(file, patience), false)
        } catch (e: Exception) {
            first = e
        }
        for (name in software(TakeFrames.mime(file))) try {
            return Lent(TakeFrames(file, patience, name), true)
        } catch (e: Exception) {
            first = first ?: e
        }
        throw first ?: IllegalStateException("no decoder")
    }

    private companion object {
        fun software(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.isSoftwareOnly && !it.isAlias && it.supportedTypes.any { t -> t.equals(mime, true) } }.map { it.name }
    }
}
