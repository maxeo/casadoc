package net.maxeo.casadoc.backup

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.VaultDisk
import net.maxeo.casadoc.vault.VaultPlace
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.VideoProjects
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Copie vere, fatte una volta per tutte: ogni CasaDoc futuro deve leggerle, e senza cassaforte scriverne ancora di uguali byte per byte. */
class BackupFormatTest {
    @get:Rule val temp = TemporaryFolder()

    private fun saved(name: String) = javaClass.getResourceAsStream("/backup/$name")!!.use { it.readBytes() }

    private fun library(root: File = temp.newFolder()) = Library(File(root, "library").also { it.mkdirs() }, vaults = VaultPlace(File(root, "vault"), VaultDisk({ root.usableSpace })))

    /** Con lo stesso prefisso a caso e la stessa ora di [data], la copia che si farebbe adesso. */
    private fun again(from: Library, data: ByteArray, password: String?): ByteArray {
        val created = library().planRestore(data.inputStream(), password, true).created!!
        val header = BackupHeader.read(data.inputStream())
        val key = password?.let { BackupKey.of(it, data.copyOfRange(11, 11 + BackupKey.NUMBERS)) }
        return ByteArrayOutputStream().also { from.writeSealed(it, header, key, created, BackupContents(true, extras()), "0.4.11") { _, _ -> } }.toByteArray()
    }

    /** Fatte da CasaDoc prima della cassaforte. */
    @Test fun versionOne() {
        for ((name, password) in listOf("v1" to null, "v1-password" to WORD)) {
            val data = saved("$name.casadocbackup")
            assertEquals(1, data[8].toInt())
            val from = library().also { fill(it.file()) }
            assertArrayEquals(name, data, again(from, data, password))
            val to = library()
            val plan = to.planRestore(data.inputStream(), password, true)
            to.restoreBackup(data.inputStream(), password, plan)
            assertEquals(listOf("Però è così"), to.list().map { to.file(it.id)!!.readText() })
            assertEquals("CasaDoc/Salute", to.folders().path(to.list().single().folder))
            assertEquals(1, to.trashed().size)
        }
    }

    /** La stessa, con dentro la cassaforte di `vault/v1.zip`. */
    @Test fun versionTwo() {
        val data = saved("v2.casadocbackup")
        assertEquals(2, data[8].toInt())
        val root = temp.newFolder()
        val to = library(root)
        to.restoreBackup(data.inputStream(), null, to.planRestore(data.inputStream(), null, true))
        assertEquals(1, to.list().size)
        val f = to.vaults!!.home()!!
        assertNull(f.keys().phone)
        assertArrayEquals(data, again(withVault(), data, null))
        f.open(RecoveryCode.parse(CODE)!!).use { v ->
            val x = v.store.items().single { it.trashed == null }
            assertEquals("Però è così", v.store.stream(x.id, "content/testo.md").use { String(it.readBytes()) })
            assertEquals(300_000, v.store.stream(x.id, "content/attachments/a.bin").use { it.readBytes() }.size)
            assertEquals(2, v.store.items().size)
        }
    }

    /** Con un progetto dell'editor video, che usa un filmato del telefono, un documento e una voce rimasta nell'app. */
    @Test fun versionThree() {
        val data = saved("v3.casadocbackup")
        assertEquals(3, data[8].toInt())
        assertArrayEquals(data, three())
        val root = temp.newFolder()
        val to = Library(File(root, "library").also { it.mkdirs() }, projects = ProjectPlace(root))
        val plan = to.planRestore(data.inputStream(), null, true)
        to.restoreBackup(data.inputStream(), null, plan)
        assertEquals(listOf("Però è così"), to.list().map { to.file(it.id)!!.readText() })
        val p = VideoProjects(File(root, "video-projects")).load("abc-1")!!
        assertEquals("Vacanze" to 1700000000000, p.name to p.changed)
        assertEquals(File("/storage/emulated/0/DCIM/mare.mp4"), p.clips[0].file)
        assertEquals("Però è così", p.clips[1].file.readText())
        assertEquals("una voce", p.sounds.single().file.readText())
        assertEquals(1, plan.projects.missing)
    }

