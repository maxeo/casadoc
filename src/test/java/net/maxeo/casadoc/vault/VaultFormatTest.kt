package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.LibraryFolder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Una cassaforte vera della versione 1, chiusa una volta per tutte in `vault/v1.zip`: ogni CasaDoc futuro deve aprirla. */
class VaultFormatTest {
    @get:Rule val temp = TemporaryFolder()
    private val phoneKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val big = ByteArray(300_000) { (it * 31 + it / 256).toByte() }

    @Test fun versionOne() {
        val root = temp.newFolder()
        ZipInputStream(javaClass.getResourceAsStream("/vault/v1.zip")!!).use { zip ->
            generateSequence(zip::getNextEntry).forEach { e -> File(root, e.name).apply { parentFile!!.mkdirs() }.writeBytes(zip.readBytes()) }
        }
        val f = VaultFolder.all(root, VaultDisk({ root.usableSpace })).single()
        File(f.root, "incoming").mkdirs()
        val keys = f.keys()
        assertEquals(VaultLevel.MAXIMUM, keys.level)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, phoneKey, GCMParameterSpec(128, keys.phone!!.nonce)) }
        f.open(f.unwrap(keys, cipher), PASSWORD).use(::look)
        f.open(RecoveryCode.parse(CODE)!!).use(::look)
    }

    private fun look(v: OpenVault) {
        assertEquals(listOf("Salute" to null), v.store.folders().all.map { it.name to it.parent })
        val (gone, there) = v.store.items().partition { it.trashed != null }
        assertEquals(1_798_000_000_000L, gone.single().trashed)
        val x = there.single()
        assertEquals("12", x.extra["page"].text)
        // nata prima di queste scelte: vale quello che faceva allora
        assertTrue(VaultCover.all(v.store, VaultLevel.MAXIMUM) && !VaultCover.all(v.store, VaultLevel.RECOMMENDED) && !VaultCover.of(x))
        assertEquals(listOf("content/testo.md", "content/attachments/a.bin"), x.entries.map { it.path })
        assertEquals("Però è così", v.store.stream(x.id, "content/testo.md").use { String(it.readBytes()) })
        assertArrayEquals(big, v.store.stream(x.id, "content/attachments/a.bin").use { it.readBytes() })
        assertEquals(1_700_000_000_000L, x["content/testo.md"]!!.modified)
        assertTrue(v.store.report.damaged.isEmpty() && !v.store.report.foldersLost)
    }

    /** Fa il file: solo la prima volta, o per una versione nuova. `-Dvault.make=percorso`. */
    @Test fun make() {
        val target = System.getProperty("vault.make")
        assumeTrue(target != null)
        val root = temp.newFolder()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, phoneKey) }
        VaultFolder.create(root, VaultDisk({ root.usableSpace }), PhoneSeal("casadoc_vault_prova", cipher, VaultLevel.MAXIMUM, PASSWORD), RecoveryCode.parse(CODE)).use { v ->
            v.store.writeFolders(FolderTree(listOf(LibraryFolder("f1", "Salute", null))))
            v.store.add(listOf(SealedSource("content/testo.md", "Però è così".toByteArray(), 1_700_000_000_000), SealedSource("content/attachments/a.bin", big, 1_700_000_000_000)), JsonObject("page" to JsonText("12")))
            v.store.add(listOf(SealedSource("file/vecchio.txt", "vecchio".toByteArray(), 0))).let { v.store.trash(it.id, 1_798_000_000_000) }
        }
        ZipOutputStream(File(target!!).outputStream()).use { zip ->
            for (f in root.walkTopDown()) if (f.isFile) {
                zip.putNextEntry(ZipEntry(f.relativeTo(root).invariantSeparatorsPath).apply { time = 0 })
                zip.write(f.readBytes())
                zip.closeEntry()
            }
        }
    }

    private companion object {
        const val CODE = "0024-H36H-2NCS-VRH6-DAQF-6DVV-QZN3"
        const val PASSWORD = "così com'è"
    }
}
