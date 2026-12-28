package net.maxeo.casadoc.smoke

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.ui.sizeText
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Doppioni» con la conferma del cestino spenta: si chiede lo stesso, ma solo se di un file non resterebbe nessuna copia. */
@RunWith(AndroidJUnit4::class)
class DuplicatesTest : SmokeBase() {
    private val confirm = app.settings.confirmTrash
    private lateinit var all: List<File>

    @Before fun copies() {
        all = listOf("", " (2)", " (3)").mapIndexed { i, more -> download(tag, more).also { it.setLastModified(1_000_000_000_000 + i * 60_000) } }
        confirming(false)
    }

    @After fun restore() {
        confirming(confirm)
        @Suppress("DEPRECATION") val trash = Trash(Environment.getExternalStorageDirectory())
        trash.list().filter { it.origin.name.startsWith(tag) }.forEach(trash::delete)
    }

    private fun confirming(on: Boolean) = screen.instrumentation.runOnMainSync { app.settings.confirmTrash(on) }

    private fun choose(vararg files: File) {
        screen.reach(files.first().name)
        screen.press(files.first().name, long = true)
        for (f in files.drop(1)) screen.press(f.name)
        screen.press(R.string.common_delete)
    }

    private fun duplicates() {
        screen.launch()
        go(Section.TOOLS)
        screen.press(Tool.CLEAN.label)
        // finito il giro, la pagina non si allunga più sotto il dito
        screen.reach(screen.text(R.string.files_heaviest_folders))
        screen.press(R.string.files_duplicates)
    }

    // il file si sposta prima che il cestino ne abbia la scheda: senza, alla fine resterebbe lì
    private fun trashed(vararg files: File) { screen.wait("i file nel cestino") {
        @Suppress("DEPRECATION") val names = Trash(Environment.getExternalStorageDirectory()).list().map { it.origin.name }
        true.takeIf { files.none(File::exists) && files.all { it.name in names } }
    } }

    @Test fun neRestaSempreUna() {
        duplicates()
        choose(*all.toTypedArray())
        screen.press(R.string.files_keep_one)
        trashed(all[1], all[2])
        assertTrue(all[0].exists())
    }

    /** Dopo un'eliminazione si dice che il cestino occupa ancora spazio, e si svuota da lì; con la conferma, che dice quanto c'è in tutto. */
    @Test fun ilCestinoSiSvuotaDaQui() {
        val alone = Trash(Environment.getExternalStorageDirectory()).list().isEmpty() && app.library.trashed().isEmpty()
        duplicates()
        choose(all[1])
        trashed(all[1])
        val start = screen.text(R.string.files_heap_empty, "|").substringBefore('|')
        screen.wait("quanto occupa il cestino") { true.takeIf { screen.contains(start) } }
        screen.press("svuota") { screen.starting(start) }
        screen.find(R.string.files_trash_empty_title)
        // quello che c'era già non è di questa prova: non si tocca
        screen.press(R.string.common_cancel)
        if (!alone) return
        // in «Pulizia» c'è lo stesso riquadro, con quanto pesa e perché
        screen.gone(screen.text(R.string.files_trash_empty_title))
        screen.back()
        screen.find(R.string.files_cleanup)
        screen.reach(screen.text(R.string.files_heaviest_folders))
        val size = sizeText(all[0].length())
        screen.reach(screen.text(R.string.files_heap_title, size))
        screen.reach(screen.text(R.string.files_heap_text))
        screen.press(screen.text(R.string.files_heap_empty, size))
        screen.press(R.string.files_delete_forever)
        screen.gone(screen.text(R.string.files_trash_empty_title))
        screen.wait("lo spazio liberato") { true.takeIf { screen.contains(screen.text(R.string.files_cache_freed, "|").split('|').maxBy { it.length }) } }
        assertTrue(all[0].exists() && all[2].exists())
    }

    /** Se una copia resta non si chiede niente; del gruppo già in parte eliminato si avvisa quando si scelgono le ultime. */
    @Test fun unGruppoGiaInParteEliminato() {
        duplicates()
        choose(all[0])
        trashed(all[0])
        screen.gone(all[0].name)
        choose(all[1], all[2])
        screen.find(R.string.files_keep_one)
        assertTrue(all[1].exists() && all[2].exists())
        screen.press(R.string.common_cancel)
        screen.gone(screen.text(R.string.files_keep_one))
        assertTrue(all[1].exists() && all[2].exists())
        // chi vuole può eliminarle tutte
        screen.press(R.string.common_delete)
        screen.find(R.string.files_keep_one)
        screen.press(R.string.common_delete)
        trashed(all[1], all[2])
        assertFalse(all[1].exists())
    }
}
