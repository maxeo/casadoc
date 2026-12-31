package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText
import java.io.ByteArrayOutputStream
import java.text.BreakIterator
import java.util.Locale

/** Disegna il valore di un campo quando il carattere scelto dal modulo non ha quelle lettere. */
internal class FieldLook(private val pdf: PDDocument, private val form: PDAcroForm, private val letters: Lettering) {
    private class Row(val text: String, val x: Float, val y: Float)

    /** Scrive [shown] in tutti i riquadri di [field]. Falso se qualche segno manca anche nel telefono: al suo posto c'è un quadratino. */
    fun draw(field: PDVariableText, shown: String): Boolean {
        val look = field.defaultAppearance.orEmpty()
        // il riquadro vuoto, col suo sfondo e il suo bordo, lo fa pdfbox
        clear(field)
        val language = TextShape.language(shown)
        var whole = true
        val text = TextShape.letters(shown.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ')).joinToString("") {
            if (it == "\n" || TextShape.writable(it, language)) it else MISSING.also { whole = false }
        }
        for (w in field.widgets) put(field, w, text, w.cosObject.getString(COSName.DA) ?: look)
        return whole
    }

    /** Una casella accesa di cui il modulo non ha il disegno resterebbe vuota: si fa la spunta. */
    fun tick(field: PDButton) {
        for (w in field.widgets) {
            if ((w.appearanceState?.name ?: PdfForm.OFF) == PdfForm.OFF) continue
            val stream = w.normalAppearanceStream ?: continue
            if (!stream.cosObject.createInputStream().use { it.readBytes() }.toString(Charsets.ISO_8859_1).isBlank()) continue
            val box = (stream.bBox?.takeIf { it.width > 0 && it.height > 0 } ?: w.rectangle?.let { PDRectangle(it.width, it.height) } ?: continue).also { stream.bBox = it }
            val side = minOf(box.width, box.height)
            val left = box.lowerLeftX + (box.width - side) / 2
            val top = box.upperRightY - (box.height - side) / 2
            if (stream.resources == null) stream.resources = PDResources()
            stream.cosObject.createOutputStream(COSName.FLATE_DECODE).use { bytes ->
                PDPageContentStream(pdf, stream, bytes).use { out -> PdfEditing.check(out, CheckShape.check.map { line -> line.map { Spot(left + it.x * side, top - it.y * side) } }, side) }
            }
        }
    }

    private fun clear(field: PDVariableText) {
        fun empty() = when (field) {
            is PDTextField -> field.value = ""
            else -> field.setValue("")
        }
        if (runCatching { empty() }.isSuccess) return
        // il carattere del modulo manca del tutto: si scrive in Helvetica
        val resources = form.defaultResources ?: PDResources().also { form.defaultResources = it }
        resources.put(COSName.getPDFName("CasadocHelv"), PDType1Font.HELVETICA)
        for (w in field.widgets) if (w.cosObject !== field.cosObject) w.cosObject.removeItem(COSName.DA)
        field.defaultAppearance = "/CasadocHelv 0 Tf 0 g"
        empty()
    }

