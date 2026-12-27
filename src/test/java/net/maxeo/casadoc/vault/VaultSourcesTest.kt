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
        // VaultDisk scrive solo quello che gli danno già cifrato, o che non è segreto; VaultMoves mette in chiaro nella libreria quello che si tira fuori
        assertEquals(setOf("Vault.kt", "VaultDisk.kt", "VaultMoves.kt"), sources.filter { writes.containsMatchIn(it.readText()) }.map { it.name }.toSet())
        // Vault dice solo dove stanno le copie di ContentCopies
        assertEquals(setOf("cacheDir"), writes.findAll(File("src/main/java/net/maxeo/casadoc/vault/Vault.kt").readText()).map { it.value }.toSet())
        assertEquals(1, writes.findAll(File("src/main/java/net/maxeo/casadoc/vault/VaultMoves.kt").readText()).count())
    }

    /** Fuori dal motore, chi la mostra e la usa: in chiaro si scrive solo dentro ContentCopies, che toglie le copie quando si chiude. */
    @Test fun screensDoNotWrite() {
        val writes = Regex("FileOutputStream\\(|\\.writeText\\(|\\.writeBytes\\(|\\.appendText\\(|\\.outputStream\\(|createTempFile|filesDir|externalCacheDir|getSharedPreferences|rememberSaveable|openOutputStream|Files\\.(write|copy|newOutput)|saveTo\\(|Log\\.|EXTRA_TITLE|EXTRA_SUBJECT")
        val root = File("src/main/java/net/maxeo/casadoc")
        val sources = root.listFiles()!!.filter { it.name.startsWith("Vault") } + File(root, "ui/vault").listFiles()!!
        assertTrue(sources.size >= 8)
        val found = sources.flatMap { f -> writes.findAll(f.readText()).map { f.name to it.value } }
        // il casadoc intero da condividere: i suoi pezzi nascono nella cartella della copia, e se ne vanno con lei
        // e le date del codice, senza il codice, stanno nelle preferenze
        assertEquals(setOf("VaultTransfers.kt" to ".outputStream(", "VaultFlow.kt" to "getSharedPreferences"), found.toSet())
        assertEquals(2, found.size)
        val transfers = File(root, "VaultTransfers.kt").readText()
        assertTrue(transfers.indexOf("vault.copies.make(") in 1 until transfers.indexOf(".outputStream("))
    }

    /** Un file della cassaforte si apre coi visori suoi: dagli altri un progetto video si potrebbe importare, coi suoi file in chiaro nel telefono. */
    @Test fun nothingGoesToTheOtherViewers() {
        val root = File("src/main/java/net/maxeo/casadoc")
        val sources = root.listFiles()!!.filter { it.name.startsWith("Vault") } + File(root, "ui/vault").listFiles()!!
        val others = Regex("model\\.(openFile|openInner|openPicked|view)\\(|projectImporting|videoEditor")
        assertEquals(emptyList<String>(), sources.filter { others.containsMatchIn(it.readText()) }.map { it.name })
    }

    /** `TextPage` toglie il correttore cercando queste parole nell'editor costruito: se cambiano, in cassaforte tornerebbe. */
    @Test fun editorCanDropTheSpellChecker() = assertTrue("spellcheck:\"true\"" in File("src/main/assets/editor/editor.js").readText())
}
