package net.maxeo.casadoc.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Un elenco chiuso di chi, nella cassaforte, scrive sul disco: chi ci aggiunge un file in chiaro deve passare di qui, e pensarci. */
class VaultSourcesTest {
    @Test fun onlyTheseWrite() {
        val writes = Regex("FileOutputStream\\(|\\.writeText\\(|\\.writeBytes\\(|\\.appendText\\(|\\.outputStream\\(|\\.copyTo\\(|\\.copyRecursively\\(|createTempFile|cacheDir|filesDir|RandomAccessFile\\(|openOutputStream|Files\\.(write|copy|newOutput)")
        val sources = File("src/main/java/net/maxeo/casadoc/vault").listFiles()!!.filter { it.extension == "kt" }
        assertTrue(sources.size >= 9)
        // VaultDisk scrive solo quello che gli danno già cifrato, o che non è segreto; VaultMoves mette in chiaro nella libreria quello che si tira fuori;
        // Vault sa solo dove sono le cartelle, e delle copie in chiaro si occupa ContentCopies, che le cancella chiudendo
        assertEquals(setOf("Vault.kt", "VaultDisk.kt", "VaultMoves.kt"), sources.filter { writes.containsMatchIn(it.readText()) }.map { it.name }.toSet())
        assertEquals(1, writes.findAll(File("src/main/java/net/maxeo/casadoc/vault/VaultMoves.kt").readText()).count())
        assertEquals(setOf("filesDir", "cacheDir"), writes.findAll(File("src/main/java/net/maxeo/casadoc/vault/Vault.kt").readText()).map { it.value }.toSet())
    }
}
