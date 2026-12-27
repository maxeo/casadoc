package net.maxeo.casadoc.ui

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.ShareOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Gli indirizzi dati alle altre app, se tornano indietro, non si aprono. */
@RunWith(AndroidJUnit4::class)
class OwnAddressTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun ownAddressesAreNotOpened() {
        val file = File((context.applicationContext as CasadocApp).shareFolder().also { it.mkdirs() }, "prova.txt").apply { writeText("prova") }
        val uri = ShareOptions.uri(context, file, file.name)
        assertTrue(ShareOptions.isOwn(context, uri))
        assertTrue(ShareOptions.isOwn(context, Uri.parse(uri.toString().replace("://", "://0@"))))
        assertFalse(ShareOptions.isOwn(context, Uri.parse("content://media/external/file/1")))
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain")).use { scenario ->
            Thread.sleep(3_000)
            scenario.onActivity { assertEquals(0, ViewModelProvider(it)[AppViewModel::class.java].inner.size) }
        }
    }
}