    /** Scritta voce per voce, come l'avrebbe fatta un telefono. Il file delle prove l'ha scritto un altro programma, seguendo solo docs/backup-format.md. */
    private fun three(): ByteArray {
        val out = ByteArrayOutputStream()
        val chunks = ChunkOutput(out, BackupHeader.read(ByteArrayInputStream(HEADER.chunked(2).map { it.toInt(16).toByte() }.toByteArray())), null)
        RecordWriter(chunks).run {
            fun put(path: String, text: String) = text.toByteArray().let { file(path, it.size.toLong(), it.inputStream()) { } }
            json(Record.ABOUT, Json.parse("""{"app":"0.4.13","created":"$CREATED","trash":false}""") as JsonObject)
            item("documento-1", false)
            put("info.json", """{"changed":1700000000000,"digests":[],"edited":true,"touched":true}""")
            put("file/nota.txt", "Però è così")
            itemEnd()
            project("abc-1", BASE)
            put("project.json", """{"version":1,"id":"abc-1","name":"Vacanze","changed":1700000000000,"clips":[{"id":"1","file":"/storage/emulated/0/DCIM/mare.mp4","start":0,"end":2000000,"still":false},""" +
                """{"id":"2","file":"$BASE/library/documents/documento-1/file/nota.txt","start":0,"end":1000000,"still":false}],"sounds":[{"id":"3","file":"$BASE/shots/voice/Voce.m4a","at":0,"start":0,"end":1000000,"gain":0.0,"duck":false,"recorded":true}]}""")
            put("shots/voice/Voce.m4a", "una voce")
            itemEnd()
            json(Record.FOLDERS, Json.parse("""{"folders":[]}""") as JsonObject)
            json(Record.EXTRAS, extras())
            end()
        }
        chunks.finish()
        return out.toByteArray()
    }

    private fun withVault(): Library = library().also { lib ->
        fill(lib.file())
        ZipInputStream(javaClass.getResourceAsStream("/vault/v1.zip")!!).use { zip ->
            generateSequence(zip::getNextEntry).forEach { e -> File(lib.vaults!!.parent, e.name).apply { parentFile!!.mkdirs() }.writeBytes(zip.readBytes()) }
        }
    }

    private fun Library.file() = documents.parentFile!!

    /** Fa il file della versione 2: solo la prima volta, o per una versione nuova. `-Dbackup.make=percorso`. */
    @Test fun make() {
        val target = System.getProperty("backup.make")
        assumeTrue(target != null)
        File(target!!).outputStream().use { withVault().writeSealed(it, BackupHeader.create(null, 2), null, CREATED, BackupContents(true, extras()), "0.4.11") { _, _ -> } }
    }

    companion object {
        private const val CODE = "0024-H36H-2NCS-VRH6-DAQF-6DVV-QZN3"
        const val WORD = "gabbiano di prova"
        private const val BASE = "/data/user/0/net.maxeo.casadoc/files"
        private const val HEADER = "894344420d0a1a0a0300120000000000000000000000000000000000000000000000000063617361646f6300000000000000000000000000000000000e74731e"
        private const val CREATED = "2026-12-27T10:00:00+01:00"

        // le due della versione 1 le ha scritte il codice della 0.4.12 com'era prima della cassaforte, con questa stessa libreria
        fun extras() = Json.parse("""{"positions":{"a":12}}""") as JsonObject

        /** Una libreria sempre uguale: un documento, uno nel cestino, una cartella. */
        fun fill(root: File) {
            fun put(path: String, bytes: ByteArray) = File(root, path).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
            put("folders.json", """{"folders":[{"id":"salute-1","name":"Salute","parent":null}]}""".toByteArray())
            put("documents/documento-1/info.json", """{"changed":1700000000000,"digests":[],"edited":true,"touched":true,"folder":"salute-1"}""".toByteArray())
            put("documents/documento-1/file/nota.txt", "Però è così".toByteArray())
            put("trash/documento-2/info.json", """{"changed":1700000000000,"digests":[],"edited":true,"touched":true}""".toByteArray())
            put("trash/documento-2/deleted", "1798000000000".toByteArray())
            put("trash/documento-2/file/vecchio.bin", ByteArray(300_000) { (it * 31 + it / 256).toByte() })
        }
    }
}
