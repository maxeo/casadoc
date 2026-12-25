package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.edit.EditTarget
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import java.io.File
import java.util.zip.ZipFile

/** Un file che si corregge nelle prove: ogni volta che si scrive si controlla che il resto sia identico. */
class Edited(val file: File) : AutoCloseable {
    val work = OfficeWork.open(file, file.name)

    /** Salva, controlla che siano cambiate solo le parti [changed] e dà il file. */
    fun saved(vararg changed: String): File {
        val out = File.createTempFile("corretto", ".${file.extension}").apply { deleteOnExit() }
        work.build(out, checked = true)
        val (before, after) = entries(file) to entries(out)
        assertEquals("le stesse voci nello stesso ordine", before.keys.toList(), after.keys.toList())
        assertEquals(changed.toSet(), before.keys.filter { !before.getValue(it).contentEquals(after.getValue(it)) }.toSet())
        return out
    }

    fun text(part: String, file: File = saved(part)) = String(entries(file).getValue(part))

    override fun close() = work.close()

    companion object {
        val TARGET = EditTarget.Phone("/prova")

        fun entries(file: File): Map<String, ByteArray> = ZipFile(file).use { zip -> zip.entries().asSequence().associateTo(LinkedHashMap()) { it.name to zip.getInputStream(it).readBytes() } }

        /** Il file coi [changes] messi, o tolti se nulli. */
        fun with(file: File, vararg changes: Pair<String, String>): File = File.createTempFile("prova", ".${file.extension}").apply {
            deleteOnExit()
            java.util.zip.ZipOutputStream(outputStream()).use { zip ->
                for ((name, bytes) in entries(file) + changes.associate { it.first to it.second.toByteArray() }) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    zip.write(bytes)
                }
            }
        }

        fun refused(id: Int, block: () -> Unit) = try {
            block()
            fail("doveva rifiutare")
        } catch (e: NotEditable) {
            assertEquals(net.maxeo.casadoc.l10n.UiText(id), e.text)
        }

        fun same(a: File, b: File) {
            val (x, y) = entries(a) to entries(b)
            assertEquals(x.keys, y.keys)
            for (n in x.keys) assertArrayEquals(n, x[n], y[n])
        }
    }
}
