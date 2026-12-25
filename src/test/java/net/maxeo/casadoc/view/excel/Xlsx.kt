package net.maxeo.casadoc.view.excel

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Costruisce piccoli xlsx per le prove: un foglio è l'XML che sta dentro `<worksheet>`. */
class Xlsx {
    class Sheet(val name: String, val xml: String, val state: String? = null, val relations: List<Triple<String, String, String>> = emptyList())

    private val parts = LinkedHashMap<String, String>()
    private val sheets = ArrayList<Sheet>()
    private val strings = ArrayList<String>()
    var styles = "<cellXfs><xf/></cellXfs>"
    var date1904 = false

    /** Le [relations] sono tipo, indirizzo e modo (`External` o vuoto), con id `r1`, `r2`… */
    fun sheet(name: String, xml: String, state: String? = null, vararg relations: Triple<String, String, String>) = apply { sheets += Sheet(name, xml, state, relations.toList()) }

    fun part(name: String, xml: String) = apply { parts[name] = xml }

    fun strings(vararg items: String) = apply { strings += items }

    fun save(): File {
        parts["_rels/.rels"] = relationships(listOf(Triple("officeDocument", "xl/workbook.xml", "")))
        parts["xl/_rels/workbook.xml.rels"] = relationships(sheets.indices.map { Triple("worksheet", "worksheets/sheet$it.xml", "") } + Triple("styles", "styles.xml", "") + Triple("sharedStrings", "sharedStrings.xml", ""))
        parts["xl/workbook.xml"] = "<workbook $NS><workbookPr date1904=\"$date1904\"/><sheets>${sheets.mapIndexed { i, s -> "<sheet name=\"${s.name}\" sheetId=\"${i + 1}\"${s.state?.let { " state=\"$it\"" } ?: ""} r:id=\"r${i + 1}\"/>" }.joinToString("")}</sheets></workbook>"
        parts["xl/styles.xml"] = "<styleSheet $NS>$styles</styleSheet>"
        parts["xl/sharedStrings.xml"] = "<sst $NS>${strings.joinToString("") { "<si>$it</si>" }}</sst>"
        sheets.forEachIndexed { i, s ->
            parts["xl/worksheets/sheet$i.xml"] = "<worksheet $NS>${s.xml}</worksheet>"
            if (s.relations.isNotEmpty()) parts["xl/worksheets/_rels/sheet$i.xml.rels"] = relationships(s.relations)
        }
        return File.createTempFile("prova", ".xlsx").apply {
            deleteOnExit()
            ZipOutputStream(outputStream()).use { zip ->
                for ((name, xml) in parts) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.toByteArray())
                }
            }
        }
    }

    private fun relationships(all: List<Triple<String, String, String>>) = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">${
        all.mapIndexed { i, (type, target, mode) -> "<Relationship Id=\"r${i + 1}\" Type=\"$TYPES/$type\" Target=\"$target\"${if (mode.isEmpty()) "" else " TargetMode=\"$mode\""}/>" }.joinToString("")
    }</Relationships>"

    companion object {
        private const val TYPES = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        const val NS = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$TYPES\""

        fun rows(rows: Int, columns: Int) = "<sheetData>${(1..rows).joinToString("") { r -> "<row r=\"$r\">${(1..columns).joinToString("") { "<c r=\"${'A' + it - 1}$r\"><v>${r * it}</v></c>" }}</row>" }}</sheetData>"
    }
}
