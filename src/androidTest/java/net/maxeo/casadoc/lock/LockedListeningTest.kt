package net.maxeo.casadoc.lock

import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.audio.PlaybackService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A blocco chiuso i comandi fuori dallo schermo fermano quello che è protetto, ma non lo fanno ripartire né lo spostano. */
class LockedListeningTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val sound = File(app.filesDir, "listening-test.wav")
    private lateinit var activity: Activity

    private fun <T> main(what: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(what) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, check: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 10_000
        while (!main(check)) {
            if (SystemClock.elapsedRealtime() > end) throw AssertionError(what)
            SystemClock.sleep(50)
        }
    }

    @Before fun prepare() {
        // un minuto di silenzio
        val bytes = 8_000 * 60
        sound.writeBytes(ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(8_000).putShort(1).putShort(8)
            put("data".toByteArray()).putInt(bytes)
            while (hasRemaining()) put(-128)
        }.array())
        // Android fa suonare solo un'app che si vede
        activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        main { app.lock.choose(LockScope.APP) }
    }

    @After fun clean() {
        main {
            app.player.stop()
            app.fileAudio.close()
            app.lock.choose(LockScope.OFF)
            activity.finish()
        }
        sound.delete()
    }

    @Test fun recordingOfADocument() {
        main { app.player.load(sound.path, sound, "Prova", "", 60.0); app.player.play() }
        until("non suona") { app.player.state.value.playing }
        main { app.lock.close() }
        SystemClock.sleep(500)
        assertTrue("quello che suonava va avanti", main { app.player.state.value.playing })
        val remote = main { app.player.session.controller.transportControls }
        remote.pause()
        until("la pausa deve funzionare") { !app.player.state.value.playing }
        val at = main { app.player.position() }
        remote.play()
        remote.seekTo(30_000)
        remote.fastForward()
        app.startForegroundService(Intent(app, PlaybackService::class.java).setAction(PlaybackService.TOGGLE))
        app.startForegroundService(Intent(app, PlaybackService::class.java).setAction(PlaybackService.FORWARD))
        SystemClock.sleep(1_500)
        assertFalse("riparte da bloccato", main { app.player.state.value.playing })
        assertEquals("si sposta da bloccato", at, main { app.player.position() }, 1.0)
        val actions = app.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.id == 2 }?.notification?.let { n: Notification -> n.actions.size }
        assertTrue("$actions comandi nella notifica", actions == null || actions == 1)
        main { app.lock.unlock() }
        SystemClock.sleep(500)
        remote.play()
        until("sbloccata deve ripartire") { app.player.state.value.playing }
    }

    @Test fun audioFile() {
        main { app.fileAudio.open(sound, "Prova", listOf(sound)); app.fileAudio.toggle() }
        until("non suona") { app.fileAudio.state.value.playing }
        main { app.lock.close() }
        SystemClock.sleep(500)
        // come lo vede chi comanda da fuori
        val remote = main { app.fileAudio.session!!.player }
        main { remote.pause() }
        until("la pausa deve funzionare") { !app.fileAudio.state.value.playing }
        main { remote.play(); remote.seekTo(30_000) }
        SystemClock.sleep(1_000)
        assertFalse("riparte da bloccato", main { app.fileAudio.state.value.playing })
        assertTrue("si sposta da bloccato", main { app.fileAudio.position() } < 10)
        main { app.lock.unlock(); remote.play() }
        until("sbloccata deve ripartire") { app.fileAudio.state.value.playing }
    }
}
