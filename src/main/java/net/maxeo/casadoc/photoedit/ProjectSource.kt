package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.export.ExportSource
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.StripWriter

/**
 * Il progetto dell'editor come immagine da esportare. Ogni disegno apre il motore e lo richiude, e si usa da un thread qualunque; dentro [together]
 * il motore è [held], uno solo, perché aprirne uno nuovo vuol dire preparare di nuovo la grafica e ricaricare la foto.
 */
class ProjectSource(private val project: PhotoProject, private val store: PixelStore, private val held: Painter? = null) : ExportSource {
    override val width = project.width
    override val height = project.height
    override val clear = PhotoFiles.clear(project)
    override val wide = project.wide

    override fun strips(width: Int, height: Int, ground: Int?, out: StripWriter, step: (Float) -> Unit) = drawing { painter ->
        val p = sized(width, height)
        painter.strips(p, ground) { pixels, count, top ->
            step(top.toFloat() / height)
            out.rows(pixels, count)
        }
    }

    private fun <T> drawing(use: (Painter) -> T): T = if (held != null) use(held) else Painter(store).use(use)

    override fun <T> together(use: (ExportSource) -> T): T = drawing { use(ProjectSource(project, store, it)) }

    private fun sized(width: Int, height: Int) = project.copy(selection = null).let { if (width == it.width && height == it.height) it else Edits.resize(it, width, height) }

    override fun part(left: Int, top: Int, w: Int, h: Int) = ProjectSource(Edits.canvas(project.copy(selection = null), w, h, Affine.move(-left.toDouble(), -top.toDouble())), store, held)
}