    private fun put(field: PDVariableText, widget: PDAnnotationWidget, text: String, style: String) {
        val stream = widget.normalAppearanceStream ?: return
        val box = stream.bBox ?: return
        val edge = maxOf(1f, widget.borderStyle?.width ?: 0f) * 2
        val width = box.width - 2 * edge
        val height = box.height - 2 * edge
        if (text.isBlank() || width <= 0 || height <= 0) return
        val wanted = SIZE.find(style)?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val left = box.lowerLeftX + edge
        val top = box.upperRightY - edge
        val multiline = field is PDTextField && field.isMultiline
        val cells = (field as? PDTextField)?.takeIf { it.isComb }?.maxLen ?: 0
        val lines: List<String>
        var size: Float
        val rows = ArrayList<Row>()
        if (multiline) {
            // quello che non ci sta si scrive più piccolo: tagliato si perderebbe senza che nessuno se ne accorga
            size = if (wanted > 0) wanted else 12f
            while (size > 1f && wrap(text, width / size).size * size * TextShape.LINE > height) size *= 0.95f
            lines = wrap(text, width / size)
            lines.forEachIndexed { i, line -> rows += Row(line, left + shift(field, width - TextShape.width(line) * size), top - (i * TextShape.LINE + TextShape.BASELINE) * size) }
        } else {
            val line = text.replace('\n', ' ')
            size = minOf(if (wanted > 0) wanted else height / TextShape.LINE, height)
            // la metà di una lettera, dalla riga di base in su
            fun base() = box.lowerLeftY + box.height / 2 - size * 0.36f
            if (cells > 0) {
                val all = TextShape.letters(line)
                size = minOf(size, box.width / cells / (all.maxOf(TextShape::width).coerceAtLeast(0.1f)))
                all.forEachIndexed { i, s -> rows += Row(s, box.lowerLeftX + (i + 0.5f) * box.width / cells - TextShape.width(s) * size / 2, base()) }
            } else {
                val natural = TextShape.width(line)
                if (natural > 0) size = minOf(size, width / natural)
                rows += Row(line, left + shift(field, width - natural * size), base())
            }
        }
        val drawing = ByteArrayOutputStream()
        if (stream.resources == null) stream.resources = PDResources()
        PDPageContentStream(pdf, stream, drawing).use { out ->
            out.saveGraphicsState()
            out.addRect(box.lowerLeftX + edge / 2, box.lowerLeftY + edge / 2, box.width - edge, box.height - edge)
            out.clip()
            out.beginText()
            @Suppress("DEPRECATION") out.appendRawCommands((COLOR.findAll(style).lastOrNull()?.value ?: "0 g") + "\n")
            var x = 0f
            var y = 0f
            for (r in rows) {
                out.newLineAtOffset(r.x - x, r.y - y)
                x = r.x
                y = r.y
                letters.show(out, r.text, size)
            }
            out.endText()
            out.restoreGraphicsState()
        }
        // dentro la parte che chi cambia il campo riscrive: fuori, il testo vecchio resterebbe sotto quello nuovo
        val old = stream.cosObject.createInputStream().use { it.readBytes() }.toString(Charsets.ISO_8859_1)
        val own = drawing.toByteArray().toString(Charsets.ISO_8859_1)
        val end = old.lastIndexOf("EMC")
        val all = if (end < 0) "$old\n/Tx BMC\n$own\nEMC\n" else old.substring(0, end) + "\n$own\n" + old.substring(end)
        stream.cosObject.createOutputStream(COSName.FLATE_DECODE).use { it.write(all.toByteArray(Charsets.ISO_8859_1)) }
    }

    private fun shift(field: PDVariableText, free: Float) = when (field.q) {
        PDVariableText.QUADDING_CENTERED -> free / 2
        PDVariableText.QUADDING_RIGHT -> free
        else -> 0f
    }

    /** Va a capo dove la lingua lo permette (in giapponese una riga non comincia con «。»), in righe larghe al massimo [width] altezze del carattere. */
    private fun wrap(text: String, width: Float): List<String> = text.split('\n').flatMap { line ->
        val out = arrayListOf("")
        fun add(piece: String): Boolean = (TextShape.width((out.last() + piece).trimEnd()) <= width || out.last().isEmpty() && piece.length == 1).also { if (it) out[out.lastIndex] += piece }
        val at = BreakIterator.getLineInstance(TextShape.language(line) ?: Locale.ROOT).apply { setText(line) }
        var from = 0
        var to = at.next()
        while (to != BreakIterator.DONE) {
            val piece = line.substring(from, to)
            if (!add(piece)) {
                if (out.last().isNotEmpty()) out += ""
                // una parola più lunga della riga si spezza
                if (!add(piece)) for (s in TextShape.letters(piece)) if (!add(s)) {
                    if (out.last().isNotEmpty()) out += ""
                    out[out.lastIndex] = s
                }
            }
            from = to
            to = at.next()
        }
        out.map { it.trimEnd() }
    }

    private companion object {
        val SIZE = Regex("([\\d.]+)\\s+Tf")
        val COLOR = Regex("(?:[\\d.]+\\s+)+(?:g|rg|k)\\b")
        const val MISSING = "□"
    }
}
