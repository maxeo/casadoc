package net.maxeo.casadoc.smoke

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.l10n.Formats
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.UUID

/** «Cerca nel telefono» dice quando ci sono altri risultati oltre a quelli che mostra, e solo allora. */
@RunWith(AndroidJUnit4::class)
class SearchLimitTest : SmokeBase() {
    // il nome della cartella non ha [tag]: se no conterebbe anche lei
    @Suppress("DEPRECATION")
    private val many = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "limite-${UUID.randomUUID().toString().take(6)}")

    @Before fun fill() {
        check(many.mkdirs())
        // cartelle: si trovano come i file, e a farne tante ci vuole un decimo del tempo
        for (i in 0..LIMIT) check(one(i).mkdir())
    }

    @After fun empty() { many.deleteRecursively() }

    private fun one(i: Int) = File(many, "$tag-${"%04d".format(Locale.ROOT, i)}")

    @Test fun oltreIlLimite() {
        screen.launch()
        val notice = screen.text(R.string.files_search_more, Formats.number(LIMIT.toLong()))
        go(Section.PHONE)
        screen.press(R.string.files_search_phone)
        screen.write(tag)
        screen.find(notice)
        // la ricerca dopo, più stretta, sta tutta nell'elenco
        screen.write("$tag-000")
        screen.gone(notice)
        screen.reach(one(1).name)
    }

    private companion object {
        /** Quanti ne mostra FilesViewModel. */
        const val LIMIT = 5_000
    }
}
