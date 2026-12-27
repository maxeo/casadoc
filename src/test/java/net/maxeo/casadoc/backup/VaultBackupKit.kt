package net.maxeo.casadoc.backup

import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.vault.Breaker
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.SealedItem
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultKit
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Random

/** Cassaforti e copie inventate per le prove. */
abstract class VaultBackupKit {
    @get:Rule val temp = TemporaryFolder()
    protected var count = 0
    protected val big = ByteArray(700_000).also { Random(5).nextBytes(it) }
    protected val code = RecoveryCode.create()

    protected fun kit(phone: net.maxeo.casadoc.vault.FakePhone = net.maxeo.casadoc.vault.FakePhone(), breaker: Breaker = Breaker()) = VaultKit(temp.newFolder("k${count++}"), phone, breaker)

    protected fun OpenVault.put(name: String, content: ByteArray = name.toByteArray(), folder: String? = null): SealedItem =
        store.add(listOf(SealedSource(Library.INFO, """{"changed":1,"folder":${folder?.let { "\"$it\"" }}}""".toByteArray(), 1, near = true), SealedSource("file/$name", content, 1_700_000_000_000)))

    /** Tre documenti, uno grande, uno nel cestino e una cartella. */
    protected fun VaultKit.fill(code: RecoveryCode? = this@VaultBackupKit.code): VaultFolder {
        library.createFile("in chiaro".byteInputStream(), "Chiaro.txt", null)
        return create(code = code).use { v ->
            v.store.writeFolders(FolderTree(listOf(LibraryFolder("salute", "Salute $WORD", null))))
            v.put("a.txt", "testo $WORD".toByteArray(), "salute")
            v.put("$WORD.bin", big)
            v.store.trash(v.put("buttato.txt").id, System.currentTimeMillis())
            v.folder
        }
    }

    protected fun VaultKit.copy(password: String? = null, step: (Int, String) -> Unit = { _, _ -> }): ByteArray =
        ByteArrayOutputStream().also { library.writeBackup(it, password, BackupContents(true), "prova", step) }.toByteArray()

    protected fun VaultKit.bring(data: ByteArray, password: String? = null, step: () -> Unit = {}): RestorePlan =
        library.planRestore(data.inputStream(), password, true).also { library.restoreBackup(data.inputStream(), password, it, step) }

    /** Che cosa c'è in una cassaforte aperta: cartella, nome, contenuto, cestino. */
    protected fun OpenVault.view(): List<String> = store.items().map { x ->
        val e = x.entries.single { it.path.startsWith("file/") }
        val folder = Regex("\"folder\":\\s*\"([^\"]+)\"").find(store.stream(x.id, Library.INFO).use { String(it.readBytes()) })?.groupValues?.get(1)
        "${store.folders().path(folder)}/${e.path.substringAfter('/')}|${store.stream(x.id, e.path).use { it.readBytes() }.contentHashCode()}|${x.trashed != null}"
    }.sorted()

    protected fun OpenVault.names() = store.items().map { x -> x.entries.single { it.path.startsWith("file/") }.path.substringAfter('/') }.sorted()

    protected fun assertFine(v: OpenVault, case: String = "") = v.store.report.run { assertTrue(case, damaged.isEmpty() && older.isEmpty() && missing.isEmpty() && !foldersLost) }

    protected fun problem(block: () -> Unit) = assertThrows(BackupException::class.java) { block() }.problem

    protected fun VaultKit.withoutVault() = also { vaults.listFiles()!!.forEach { f -> f.deleteRecursively() } }

    protected companion object {
        const val WORD = "zafferanoSegreto"
    }
}
