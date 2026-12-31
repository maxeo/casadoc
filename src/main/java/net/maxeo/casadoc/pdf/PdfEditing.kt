package net.maxeo.casadoc.pdf

import com.tom_roush.harmony.awt.geom.AffineTransform
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException

object PdfEditing {
    /** Blu da penna, per firma e spunte. */
    val INK = intArrayOf(15, 35, 120)
    val HIGHLIGHT = intArrayOf(255, 232, 80)

    /** Un PDF da cambiare, che resta protetto com'era; non si toccano quelli che non lo permettono e quelli firmati, che perderebbero la firma. */
    internal fun open(source: File, temporaries: File, password: String): PDDocument {
        if (CasadocFormat.isSignedPdf(source.content().head(FileTypes.HEAD))) throw CasadocException(UiText(R.string.pdf_signed))
        val pdf = PDDocument.load(source, password, MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries))
        val problem = if (!pdf.currentAccessPermission.canModify()) R.string.pdftools_owner_needed else if (pdf.signatureDictionaries.isNotEmpty()) R.string.pdf_signed
        else return pdf.also(PdfProtection::keep)
        pdf.close()
        throw CasadocException(UiText(problem))
    }

    /** Scrive in [target] una copia di [source] con le pagine di [leaves], in quell'ordine, e sopra [marks]; se si apre con [password], anche la copia. Con [flat] un modulo
     *  non si compila più: i valori diventano parte della pagina. Altrimenti anche le firme si possono ancora cambiare; se [kept], quelle che
     *  c'erano già sono fra i [marks]. */
    fun edit(source: File, target: File, leaves: List<Leaf>, marks: List<Mark>, temporaries: File, password: String = "", flat: Boolean = false, kept: Boolean = false) {
        try {
            open(source, temporaries, password).use { pdf ->
                if (kept) KeptInk.erase(pdf) { it == null }
                if (flat) PdfForm.flatten(pdf)
                val form = pdf.documentCatalog.getAcroForm(null) != null
                val pages = pdf.pages.toList()
                for (leaf in leaves) if (leaf.turn != 0) pages[leaf.index].let { it.rotation = (it.rotation + leaf.turn) % 360 }
                val letters = Lettering(pdf)
                for (mark in marks) if (form && mark.content is Content.Ink) KeptInk.draw(pdf, mark, null) else draw(pdf, mark, letters)
                letters.finish()
                if (leaves.map { it.index } != pages.indices.toList()) {
                    for (p in pages) {
                        // quello che la pagina prende dal gruppo in cui sta va scritto su di lei prima di spostarla
                        p.resources = p.resources
                        p.mediaBox = p.mediaBox
                        p.cropBox = p.cropBox
                        p.rotation = p.rotation
                    }
                    for (p in pages) pdf.removePage(p)
                    for (leaf in leaves) pdf.addPage(pages[leaf.index])
                    // un indice o un collegamento può puntare ancora a una pagina tolta: il suo contenuto non deve restare nel file
                    val kept = leaves.map { it.index }.toSet()
                    pages.forEachIndexed { i, p ->
                        if (i !in kept) for (key in listOf(COSName.CONTENTS, COSName.RESOURCES, COSName.ANNOTS, COSName.THUMB, COSName.getPDFName("PieceInfo"))) p.cosObject.removeItem(key)
                    }
                }
                pdf.save(target)
            }
        } catch (e: InvalidPasswordException) {
            throw CasadocException(UiText(R.string.pdf_password_edit))
        } catch (e: IOException) {
            throw CasadocException(UiText(R.string.pdf_damaged_edit))
        }
    }

    internal fun frame(page: PDPage) = page.cropBox.let { PageFrame(it.lowerLeftX, it.lowerLeftY, it.width, it.height, page.rotation) }

    private fun Mark.at(s: Spot, frame: PageFrame) = frame.map(left + s.x * width, top + s.y * height)

    internal fun ink(out: PDPageContentStream, mark: Mark, s: Signature, frame: PageFrame) =
        strokes(out, s.strokes.map { line -> line.map { mark.at(it, frame) } }, s.pen * mark.width * frame.shownWidth, true)

    internal fun draw(pdf: PDDocument, mark: Mark, letters: Lettering) {
        val page = pdf.getPage(mark.page)
        val frame = frame(page)
        fun at(s: Spot) = mark.at(s, frame)
        PDPageContentStream(pdf, page, PDPageContentStream.AppendMode.APPEND, true, true).use { out ->
            when (val c = mark.content) {
                is Content.Ink -> c.signature?.let { ink(out, mark, it, frame) }
                is Content.Check -> strokes(out, (if (c.cross) CheckShape.cross else CheckShape.check).map { it.map(::at) }, CheckShape.PEN * mark.width * frame.shownWidth, false)
                Content.Highlight -> {
                    out.setGraphicsStateParameters(PDExtendedGraphicsState().apply { blendMode = BlendMode.MULTIPLY })
                    out.setNonStrokingColor(HIGHLIGHT[0], HIGHLIGHT[1], HIGHLIGHT[2])
                    val a = at(Spot(0f, 0f))
                    val b = at(Spot(1f, 1f))
                    out.addRect(minOf(a.x, b.x), minOf(a.y, b.y), kotlin.math.abs(b.x - a.x), kotlin.math.abs(b.y - a.y))
                    out.fill()
                }
                is Content.Text -> {
                    val size = mark.height * frame.shownHeight / c.em.y
                    // la direzione in cui si legge, che sulle pagine girate non è quella del foglio
                    val o = at(Spot(0f, 0f))
                    val e = at(Spot(1f, 0f))
                    val length = kotlin.math.hypot(e.x - o.x, e.y - o.y)
                    val dx = (e.x - o.x) / length
                    val dy = (e.y - o.y) / length
                    out.setNonStrokingColor(0, 0, 0)
                    c.text.lines().forEachIndexed { i, line ->
                        val p = at(Spot(0f, (i * TextShape.LINE + TextShape.BASELINE) / c.em.y))
                        out.beginText()
                        out.setTextMatrix(Matrix(AffineTransform(dx.toDouble(), dy.toDouble(), -dy.toDouble(), dx.toDouble(), p.x.toDouble(), p.y.toDouble())))
                        letters.show(out, line, size)
                        out.endText()
                    }
                }
            }
        }
    }

    internal fun check(out: PDPageContentStream, lines: List<List<Spot>>, side: Float) = strokes(out, lines, CheckShape.PEN * side, false)

    private fun strokes(out: PDPageContentStream, all: List<List<Spot>>, width: Float, smooth: Boolean) {
        out.setStrokingColor(INK[0], INK[1], INK[2])
        out.setLineCapStyle(1)
        out.setLineJoinStyle(1)
        out.setLineWidth(width)
        for (p in all) {
            if (smooth) curve(out, p) else p.forEachIndexed { i, s -> if (i == 0) out.moveTo(s.x, s.y) else out.lineTo(s.x, s.y) }
            out.stroke()
        }
    }

    // la stessa curva dello schermo: passa a metà fra un punto e l'altro
    private fun curve(out: PDPageContentStream, p: List<Spot>) {
        out.moveTo(p[0].x, p[0].y)
        if (p.size == 1) return out.lineTo(p[0].x + 0.01f, p[0].y)
        var from = p[0]
        for (i in 1 until p.size - 1) {
            val c = p[i]
            val to = Spot((c.x + p[i + 1].x) / 2, (c.y + p[i + 1].y) / 2)
            out.curveTo(from.x + (c.x - from.x) * 2 / 3, from.y + (c.y - from.y) * 2 / 3, to.x + (c.x - to.x) * 2 / 3, to.y + (c.y - to.y) * 2 / 3, to.x, to.y)
            from = to
        }
        out.lineTo(p.last().x, p.last().y)
    }
}
