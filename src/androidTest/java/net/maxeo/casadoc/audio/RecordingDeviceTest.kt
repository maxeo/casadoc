package net.maxeo.casadoc.audio

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.format.OggFile
import net.maxeo.casadoc.ui.Reserved
import org.junit.Assert.assertTrue
import org.junit.Test

/** Una registrazione vera col microfono: chiudendola lo schermo non si ferma, e un'altra cominciata subito dopo non rovina la prima. */
class RecordingDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp

    @Test fun closesOffTheMainThreadAndKeepsBoth() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        instrumentation.runOnMainSync { app.settings.introSeen() }
        // il microfono si può usare solo con l'app davanti
        val activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val before = app.library.list().map { it.id }.toSet()
        record(activity, "First")
        val stall = stall { app.recordings.stop(Reserved(activity)) }
        record(activity, "Second")
        app.recordings.stop(Reserved(activity))
        wait("two recordings") { app.library.list().count { it.id !in before } == 2 }
        val seconds = app.library.list().filter { it.id !in before }.map { OggFile.repair(app.library.file(it.id)!!)!! }
        assertTrue("$seconds", seconds.all { it in 1.5..8.0 })
        // dopo cinque secondi Android dice che l'app non risponde
        assertTrue("main thread held for $stall ms", stall < 4000)
        instrumentation.runOnMainSync { activity.finish() }
    }

    private fun record(activity: Activity, title: String) {
        instrumentation.runOnMainSync { app.recordings.start(Reserved(activity), null, title) }
        wait(title) { app.recordings.state.value != null }
        SystemClock.sleep(3000)
    }

    /** Il tempo più lungo in cui la schermata non ha risposto, nei tre secondi dopo [action]. */
    private fun stall(action: () -> Unit): Long {
        val main = Handler(Looper.getMainLooper())
        action()
        var worst = 0L
        val end = SystemClock.elapsedRealtime() + 3000
        while (SystemClock.elapsedRealtime() < end) {
            val sent = SystemClock.elapsedRealtime()
            val seen = java.util.concurrent.CountDownLatch(1)
            main.post { seen.countDown() }
            seen.await()
            worst = maxOf(worst, SystemClock.elapsedRealtime() - sent)
            SystemClock.sleep(20)
        }
        return worst
    }

    private fun wait(what: String, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 20_000
        while (!done()) {
            if (SystemClock.elapsedRealtime() > end) throw AssertionError("not in time: $what")
            SystemClock.sleep(50)
        }
    }
}
