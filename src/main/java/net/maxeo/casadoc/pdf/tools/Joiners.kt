package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString

/** Mette in un modulo solo i campi di più PDF, dopo quelli di [first] se c'è: due campi con lo stesso nome avrebbero lo stesso valore, quindi il secondo cambia nome. */
internal class FormJoiner(private val first: COSDictionary? = null) {
    private val fields = first?.array(COSName.FIELDS) ?: COSArray()
    private val names = fields.dictionaries().mapNotNullTo(HashSet()) { it.getString(COSName.T) }
    private val resources = first?.dictionary(COSName.DR) ?: COSDictionary()
    private val order = first?.array(key("CO")) ?: COSArray()
    private var draw = first?.getBoolean(COSName.NEED_APPEARANCES, false) ?: false

    // i caratteri del modulo che si sta aggiungendo che hanno dovuto cambiare nome
    private var renamed = emptyMap<String, String>()

    /** I campi [roots] del modulo [form]. */
    fun add(form: COSDictionary, roots: List<COSDictionary>, copy: (COSBase?) -> COSBase?) {
        renamed = share(form.dictionary(COSName.DR), copy)
        draw = draw || form.getBoolean(COSName.NEED_APPEARANCES, false)
        for (f in roots) {
            // quello che il campo prendeva dal suo modulo, nell'altro sarebbe diverso
            for (k in listOf(COSName.DA, COSName.Q)) if (!f.containsKey(k)) form.getItem(k)?.let { f.setItem(k, it) }
            f.getString(COSName.T)?.let { name ->
                val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name}_$it" }.first(names::add)
                if (free != name) f.setString(COSName.T, free)
            }
            copy(f)?.let(fields::add)
        }
        // l'ordine dei calcoli
        for (f in form.array(key("CO"))?.dictionaries().orEmpty()) copy(f)?.let(order::add)
    }

    /** L'aspetto [text] di un campo («/Helv 12 Tf 0 g») col nome nuovo del suo carattere. */
    fun appearance(text: String?): COSString? = text?.let { t -> COSString(FONT.replace(t) { "/${renamed[it.groupValues[1]] ?: it.groupValues[1]}" }) }

    fun result(): COSDictionary? = if (fields.size() == 0) null else (first ?: COSDictionary()).apply {
        setItem(COSName.FIELDS, fields)
        if (resources.size() > 0) setItem(COSName.DR, resources)
        if (order.size() > 0) setItem(key("CO"), order)
        if (draw) setBoolean(COSName.NEED_APPEARANCES, true)
    }

    private fun share(from: COSDictionary?, copy: (COSBase?) -> COSBase?): Map<String, String> {
        val changed = HashMap<String, String>()
        for (kind in from?.keySet().orEmpty()) {
            val own = from!!.dictionary(kind) ?: continue
            val all = resources.dictionary(kind) ?: COSDictionary().also { resources.setItem(kind, it) }
            for (name in own.keySet()) {
                if (!all.containsKey(name)) all.setItem(name, copy(own.getItem(name)))
                else if (kind == COSName.FONT && !alike(all.dictionary(name), own.dictionary(name))) {
                    val free = generateSequence(2) { it + 1 }.map { key("${name.name}_$it") }.first { !all.containsKey(it) }
                    all.setItem(free, copy(own.getItem(name)))
                    changed[name.name] = free.name
                }
            }
        }
        return changed
    }

    // due caratteri di quelli che ogni lettore ha già
    private fun alike(a: COSDictionary?, b: COSDictionary?) = a != null && b != null && listOf(a, b).none { it.containsKey(COSName.FONT_DESC) || it.dictionary(COSName.ENCODING) != null } &&
        a.getCOSName(COSName.BASE_FONT) == b.getCOSName(COSName.BASE_FONT) && a.getCOSName(COSName.ENCODING) == b.getCOSName(COSName.ENCODING)

    private companion object {
        val FONT = Regex("""/([^\s/\[\]()<>]+)""")
    }
}

/** I livelli («layer») di più PDF, dopo quelli di [first] se c'è: senza il loro elenco quelli nascosti si vedrebbero. */
internal class LayerJoiner(private val first: COSDictionary? = null) {
    private val groups = first?.array(COSName.OCGS) ?: COSArray()
    private val shown = first?.dictionary(COSName.D) ?: COSDictionary()

    fun add(from: COSDictionary, copy: (COSBase?) -> COSBase?) {
        val own = from.array(COSName.OCGS)?.dictionaries().orEmpty()
        val view = from.dictionary(COSName.D) ?: COSDictionary()
        val on = identitySet<COSDictionary>().apply { addAll(view.array(COSName.ON)?.dictionaries().orEmpty()) }
        val off = if (view.getCOSName(COSName.BASE_STATE) == COSName.OFF) own.filter { it !in on } else view.array(COSName.OFF)?.dictionaries().orEmpty()
        for (g in own) copy(g)?.let(groups::add)
        list(COSName.OFF).let { all -> off.forEach { g -> copy(g)?.let(all::add) } }
        // dove di partenza sono tutti nascosti, quelli che si vedono vanno detti
        if (shown.getCOSName(COSName.BASE_STATE) == COSName.OFF) list(COSName.ON).let { all -> own.filter { g -> off.none { it === g } }.forEach { g -> copy(g)?.let(all::add) } }
        for (k in LISTS) view.array(k)?.let { x -> list(k).let { all -> for (i in 0 until x.size()) copy(x.get(i))?.let(all::add) } }
    }

    private fun list(k: COSName) = shown.array(k) ?: COSArray().also { shown.setItem(k, it) }

    fun result(): COSDictionary? = if (groups.size() == 0) null else (first ?: COSDictionary()).apply {
        setItem(COSName.OCGS, groups)
        setItem(COSName.D, shown)
    }

    private companion object {
        val LISTS = listOf(COSName.ORDER, COSName.AS, key("RBGroups"), key("Locked"))
    }
}
