package net.maxeo.casadoc.l10n

import net.maxeo.casadoc.R
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Un testo delle risorse com'è scritto nel file; [forms] ha le forme di un plurale, o una sola voce vuota. */
class Entry(val name: String, val file: String, val plural: Boolean, val translatable: Boolean, val forms: Map<String, String>)

/** Le cartelle dei testi: `values`, `values-it`… */
object TextFolders {
    val res = File("src/main/res")

    /** Le cartelle che contengono testi tradotti, senza quella di riserva. */
    val languages: List<File> = res.listFiles()!!.filter { it.name.startsWith("values-") && texts(it).isNotEmpty() }.sortedBy { it.name }

    private fun texts(folder: File) = folder.listFiles()!!.filter { it.name.startsWith("strings") && it.extension == "xml" }.sortedBy { it.name }

    fun read(folder: File): List<Entry> = texts(folder).flatMap { file ->
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val nodes = root.childNodes
        (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.map { e ->
            val plural = e.tagName == "plurals"
            val items = e.getElementsByTagName("item")
            Entry(e.getAttribute("name"), file.name, plural, e.getAttribute("translatable") != "false",
                if (plural) (0 until items.length).associate { i -> (items.item(i) as Element).let { it.getAttribute("quantity") to it.textContent } }
                else mapOf("" to e.textContent))
        }
    }
}

/** I testi letti dai file delle risorse, in italiano se non si chiede altro: sul PC quelle di Android non ci sono. */
class XmlTexts(folder: String, override val locale: Locale) : Texts {
    /** Lo chiama il ServiceLoader. */
    constructor() : this("values-it", Locale.ITALY)

    private val texts: Map<Int, Entry> = run {
        val all = (TextFolders.read(File(TextFolders.res, "values")) + TextFolders.read(File(TextFolders.res, folder))).associateBy { it.name }
        (R.string::class.java.fields + R.plurals::class.java.fields).mapNotNull { f -> all[f.name]?.let { f.getInt(null) to it } }.toMap()
    }

    override fun string(id: Int, args: Array<Any>): String = fill(texts.getValue(id).forms.getValue(""), args)

    override fun plural(id: Int, n: Int, args: Array<Any>): String = texts.getValue(id).forms.let { fill(it.getValue(if (n == 1 && "one" in it) "one" else "other"), args) }

    // come Android: senza argomenti il testo non passa dai segnaposto
    private fun fill(raw: String, args: Array<Any>) = plain(raw).let { if (args.isEmpty()) it else String.format(locale, it, *args) }

    private fun plain(raw: String) = Regex("""\\(u[0-9a-fA-F]{4}|.)""").replace(raw) { m ->
        val c = m.groupValues[1]
        when {
            c.length == 5 -> c.drop(1).toInt(16).toChar().toString()
            c == "n" -> "\n"
            c == "t" -> "\t"
            else -> c
        }
    }
}
