package net.maxeo.casadoc.cases

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.DeflaterOutputStream

/** Scrive a mano dei PDF difficili, oggetto per oggetto: così si può sbagliare apposta, e non serve nessuna libreria. */
class HardPdf private constructor(private val out: OutputStream) {
    private var at = 0L
    private val places = ArrayList<Long>()

    private fun put(bytes: ByteArray) {
        out.write(bytes)
        at += bytes.size
    }

    private fun put(text: String) = put(text.toByteArray(Charsets.ISO_8859_1))

    /** Riserva un numero di oggetto, da scrivere dopo con [write]. */
    private fun reserve(): Int = places.run { add(0); size }

    private fun write(number: Int, body: String, stream: ByteArray? = null) {
        places[number - 1] = at
        put("$number 0 obj\n$body\n")
        if (stream != null) {
            put("stream\n")
            put(stream)
            put("\nendstream\n")
        }
        put("endobj\n")
    }

    private fun add(body: String, stream: ByteArray? = null) = reserve().also { write(it, body, stream) }

    private fun drawn(dictionary: String, commands: String) = add("<<$dictionary/Length ${commands.length}>>", commands.toByteArray())

    /** Il disegno di una pagina, compresso. */
    private fun content(commands: String): Int {
        val packed = ByteArrayOutputStream().also { b -> DeflaterOutputStream(b).use { it.write(commands.toByteArray(Charsets.ISO_8859_1)) } }.toByteArray()
        return add("<</Length ${packed.size}/Filter/FlateDecode>>", packed)
    }

    private fun finish(catalog: Int) {
        val table = at
        put("xref\n0 ${places.size + 1}\n0000000000 65535 f \n")
        for (p in places) put("%010d 00000 n \n".format(java.util.Locale.ROOT, p))
        put("trailer\n<</Size ${places.size + 1}/Root $catalog 0 R>>\nstartxref\n$table\n%%EOF\n")
    }

    /**
     * Un documento con le pagine date: per ognuna i comandi e le voci in più del suo dizionario. Con [group] le pagine stanno in un albero a
     * gruppi di quella grandezza, come fanno i programmi coi documenti lunghi, invece che in un elenco solo.
     */
    private fun document(fonts: Int, pages: List<Pair<String, String>>, catalog: String = "", properties: String = "", group: Int = 0) {
        val tree = reserve()
        val groups = if (group > 0) List((pages.size + group - 1) / group) { reserve() } else emptyList()
        val kids = pages.indices.map { i ->
            val (commands, more) = pages[i]
            val drawing = content(commands)
            val parent = if (group > 0) groups[i / group] else tree
            add("<</Type/Page/Parent $parent 0 R/Contents $drawing 0 R/Resources<</Font $fonts 0 R$properties>>${if ("/MediaBox" in more) "" else "/MediaBox[0 0 595 842]"}$more>>")
        }
        fun list(numbers: List<Int>) = numbers.joinToString(" ") { "$it 0 R" }
        groups.forEachIndexed { g, number ->
            val own = kids.subList(g * group, minOf(kids.size, (g + 1) * group))
            write(number, "<</Type/Pages/Parent $tree 0 R/Count ${own.size}/Kids[${list(own)}]>>")
        }
        write(tree, "<</Type/Pages/Count ${kids.size}/Kids[${list(if (group > 0) groups else kids)}]>>")
        finish(add("<</Type/Catalog/Pages $tree 0 R$catalog>>"))
    }

