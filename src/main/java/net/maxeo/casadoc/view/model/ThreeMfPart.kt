package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Xml
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Un file .model di un pacchetto 3MF: gli oggetti per numero e dove stanno sul piatto. Si legge man mano, è quasi tutto numeri. */
internal class ThreeMfPart {
    /** Un oggetto messo in un posto; [path] è il file dove sta, se è un altro. */
    class Placed(val id: Int, val path: String?, val transform: DoubleArray, val printable: Boolean = true)

    class Mesh {
        val points = Points()
        var triangles = IntArray(3 * 1024)
        var count = 0

        /** Un colore per triangolo, se qualcuno è diverso da quello dell'oggetto. */
        var colors: IntArray? = null

        fun add(a: Int, b: Int, c: Int, color: Int) {
            if (3 * count + 3 > triangles.size) {
                triangles = triangles.copyOf(triangles.size * 2)
                colors = colors?.copyOf(triangles.size / 3)
            }
            if (color != 0 && colors == null) colors = IntArray(triangles.size / 3)
            triangles[3 * count] = a
            triangles[3 * count + 1] = b
            triangles[3 * count + 2] = c
            colors?.set(count, color)
            count++
        }
    }

    class Item(val name: String) {
        var mesh: Mesh? = null
        var color = 0
        val components = ArrayList<Placed>()

        /** Quante volte è già stato disegnato. */
        var count = 0
    }

    var unit = 1.0
    val objects = LinkedHashMap<Int, Item>()
    val items = ArrayList<Placed>()
    val metadata = LinkedHashMap<String, String>()

    private inner class Reader(private val paints: SlicerColors) : DefaultHandler() {
        private var item: Item? = null
        private var mesh: Mesh? = null
        private var property = -1
        private var index = 0
        private val palettes = HashMap<Int, ArrayList<Int>>()
        private var palette: ArrayList<Int>? = null
        private var named: String? = null
        private val text = StringBuilder()

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            when (localName) {
                "vertex" -> mesh?.points?.add(a.real("x"), a.real("y"), a.real("z"))
                "triangle" -> mesh?.add(a.int("v1"), a.int("v2"), a.int("v3"), color(a))
                "model" -> unit = when (a.getValue("unit")) {
                    "micron" -> 0.001
                    "centimeter" -> 10.0
                    "inch" -> 25.4
                    "foot" -> 304.8
                    "meter" -> 1000.0
                    else -> 1.0
                }
                "object" -> {
                    property = a.int("pid")
                    index = maxOf(0, a.int("pindex"))
                    item = Item(a.getValue("name").orEmpty().take(80)).also {
                        it.color = pick(property, index)
                        // i pezzi di supporto e quelli che nel programma sono solo modificatori non si stampano
                        if (a.getValue("type") != "other" || objects.isEmpty()) objects[a.int("id")] = it
                    }
                }
                "mesh" -> mesh = Mesh().also { item?.mesh = it }
                "component" -> item?.components?.add(placed(a))
                "item" -> items += placed(a)
                "basematerials", "colorgroup" -> palette = ArrayList<Int>().also { palettes[a.int("id")] = it }
                "base" -> palette?.add(Rgba.parse(a.getValue("displaycolor").orEmpty()))
                "color" -> palette?.add(Rgba.parse(a.getValue("color").orEmpty()))
                "metadata" -> {
                    named = a.getValue("name")
                    text.clear()
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (named != null && text.length < 200) text.append(ch, start, minOf(length, 200))
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (localName) {
                "metadata" -> {
                    named?.let { if (text.isNotBlank()) metadata.putIfAbsent(it.substringAfter(':'), text.toString().trim()) }
                    named = null
                }
                "mesh" -> mesh = null
                "object" -> item = null
                "basematerials", "colorgroup" -> palette = null
            }
        }

        private fun placed(a: Attributes) = Placed(a.int("objectid"), local(a, "path")?.removePrefix("/"), transform(a.getValue("transform")), a.getValue("printable") != "0")

        private fun color(a: Attributes): Int {
            val own = a.getValue("p1")
            if (own != null) return pick(a.getValue("pid")?.toIntOrNull() ?: property, own.toIntOrNull() ?: -1)
            // la pittura di Bambu, Orca e Prusa: per ogni triangolo quale filamento
            val paint = a.getValue("paint_color") ?: local(a, "mmu_segmentation") ?: return 0
            return paints.painted(paint)
        }

        private fun pick(group: Int, i: Int) = palettes[group]?.getOrNull(i) ?: 0
    }

    companion object {
        fun read(pack: OfficePackage, name: String, paints: SlicerColors) = ThreeMfPart().also { p -> pack.open(name)?.use { Xml.read(it, p.Reader(paints)) } }

        private fun Attributes.int(name: String) = getValue(name)?.trim()?.toIntOrNull() ?: -1

        private fun Attributes.real(name: String) = getValue(name)?.trim()?.toDoubleOrNull() ?: Double.NaN

        private fun local(a: Attributes, name: String) = (0 until a.length).firstOrNull { a.getLocalName(it) == name || a.getQName(it).substringAfter(':') == name }?.let(a::getValue)

        private fun transform(s: String?): DoubleArray {
            val n = s?.trim()?.split(' ')?.filter { it.isNotEmpty() }?.map { it.toDoubleOrNull() ?: return ThreeMfReader.IDENTITY }
            return if (n?.size == 12) n.toDoubleArray() else ThreeMfReader.IDENTITY
        }
    }
}

/** Quello che i programmi di stampa scrivono fuori dal modello: i colori dei filamenti e quale usa ogni oggetto. */
internal class SlicerColors {
    var colors: List<Int> = emptyList()
    val extruders = HashMap<Int, Int>()
    val names = HashMap<Int, String>()

