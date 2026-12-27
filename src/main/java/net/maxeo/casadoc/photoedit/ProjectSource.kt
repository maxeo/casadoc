package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.export.ExportSource
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.StripWriter

/** Il progetto dell'editor come immagine da esportare. Ogni disegno apre il motore e lo richiude: si usa da un thread qualunque. */
class ProjectSource(private val project: PhotoProject, private val store: PixelStore) : ExportSource {
    override val width = project.width
    override val height = project.height
    override val clear = PhotoFiles.clear(project)
    override val wide = project.wide

    override fun strips(width: Int, height: Int, ground: Int?, out: StripWriter, step: (Float) -> Unit) = Painter(store).use { painter ->
        val p = sized(width, height)
        painter.strips(p, ground) { pixels, count, top ->
            step(top.toFloat() / height)
            out.rows(pixels, count)
        }
    }

    private fun sized(width: Int, height: Int) = project.copy(selection = null).let { if (width == it.width && height == it.height) it else Edits.resize(it, width, height) }

    override fun part(left: Int, top: Int, w: Int, h: Int) = ProjectSource(Edits.canvas(project.copy(selection = null), w, h, Affine.move(-left.toDouble(), -top.toDouble())), store)
}
