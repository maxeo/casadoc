package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.powerpoint.SlidePage
import java.io.File

/** Presentazioni OpenDocument: odp, otp e fodp, che è lo stesso XML senza lo zip. */
object OdpReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val source = OdpFile.open(file)
        return try {
            SlidePage(OdpPresentation(source))
        } catch (e: Throwable) {
            source.close()
            throw e
        }
    }
}
