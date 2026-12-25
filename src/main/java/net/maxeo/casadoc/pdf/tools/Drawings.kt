package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import java.io.IOException
import java.util.IdentityHashMap
import kotlin.math.hypot

/** Quello che una pagina disegna con «Do»: legge i comandi uno alla volta, senza disegnare e senza tenerli. */
internal object Drawings {
    /** I nomi usati dal contenuto della pagina (non da quello dei disegni che contiene). */
    fun names(page: PDPage): Set<COSName> = HashSet<COSName>().apply { read(PDFStreamParser(page)) { op, args -> if (op == "Do") (args.lastOrNull() as? COSName)?.let(::add) } }

    private fun read(parser: PDFStreamParser, on: (String, List<COSBase>) -> Unit) {
        val args = ArrayList<COSBase>()
        while (true) {
            val token = parser.parseNextToken() ?: break
            if (token is Operator) {
                on(token.name, args)
                args.clear()
            } else if (token is COSBase && args.size < 64) args += token
        }
    }

    /** La trasformazione dei comandi «cm», come nella norma: a b c d e f. */
    private class Turn(val a: Float, val b: Float, val c: Float, val d: Float) {
        /** Prima questa, poi [m]; dove cade non serve, solo quanto è grande. */
        fun then(m: Turn) = Turn(a * m.a + b * m.c, a * m.b + b * m.d, c * m.a + d * m.c, c * m.b + d * m.d)
    }

    private fun turn(x: List<COSBase>): Turn? {
        val n = x.map { (it as? COSNumber)?.floatValue() ?: return null }
        return if (n.size < 4) null else Turn(n[0], n[1], n[2], n[3])
    }

    /** Quanto è grande al massimo ogni immagine sulle pagine, in pollici: larghezza e altezza. */
    class Sizes {
        private val sizes = IdentityHashMap<COSStream, FloatArray>()
        private var drawn = 0

        /** Falso se una pagina non si è potuta seguire: le misure potrebbero mancare di qualcosa. */
        var complete = true
            private set

        operator fun get(image: COSStream): FloatArray? = sizes[image]

        fun add(page: PDPage) {
            // UserUnit: quanti settantaduesimi di pollice vale un'unità
            val unit = page.cosObject.getFloat(key("UserUnit"), 1f).coerceAtLeast(0.01f) / 72
            drawn = 0
            try {
                walk(PDFStreamParser(page), page.resources?.cosObject, Turn(unit, 0f, 0f, unit), 0)
            } catch (e: IOException) {
                complete = false
            }
        }

        private fun walk(parser: PDFStreamParser, resources: COSDictionary?, start: Turn, depth: Int) {
            var now = start
            val saved = ArrayDeque<Turn>()
            read(parser) { op, args ->
                when (op) {
                    "q" -> saved.addLast(now)
                    "Q" -> saved.removeLastOrNull()?.let { now = it }
                    "cm" -> turn(args)?.let { now = it.then(now) }
                    "Do" -> {
                        val x = resources?.dictionary(COSName.XOBJECT)?.getDictionaryObject(args.lastOrNull() as? COSName ?: return@read) as? COSStream ?: return@read
                        // disegni dentro disegni possono moltiplicarsi all'infinito
                        if (++drawn > 100_000 || depth > 12) throw IOException("troppi disegni")
                        when (x.getCOSName(COSName.SUBTYPE)) {
                            COSName.IMAGE -> sizes.getOrPut(x) { FloatArray(2) }.let {
                                it[0] = maxOf(it[0], hypot(now.a, now.b))
                                it[1] = maxOf(it[1], hypot(now.c, now.d))
                            }
                            COSName.FORM -> walk(PDFStreamParser(x), x.dictionary(COSName.RESOURCES) ?: resources, x.array(COSName.MATRIX)?.let { m -> turn(m.toList()) }?.then(now) ?: now, depth + 1)
                        }
                    }
                }
            }
        }
    }
}
