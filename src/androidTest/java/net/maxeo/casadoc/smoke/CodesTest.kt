package net.maxeo.casadoc.smoke

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.ui.code.CodeExport
import net.maxeo.casadoc.ui.code.readPhoto
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.view.card.barcode.Barcode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Leggi un codice»: da una foto, senza aprire da solo quello che legge, e senza il permesso della fotocamera. */
@RunWith(AndroidJUnit4::class)
class CodesTest : SmokeBase() {
    private val address = "https://example.invalid/casadoc?n=1"
    private val picture = File(app.cacheDir, "codes-test.png")
    private val monitors = ArrayList<Instrumentation.ActivityMonitor>()

    @After fun forget() {
        monitors.forEach(screen.instrumentation::removeMonitor)
        picture.delete()
    }

    private fun photo(): Uri {
        val modules = checkNotNull(Barcode.QR.modules(address.toByteArray()))
        picture.outputStream().use { CodeExport.bitmap(modules, Barcode.QR).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(picture)
    }

    /** Gli avvii che [which] riconosce non partono: si contano, e rispondono [result]. Un IntentFilter prenderebbe anche quelli senza azione. */
    private fun monitor(result: Instrumentation.ActivityResult, which: (Intent) -> Boolean): Instrumentation.ActivityMonitor {
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent) = result.takeIf { which(intent) }
        }
        screen.instrumentation.addMonitor(monitor)
        return monitor.also(monitors::add)
    }

    // la richiesta di Android si risponde da sé, come toccando «Non consentire»
    private fun refuseCamera() = monitor(Instrumentation.ActivityResult(Activity.RESULT_OK, Intent()
        .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES", arrayOf(Manifest.permission.CAMERA))
        .putExtra("android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS", intArrayOf(PackageManager.PERMISSION_DENIED)))) {
        it.action == "android.content.pm.action.REQUEST_PERMISSIONS"
    }

    private fun openReader() {
        screen.launch()
        go(Section.TOOLS)
        screen.press(R.string.codes_read)
    }

    @Test fun laFotoSiLegge() {
        val found = checkNotNull(readPhoto(app, photo())).second
        assertEquals(listOf(address), found.map { it.text })
    }

    @Test fun unIndirizzoNonSiApreDaSolo() {
        val uri = photo()
        refuseCamera()
        val picker = monitor(Instrumentation.ActivityResult(Activity.RESULT_OK, PickFiles.answer(listOf(uri)))) { it.component?.className == FilePickerActivity::class.java.name }
        val opened = monitor(Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)) { it.action == Intent.ACTION_VIEW }
        openReader()
        screen.press(R.string.codes_from_photo)
        screen.wait("la scelta della foto") { true.takeIf { picker.hits == 1 } }
        screen.find(address)
        SystemClock.sleep(1500)
        assertEquals("si è aperto da solo", 0, opened.hits)
        screen.press(R.string.common_open)
        screen.wait("l'indirizzo aperto toccando") { true.takeIf { opened.hits == 1 } }
    }

    @Test fun senzaPermessoRestaLaFoto() {
        assumeTrue(app.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
        assumeTrue(app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        refuseCamera()
        openReader()
        screen.find(R.string.codes_camera_needed)
        screen.find(R.string.codes_from_photo)
    }
}
