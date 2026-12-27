package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.io.File

/** Presentazioni PowerPoint (pptx). */
object PowerPointReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val pack = OfficePackage.open(file)
        return try {
            SlidePage(PptxPresentation(pack))
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }
}
