package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode
import java.util.Collections
import java.util.IdentityHashMap

internal fun key(name: String): COSName = COSName.getPDFName(name)
internal fun COSDictionary.dictionary(name: COSName) = getDictionaryObject(name) as? COSDictionary
internal fun COSDictionary.array(name: COSName) = getDictionaryObject(name) as? COSArray
internal fun COSArray.dictionaries() = (0 until size()).mapNotNull { getObject(it) as? COSDictionary }
internal fun <T> identitySet(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

/**
 * Porta delle pagine da un PDF in [target], con quello che serve loro: caratteri e immagini (una volta sola), collegamenti, segnalibri,
 * campi dei moduli, livelli. Copia tutto, così il PDF di partenza si può chiudere. Quello che punta a una pagina non portata si toglie:
 * se no se ne tirerebbe dietro il contenuto. Non passa la struttura per i lettori di schermo («tag»).
 */
internal class PageCopier(private val target: PDDocument) {
    // [target] può avere già pagine sue: moduli, livelli e allegati si aggiungono ai suoi
    private val home = target.documentCatalog.cosObject
    private val forms = FormJoiner(home.dictionary(COSName.ACRO_FORM))
    private val layers = LayerJoiner(home.dictionary(COSName.OCPROPERTIES))
    private val files = leaves(home.dictionary(COSName.NAMES)?.dictionary(COSName.EMBEDDED_FILES)).toSortedMap()
    private val own = files.size

    /** Le [pages] (da 0) di [source], in quell'ordine, in fondo a [target]; dà le pagine nuove. */
    fun add(source: PDDocument, pages: List<Int>, track: Track): List<PDPage> = Transfer(source, pages, track).run()

    /** Da chiamare una volta, dopo l'ultima [add]. */
    fun finish() {
        forms.result()?.let { home.setItem(COSName.ACRO_FORM, it) }
        layers.result()?.let { home.setItem(COSName.OCPROPERTIES, it) }
        if (files.size == own) return
        val names = COSArray()
        for ((name, file) in files) {
            names.add(COSString(name))
            names.add(file)
        }
        val all = home.dictionary(COSName.NAMES) ?: COSDictionary().also { home.setItem(COSName.NAMES, it) }
        all.setItem(COSName.EMBEDDED_FILES, COSDictionary().apply { setItem(COSName.NAMES, names) })
    }

    private inner class Transfer(private val source: PDDocument, private val chosen: List<Int>, private val track: Track) {
        private val catalog = source.documentCatalog.cosObject
        private val pages = source.pages.toList()
        private val whole = chosen.toSet().size == pages.size

        // l'originale e la sua copia; null: non si porta
        private val made = IdentityHashMap<COSBase, COSBase?>()
        private val references = IdentityHashMap<COSBase, COSObject>()
        private val waiting = ArrayDeque<Pair<COSBase, COSBase>>()
        private val fieldKids = IdentityHashMap<COSDictionary, List<COSDictionary>>()
        private val named by lazy(::destinations)
        private val added = ArrayList<PDPage>()

        fun run(): List<PDPage> {
            for (p in pages) made[p.cosObject] = null
            for (i in chosen) made[pages[i].cosObject] = COSDictionary()
            val notes = chosen.map { i -> pages[i].cosObject.array(COSName.ANNOTS)?.dictionaries().orEmpty().filter(::goesSomewhere) }
            val form = catalog.dictionary(COSName.ACRO_FORM)
            val fields = form?.array(COSName.FIELDS)?.dictionaries().orEmpty()
            val widgets = identitySet<COSDictionary>().apply { notes.forEach(::addAll) }
            val seen = identitySet<COSDictionary>()
            val kept = fields.filter { keep(it, widgets, seen) }
            if (form != null && kept.isNotEmpty()) forms.add(form, kept, ::copy)
            chosen.forEachIndexed { n, i ->
                track.at(n * 0.5 / chosen.size)
                page(pages[i], notes[n])
                drain()
            }
            catalog.dictionary(COSName.OCPROPERTIES)?.let { layers.add(it, ::copy) }
            source.documentCatalog.documentOutline?.let { from ->
                val to = target.documentCatalog.documentOutline ?: PDDocumentOutline().also { target.documentCatalog.documentOutline = it }
                bookmarks(from, to, identitySet(), 0)
            }
            if (whole) leaves(catalog.dictionary(COSName.NAMES)?.dictionary(COSName.EMBEDDED_FILES)).forEach { (name, file) ->
                val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in files }
                copy(file)?.let { files[free] = it }
            }
            drain()
            if (source.version > target.version) target.version = source.version
            return added
        }

        private fun page(from: PDPage, notes: List<COSDictionary>) {
            val old = from.cosObject
            val new = made[old] as COSDictionary
            // la stessa pagina messa due volte nel PDF di partenza
            if (new.size() > 0) return put(COSDictionary(new))
            for ((k, v) in old.entrySet()) if (k !in LEFT) copy(v)?.let { new.setItem(k, it) }
            // quello che la pagina prende dal gruppo in cui sta
            new.setItem(COSName.TYPE, COSName.PAGE)
            new.setItem(COSName.MEDIA_BOX, from.mediaBox)
            new.setItem(COSName.CROP_BOX, from.cropBox)
            new.setInt(COSName.ROTATE, from.rotation)
            if (!old.containsKey(COSName.RESOURCES)) inherited(old, COSName.RESOURCES)?.let { new.setItem(COSName.RESOURCES, copy(it)) }
            if (!whole) usedOnly(from)?.let { new.setItem(COSName.RESOURCES, it) }
            if (notes.isNotEmpty()) new.setItem(COSName.ANNOTS, COSArray().apply { notes.forEach { n -> copy(n)?.let(::add) } })
            put(new)
        }

        private fun put(page: COSDictionary) {
            added += PDPage(page).also(target::addPage)
        }

        private fun inherited(page: COSDictionary, name: COSName): COSBase? =
            generateSequence(page.dictionary(COSName.PARENT)) { it.dictionary(COSName.PARENT) }.take(MAX_DEPTH).firstNotNullOfOrNull { it.getItem(name) }

        // certi programmi danno a ogni pagina le immagini di tutte: dividendo, ogni pezzo peserebbe come il PDF intero
        private fun usedOnly(page: PDPage): COSDictionary? {
            val resources = page.resources?.cosObject ?: return null
            val objects = resources.dictionary(COSName.XOBJECT) ?: return null
            if (objects.size() < 2) return null
            val used = try {
                Drawings.names(page)
            } catch (e: java.io.IOException) {
                return null
            }
            // un disegno senza risorse sue usa quelle della pagina
            if (used.any { n -> objects.dictionary(n)?.let { it.getCOSName(COSName.SUBTYPE) == COSName.FORM && !it.containsKey(COSName.RESOURCES) } == true }) return null
            if (objects.keySet().all { it in used }) return null
            return COSDictionary().apply {
                for ((k, v) in resources.entrySet()) if (k != COSName.XOBJECT) copy(v)?.let { setItem(k, it) }
                setItem(COSName.XOBJECT, COSDictionary().apply { for (n in used) copy(objects.getItem(n))?.let { setItem(n, it) } })
            }
        }

        // ------------------------------------------------------------ copia

        private fun copy(b: COSBase?): COSBase? {
            val x = (if (b is COSObject) b.`object` else b) ?: return null
            if (x is COSString) return COSString(x.bytes)
            if (x !is COSDictionary && x !is COSArray) return x
            if (!made.containsKey(x)) {
                // una pagina che non è fra quelle del PDF (tolta, ma ancora indicata da qualcosa) resta fuori
                val type = (x as? COSDictionary)?.getDictionaryObject(COSName.TYPE)
                made[x] = if (type == COSName.PAGE || type == COSName.PAGES) null else when (x) {
                    is COSStream -> target.document.createCOSStream()
                    is COSDictionary -> COSDictionary()
                    else -> COSArray()
                }.also { waiting += x to it }
            }
            val new = made[x] ?: return null
            // quello che era condiviso lo resta
            return if (b is COSObject && !isPage(x)) references.getOrPut(new) { COSObject(new) } else new
        }

        private fun isPage(x: COSBase) = x is COSDictionary && x.getDictionaryObject(COSName.TYPE) == COSName.PAGE

        // a turno e non uno dentro l'altro: una catena lunga finirebbe lo stack
        private fun drain() {
            while (waiting.isNotEmpty()) {
                val (from, to) = waiting.removeLast()
                if (from is COSArray) {
                    for (x in from) (to as COSArray).add(copy(x) ?: COSNull.NULL)
                    continue
                }
                from as COSDictionary
                to as COSDictionary
                if (from is COSStream) {
                    track.check()
                    from.createRawInputStream().use { input -> (to as COSStream).createRawOutputStream().use { input.copyTo(it, 64 * 1024) } }
                }
                for ((k, v) in from.entrySet()) {
                    if (k in UNTAGGED || from is COSStream && k == COSName.LENGTH) continue
                    val new = when {
                        k == COSName.KIDS && from in fieldKids -> COSArray().apply { fieldKids.getValue(from).forEach { f -> copy(f)?.let(::add) } }
                        k == COSName.DEST || k == COSName.D && from.getCOSName(COSName.S) == GO_TO -> copy(explicit(from.getDictionaryObject(k)))
                        k == COSName.DA -> forms.appearance(from.getString(k))
                        else -> copy(v)
                    }
                    if (new != null) to.setItem(k, new)
                }
            }
        }

        // ------------------------------------------------------------ campi dei moduli

        private fun keep(field: COSDictionary, widgets: Set<COSDictionary>, seen: MutableSet<COSDictionary>, depth: Int = 0): Boolean {
            if (depth > MAX_DEPTH || !seen.add(field)) return false
            val kids = field.array(COSName.KIDS)?.dictionaries().orEmpty()
            if (kids.isEmpty()) return (whole || field in widgets).also { if (!it) made[field] = null }
            val left = kids.filter { keep(it, widgets, seen, depth + 1) }
            fieldKids[field] = left
            if (left.isEmpty()) made[field] = null
            return left.isNotEmpty()
        }

        // ------------------------------------------------------------ destinazioni

        // i nomi delle destinazioni valgono nel loro PDF, e in quello nuovo potrebbero voler dire altro: si scrive la pagina
        private fun explicit(x: COSBase?): COSArray? {
            val found = when (x) {
                is COSArray -> x
                is COSName -> named[x.name]
                is COSString -> named[x.string]
                else -> null
            } ?: return null
            if (found.size() == 0) return null
            val page = when (val first = found.getObject(0)) {
                is COSInteger -> pages.getOrNull(first.intValue())?.cosObject
                else -> first as? COSDictionary
            } ?: return null
            if (made[page] == null) return null
            return COSArray().apply {
                add(page)
                for (i in 1 until found.size()) add(found.getObject(i) ?: COSNull.NULL)
            }
        }

        private fun destinations(): Map<String, COSArray> {
            val all = LinkedHashMap<String, COSBase?>()
            catalog.dictionary(COSName.DESTS)?.let { d -> for (k in d.keySet()) all[k.name] = d.getDictionaryObject(k) }
            all += leaves(catalog.dictionary(COSName.NAMES)?.dictionary(COSName.DESTS))
            return all.mapNotNull { (k, v) -> ((v as? COSDictionary)?.array(COSName.D) ?: v as? COSArray)?.let { k to it } }.toMap()
        }

        /** Dove porta un collegamento o un segnalibro dentro il PDF: la destinazione scritta o quella della sua azione. */
        private fun inside(x: COSDictionary): COSBase? =
            x.getDictionaryObject(COSName.DEST) ?: x.dictionary(COSName.A)?.takeIf { it.getCOSName(COSName.S) == GO_TO }?.getDictionaryObject(COSName.D)

        private fun goesSomewhere(note: COSDictionary) = note.getCOSName(COSName.SUBTYPE) != LINK || inside(note).let { it == null || explicit(it) != null }

        private fun bookmarks(from: PDOutlineNode, to: PDOutlineNode, seen: MutableSet<COSDictionary>, depth: Int) {
            if (depth > MAX_DEPTH) return
            var at = from.firstChild
            while (at != null && seen.add(at.cosObject)) {
                val old = at.cosObject
                val goal = inside(old)
                val dest = explicit(goal)
                val new = PDOutlineItem()
                bookmarks(at, new, seen, depth + 1)
                if (dest != null || new.hasChildren() || goal == null && whole) {
                    new.title = at.title.orEmpty()
                    for (k in listOf(COSName.C, COSName.F)) copy(old.getItem(k))?.let { new.cosObject.setItem(k, it) }
                    if (dest != null) new.cosObject.setItem(COSName.DEST, copy(dest))
                    else if (goal == null) copy(old.getItem(COSName.A))?.let { new.cosObject.setItem(COSName.A, it) }
                    to.addLast(new)
                }
                at = at.nextSibling
            }
        }
    }

    // le coppie di un albero di nomi
    private fun leaves(root: COSDictionary?): Map<String, COSBase> {
        val all = LinkedHashMap<String, COSBase>()
        val seen = identitySet<COSDictionary>()
        val left = ArrayDeque(listOfNotNull(root))
        while (left.isNotEmpty()) {
            val node = left.removeFirst()
            if (!seen.add(node)) continue
            node.array(COSName.NAMES)?.let { n -> for (i in 0 until n.size() - 1 step 2) (n.getObject(i) as? COSString)?.let { k -> n.getObject(i + 1)?.let { all[k.string] = it } } }
            left += node.array(COSName.KIDS)?.dictionaries().orEmpty()
        }
        return all
    }

    private companion object {
        const val MAX_DEPTH = 50
        val GO_TO = key("GoTo")
        val LINK = key("Link")

        /** I legami con la struttura del documento, che non si porta. */
        val UNTAGGED = setOf(key("StructParent"), COSName.STRUCT_PARENTS)
        val LEFT = UNTAGGED + setOf(COSName.PARENT, COSName.ANNOTS, COSName.B)
    }
}
