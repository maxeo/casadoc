package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.powerpoint.PowerPointReader
import net.maxeo.casadoc.view.powerpoint.SlidePage
import java.io.File

/** Presentazioni PowerPoint di prima del 2007: ppt, pps e pot. */
object PptReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        // un pptx a cui hanno cambiato il nome
        if (file.stream().use { it.read() == 'P'.code && it.read() == 'K'.code }) return PowerPointReader.open(file, name)
        val container = CompoundFile.open(file)
        return try {
            SlidePage(PptPresentation(PptFile.open(container)))
        } catch (e: Throwable) {
            container.close()
            throw if (e is IndexOutOfBoundsException || e is StackOverflowError) PptFile.damaged() else e
        }
    }
}