    companion object {
        private fun save(file: File, write: HardPdf.() -> Unit) = file.outputStream().buffered().use { out ->
            HardPdf(out).run {
                put("%PDF-1.7\n%âãÏÓ\n")
                write()
            }
        }

        private fun text(x: Int, y: Int, size: Int, text: String, font: String = "F1") = "BT /$font $size Tf $x $y Td ($text) Tj ET\n"

        private const val HELVETICA = "<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>"

        /**
         * Migliaia di pagine, ognuna col suo testo. [long]: per decine di migliaia, con le pagine a gruppi e «zafferano» solo nell'ultima. Il
         * testo di una pagina si compone quando la si scrive: tutte insieme non starebbero nella memoria di un telefono.
         */
        fun pages(file: File, count: Int, long: Boolean = false) = save(file) {
            val fonts = add("<</F1 ${add(HELVETICA)} 0 R>>")
            document(fonts, object : AbstractList<Pair<String, String>>() {
                override val size = count

                override fun get(index: Int): Pair<String, String> {
                    val p = index + 1
                    val last = if (long && p == count) text(60, 60, 10, "Qui si parla di zafferano.") else ""
                    return text(60, 780, 18, "Pagina $p di $count") + (1..45).joinToString("") { text(60, 760 - it * 15, 10, "Riga $it della pagina $p, con parole inventate per riempirla fino in fondo.") } + last to ""
                }
            }, group = if (long) 50 else 0)
        }

        /** Un modulo coi campi di ogni tipo, alcuni senza il disegno del valore, e una pagina girata; [blank] pagine vuote in fondo. */
        fun form(file: File, blank: Int = 0) = save(file) {
            val font = add(HELVETICA)
            val fonts = add("<</F1 $font 0 R>>")
            val on = drawn("/Type/XObject/Subtype/Form/BBox[0 0 16 16]", "0 0 m 16 16 l 0 16 m 16 0 l S")
            val fields = listOf(
                "/FT/Tx/T(nome)/V(Persona Inventata)/Rect[150 700 400 722]", "/FT/Tx/T(note)/Ff 4096/V(Prima riga\\rSeconda riga)/Rect[150 600 400 690]", "/FT/Tx/T(codice)/Ff 16777216/MaxLen 8/V(ABC123)/Rect[150 560 400 582]",
                "/FT/Btn/T(accetto)/V/Si/AS/Si/AP<</N<</Si $on 0 R>>>>/Rect[150 530 166 546]", "/FT/Ch/T(citta)/Ff 131072/Opt[(Uno)(Due)(Tre)]/V(Due)/Rect[150 490 400 512]", "/FT/Ch/T(elenco)/Opt[[(a)(Prima)][(b)(Seconda)]]/V(b)/Rect[150 430 400 480]", "/FT/Sig/T(firma)/Rect[150 350 400 410]",
            ).map { add("<</Type/Annot/Subtype/Widget/F 4/DA(/F1 12 Tf 0 g)$it/MK<</BC[0.4 0.4 0.4]>>>>") }
            val turned = add("<</Type/Annot/Subtype/Widget/F 4/DA(/F1 12 Tf 0 g)/FT/Tx/T(girato)/V(Campo su pagina girata)/Rect[100 300 122 600]/MK<</R 90/BC[0.4 0.4 0.4]>>>>")
            val labels = listOf("Nome" to 706, "Note" to 670, "Codice" to 566, "Accetto" to 533, "Citta" to 496, "Elenco" to 460, "Firma" to 380).joinToString("") { (t, y) -> text(60, y, 12, t) }
            document(fonts, listOf(text(60, 780, 18, "Modulo inventato") + labels to "/Annots[${fields.joinToString(" ") { "$it 0 R" }}]", text(60, 780, 18, "Pagina girata di 90 gradi") to "/Rotate 90/Annots[$turned 0 R]") + List(blank) { "" to "" },
                "/AcroForm<</NeedAppearances true/DA(/F1 12 Tf 0 g)/DR<</Font<</F1 $font 0 R>>>>/Fields[${(fields + turned).joinToString(" ") { "$it 0 R" }}]>>", group = if (blank > 0) 50 else 0)
        }

        /** Tre livelli: uno acceso, uno spento, uno che si vede solo stampando. */
        fun layers(file: File) = save(file) {
            val fonts = add("<</F1 ${add(HELVETICA)} 0 R>>")
            val (seen, off, print) = listOf("Acceso", "Spento", "Solo stampa").map { add("<</Type/OCG/Name($it)${if (it == "Solo stampa") "/Usage<</View<</ViewState/OFF>>/Print<</PrintState/ON>>>>" else ""}>>") }
            fun layer(name: String, commands: String) = "/OC /$name BDC\n${commands}EMC\n"
            document(fonts, listOf(text(60, 780, 18, "Livelli") + layer("L1", "0.2 0.5 0.9 rg 60 600 200 100 re f 0 g\n" + text(70, 640, 14, "Livello acceso")) + layer("L2", "0.9 0.2 0.2 rg 200 550 200 100 re f 0 g\n" + text(210, 590, 14, "NON SI DEVE VEDERE")) + layer("L3", text(60, 500, 14, "Solo stampa")) to ""),
                "/OCProperties<</OCGs[$seen 0 R $off 0 R $print 0 R]/D<</Order[$seen 0 R $off 0 R $print 0 R]/OFF[$off 0 R]/AS[<</Event/View/Category[/View]/OCGs[$print 0 R]>>]>>>>",
                "/Properties<</L1 $seen 0 R/L2 $off 0 R/L3 $print 0 R>>")
        }

        /** Caratteri nominati e non incorporati, latini e giapponesi, una codifica cambiata, un carattere disegnato (Type3) e uno che manca. */
        fun fonts(file: File) = save(file) {
            val box = drawn("", "1000 0 0 0 800 800 d1 0 0 800 800 re f")
            val names = linkedMapOf(
                "F1" to HELVETICA, "F2" to "<</Type/Font/Subtype/TrueType/BaseFont/CarattereInventato/Encoding/WinAnsiEncoding/FirstChar 32/LastChar 126/Widths[${"600 ".repeat(95)}]>>",
                "F3" to "<</Type/Font/Subtype/Type0/BaseFont/HeiseiMin-W3/Encoding/UniJIS-UTF16-H/DescendantFonts[<</Type/Font/Subtype/CIDFontType0/BaseFont/HeiseiMin-W3/CIDSystemInfo<</Registry(Adobe)/Ordering(Japan1)/Supplement 2>>/DW 1000>>]>>",
                "F4" to "<</Type/Font/Subtype/Type1/BaseFont/Times-Roman/Encoding<</Differences[65/Omega/alpha/Euro/eacute]>>>>",
                "F5" to "<</Type/Font/Subtype/Type3/FontBBox[0 0 1000 1000]/FontMatrix[0.001 0 0 0.001 0 0]/CharProcs<</q $box 0 R>>/Encoding<</Differences[97/q]>>/FirstChar 97/LastChar 97/Widths[1000]>>",
                "F6" to "<</Type/Font/Subtype/Type1/BaseFont/Symbol>>", "F7" to "<</Type/Font/Subtype/Type1/BaseFont/ZapfDingbats>>",
            )
            val fonts = add("<<${names.entries.joinToString("") { (n, f) -> "/$n ${add(f)} 0 R" }}>>")
            fun line(y: Int, label: String, code: String, font: String) = text(60, y, 11, label) + "BT /$font 18 Tf 260 $y Td $code Tj ET\n"
            document(fonts, listOf(text(60, 780, 18, "Caratteri") + line(740, "Non incorporato", "(Testo inventato)", "F2") + line(710, "Giapponese nominato", "<65E5672C8A9E30C630B930C8>", "F3") + line(680, "Codifica cambiata", "(ABCD)", "F4") +
                line(650, "Disegnato", "(aaa)", "F5") + line(620, "Symbol", "(abcd)", "F6") + line(590, "Dingbats", "(abcd)", "F7") + line(560, "Carattere che manca", "(Senza carattere)", "F9") + line(530, "Invisibile", "(invisibile)", "F1").replace("18 Tf 260", "18 Tf 3 Tr 260") to ""))
        }

        /** Pagine girate, con un riquadro che non parte da zero, enormi e minuscole. */
        fun turned(file: File) = save(file) {
            val fonts = add("<</F1 ${add(HELVETICA)} 0 R>>")
            val page = "0.8 0.9 1 rg 0 0 595 842 re f 0 g\n" + text(60, 780, 18, "In alto a sinistra") + text(60, 60, 18, "In basso a sinistra")
            document(fonts, listOf(0, 90, 180, 270, -90).map { page to "/Rotate $it" } + listOf(
                page to "/MediaBox[0 0 595 842]/CropBox[50 400 400 820]", page to "/MediaBox[-100 -100 595 842]/Rotate 90",
                "0.8 1 0.8 rg 0 0 14400 14400 re f 0 g\n" + text(600, 13000, 600, "Pagina di cinque metri") to "/MediaBox[0 0 14400 14400]", "1 0 0 rg 0 0 9 9 re f\n" to "/MediaBox[0 0 9 9]", page to "/MediaBox[0 0 595 842]/UserUnit 4",
            ))
        }
    }
}