    /** Il colore del filamento numero [n], contando da uno; 0 se non si sa. */
    fun filament(n: Int): Int = colors.getOrNull(n - 1) ?: 0

    /**
     * Il colore di un triangolo dipinto. Le cifre si leggono dal fondo: due bit dicono in quanti è diviso, due il filamento
     * (3 vuol dire «più la cifra dopo»). Se è diviso vale il primo pezzo.
     */
    fun painted(code: String): Int {
        var at = code.length - 1
        while (at >= 0) {
            val n = Character.digit(code[at--], 16)
            if (n < 0) return 0
            if (n and 3 != 0) continue
            val state = if (n shr 2 == 3) 3 + maxOf(0, Character.digit(code.getOrElse(at) { '0' }, 16)) else n shr 2
            return filament(state)
        }
        return 0
    }

    companion object {
        fun read(pack: OfficePackage) = SlicerColors().apply {
            colors = bambu(pack) ?: prusa(pack) ?: emptyList()
            for (o in (pack.xml("Metadata/model_settings.config") ?: pack.xml("Metadata/Slic3r_PE_model.config"))?.children("object").orEmpty()) for (n in listOf(o) + o.children("part")) {
                val id = n["id"]?.toIntOrNull() ?: continue
                for (m in n.children("metadata")) when (m["key"]) {
                    "name" -> names[id] = m["value"].orEmpty().take(80)
                    "extruder" -> m["value"]?.toIntOrNull()?.takeIf { it > 0 }?.let { extruders[id] = it }
                }
            }
        }

        private fun bambu(pack: OfficePackage): List<Int>? {
            val text = pack.bytes("Metadata/project_settings.config")?.toString(Charsets.UTF_8) ?: return null
            val settings = try {
                Json.parse(text) as? JsonObject
            } catch (_: JsonException) {
                null
            }
            return (settings?.get("filament_colour") as? JsonArray)?.items?.map { Rgba.parse(it.text.orEmpty()) }
        }

        private fun prusa(pack: OfficePackage): List<Int>? {
            val lines = pack.bytes("Metadata/Slic3r_PE.config")?.toString(Charsets.UTF_8)?.lines() ?: return null
            fun value(key: String) = lines.firstOrNull { it.startsWith("; $key = ") }?.substringAfter("= ")?.split(';')?.map { Rgba.parse(it.trim().trim('"')) }
            val filaments = value("filament_colour").orEmpty()
            return value("extruder_colour")?.mapIndexed { i, c -> if (c != 0) c else filaments.getOrNull(i) ?: 0 } ?: filaments
        }
    }
}
