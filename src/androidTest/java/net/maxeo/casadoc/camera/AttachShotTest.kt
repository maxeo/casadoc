package net.maxeo.casadoc.camera

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Uno scatto da allegare che non si riesce a scrivere non si perde. */
@RunWith(AndroidJUnit4::class)
class AttachShotTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val shot = File(app.cacheDir, "camera").also { it.mkdirs() }.let { File(it, "${UUID.randomUUID()}.jpg") }

    @After fun tidy() {
        shot.delete()
        app.getSharedPreferences("camera", 0).edit().remove("cameraShot").commit()
    }

    @Test fun seLAllegatoNonSiScriveLoScattoResta() {
        shot.outputStream().use { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val size = shot.length()
        // il documento non c'è più: la scrittura fallisce come con la cartella sparita
        val request = CameraRequest(CameraOwner.ATTACHMENT, shot, UUID.randomUUID().toString(), CameraStep.REVIEW)
        lateinit var model: AppViewModel
        instrumentation.runOnMainSync {
            model = AppViewModel(app, SavedStateHandle(mapOf("cameraRequest" to request.encode())))
            model.camera.use()
        }
        val until = System.currentTimeMillis() + 10_000
        var done = false
        while (!done && System.currentTimeMillis() < until) {
            Thread.sleep(50)
            instrumentation.runOnMainSync { done = !model.camera.finishing }
        }
        assertTrue("non ha finito", done)
        Thread.sleep(200)
        assertTrue("lo scatto è sparito", shot.isFile)
        assertEquals(size, shot.length())
        instrumentation.runOnMainSync { assertEquals(CameraStep.REVIEW, model.camera.request?.step) }
    }
}
