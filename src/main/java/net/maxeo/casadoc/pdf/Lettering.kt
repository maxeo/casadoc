package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.font.PDType3Font
import net.maxeo.casadoc.format.isWide
import java.util.Locale

/**
 * Scrive del testo in [pdf]. Le lettere latine sono Helvetica, che ogni lettore ha già; le altre prendono la forma dai caratteri del
 * telefono, e solo quelle usate finiscono nel file, in caratteri «Type 3»: tracciati, ognuno col testo che rappresenta, che si cerca e si copia.
 * Il carattere vero non si può incorporare: per cinese, giapponese e coreano Android ha un `.ttc` con tracciati CFF, che pdfbox rifiuta.
 *
 * Con [hidden] il testo sta sotto un'immagine e non si vede: le lettere non hanno forma. Prima di salvare il PDF va chiamato [finish].
 */
class Lettering(private val pdf: PDDocument, private val hidden: Boolean = false) {
    private val fonts = ArrayList<Drawn>()
    private val codes = HashMap<String, Pair<Drawn, Int>>()
    private val blank by lazy { stream("1000 0 0 -200 1000 900 d1\n") }
    private val narrow by lazy { stream("500 0 0 -200 500 900 d1\n") }

    /** Scrive una riga nel testo già aperto di [out], da dove si è arrivati; quello che nemmeno il telefono sa scrivere non c'è. */
    fun show(out: PDPageContentStream, text: String, size: Float) {
        for (run in TextShape.runs(text)) {
            if (run.latin) {
                out.setFont(PDType1Font.HELVETICA, size)
                out.showText(run.letters.joinToString(""))
                continue
            }
            var font: Drawn? = null
            val hex = StringBuilder()
            fun flush() {
                if (hex.isEmpty()) return
                out.setFont(font!!.font, size)
                @Suppress("DEPRECATION") out.appendRawCommands("<$hex> Tj\n")
                hex.clear()
            }
            for (letter in run.letters) {
                val (own, code) = codes[letter + run.language] ?: add(letter, run.language) ?: continue
                if (own !== font) flush()
                font = own
                hex.append("%02X".format(code))
            }
            flush()
        }
    }

    /** Quanto è larga una riga scritta da [show], in altezze del carattere. */
    fun width(text: String): Float = if (!hidden) TextShape.width(text) else TextShape.runs(text).sumOf { run ->
        if (run.latin) TextShape.latinWidth(run.letters).toDouble() else run.letters.sumOf { if (it[0].isWide) 1.0 else 0.5 }
    }.toFloat()

    private fun add(letter: String, language: Locale?): Pair<Drawn, Int>? {
        val glyph = if (hidden) null else PhoneLetters.glyph(letter, language) ?: return null
        val font = fonts.lastOrNull()?.takeIf { it.size < 255 } ?: Drawn().also { fonts += it }
        val wide = letter[0].isWide
        val shape = when {
            glyph != null -> stream(glyph.drawing)
            wide -> blank
            else -> narrow
        }
        return (font to font.add(letter, glyph?.width ?: if (wide) 1000 else 500, shape)).also { codes[letter + language] = it }
    }

    /** Scrive nei caratteri che testo rappresentano le loro lettere. */
    fun finish() = fonts.forEach { it.finish() }

    private fun stream(content: String): COSStream = pdf.document.createCOSStream().also { s ->
        s.createOutputStream(COSName.FLATE_DECODE).use { it.write(content.toByteArray(Charsets.US_ASCII)) }
    }

    /** Un carattere fatto dalle lettere che servono, al massimo 255. */
    private inner class Drawn {
        private val letters = ArrayList<String>()
        private val shapes = COSDictionary()
        private val names = COSArray().apply { add(COSInteger.ONE) }
        private val widths = COSArray()
        private val dictionary = COSDictionary().apply {
            setItem(COSName.TYPE, COSName.FONT)
            setItem(COSName.SUBTYPE, COSName.TYPE3)
            setItem(COSName.FONT_BBOX, numbers(-300, -400, 1300, 1200))
            setItem(COSName.FONT_MATRIX, COSArray().apply { for (x in listOf(0.001f, 0f, 0f, 0.001f, 0f, 0f)) add(com.tom_roush.pdfbox.cos.COSFloat(x)) })
            setItem(COSName.CHAR_PROCS, shapes)
            setItem(COSName.ENCODING, COSDictionary().apply {
                setItem(COSName.TYPE, COSName.ENCODING)
                setItem(COSName.DIFFERENCES, names)
            })
            setItem(COSName.RESOURCES, COSDictionary())
            setInt(COSName.FIRST_CHAR, 1)
            setItem(COSName.WIDTHS, widths)
        }
        val font by lazy { PDType3Font(dictionary) }
        val size get() = letters.size

        fun add(letter: String, width: Int, shape: COSStream): Int {
            letters += letter
            val name = COSName.getPDFName("g$size")
            shapes.setItem(name, shape)
            names.add(name)
            widths.add(COSInteger.get(width.toLong()))
            dictionary.setInt(COSName.LAST_CHAR, size)
            return size
        }

        fun finish() {
            val map = StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapName /Casadoc def\n/CMapType 2 def\n1 begincodespacerange\n<00> <FF>\nendcodespacerange\n")
            letters.withIndex().chunked(100).forEach { part ->
                map.append("${part.size} beginbfchar\n")
                for ((i, s) in part) map.append("<%02X> <%s>\n".format(i + 1, s.toByteArray(Charsets.UTF_16BE).joinToString("") { "%02X".format(it) }))
                map.append("endbfchar\n")
            }
            dictionary.setItem(COSName.TO_UNICODE, stream(map.append("endcmap\nend\nend\n").toString()))
        }
    }

    private fun numbers(vararg all: Long) = COSArray().apply { for (x in all) add(COSInteger.get(x)) }
}
