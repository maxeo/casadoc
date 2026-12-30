package net.maxeo.casadoc.archive

import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipOutputStream

/**
 * Uno ZIP dove [setLevel] può cambiare da una voce all'altra. Fino ad Android 12 il compressore di sistema, se passa da «non comprimere» a
 * «comprimi», rovina la voce che segue: qui a ogni cambio se ne prende uno nuovo. [block] è quanto si scrive per volta: coi blocchi piccoli
 * di serie un file non compresso peserebbe l'uno per cento in più.
 */
class MixedZip(out: OutputStream, block: Int = 1 shl 16) : ZipOutputStream(out) {
    private var now = Deflater.DEFAULT_COMPRESSION

    init {
        buf = ByteArray(block)
    }

    override fun setLevel(level: Int) {
        if (level == now) return
        def.end()
        def = Deflater(level, true)
        now = level
    }
}
