package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.psd.PsdOpener
import net.maxeo.casadoc.photoedit.xcf.XcfOpener
import net.maxeo.casadoc.photoedit.zip.KraOpener
import net.maxeo.casadoc.photoedit.zip.OraOpener
import net.maxeo.casadoc.photoedit.zip.PcraftOpener
import java.io.File

/** Apre i file coi livelli, qualunque sia il formato: lo dice il contenuto, non il nome. */
object LayerFiles {
    fun open(file: File, store: PixelStore, progress: (Float) -> Unit = {}): Opened = when (SaveFormat.ofLayers(file)) {
        SaveFormat.ORA -> OraOpener(file, store, progress).open()
        SaveFormat.PCRAFT -> PcraftOpener(file, store, progress).open()
        SaveFormat.XCF -> XcfOpener(file, store, progress).open()
        SaveFormat.KRA -> KraOpener(file, store, progress).open()
        else -> PsdOpener(file, store, progress).open()
    }
}
