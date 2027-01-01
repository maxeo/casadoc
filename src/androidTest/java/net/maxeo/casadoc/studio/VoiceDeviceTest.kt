package net.maxeo.casadoc.studio

import android.Manifest
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.audio.SpeechFile
import net.maxeo.casadoc.audio.VoiceRecorder
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.studio.MontagePreview
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VoiceClock
import net.maxeo.casadoc.video.VoiceTakes
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** La voce registrata sul montaggio cade dove è stata detta, entro 40 ms. */
@RunWith(AndroidJUnit4::class)
class VoiceDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val folder = File(context.cacheDir, "voice-test").also { it.mkdirs() }
    private val sources = Sources(context)
    private val rate = VoiceRecorder.RATE
    private val s = 1_000_000L

    /** [length] µs di silenzio con un tono di 30 ms a ognuno degli istanti [at]. */
    private fun beeps(name: String, length: Long, at: List<Long>) = File(folder, name).also { file ->
        val pcm = ByteArray((length * rate / s * 2).toInt())
        for (t in at) for (i in 0 until rate * 30 / 1000) {
            val v = (sin(2 * PI * 2000 * i / rate) * 28_000).toInt()
            val k = ((t * rate / s + i) * 2).toInt()
            pcm[k] = v.toByte()
            pcm[k + 1] = (v shr 8).toByte()
        }
        SpeechFile(file, 128_000).use { it.add(pcm, pcm.size, rate); it.finish() }
    }

    /** L'audio di [file] come lo si sente nel montaggio, coi tempi che gli dà Media3: un canale. */
    private fun decode(file: File): Pair<ShortArray, Int> {
        val x = LocalPlayer.extractor(context, file)
        val track = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
        x.selectTrack(track)
        var format = x.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, null, null, 0); start() }
        val out = ArrayList<ShortArray>()
        val first = maxOf(0, x.sampleTime)
        val info = MediaCodec.BufferInfo()
        var fed = false
        while (true) {
            if (!fed) codec.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                val n = x.readSampleData(codec.getInputBuffer(i)!!, 0)
                fed = n < 0
                codec.queueInputBuffer(i, 0, maxOf(0, n), maxOf(0, x.sampleTime), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                x.advance()
            }
            val i = codec.dequeueOutputBuffer(info, 5_000)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
            if (i < 0) continue
            val b = codec.getOutputBuffer(i)!!.order(ByteOrder.nativeOrder()).asShortBuffer()
            out += ShortArray(b.remaining()).also(b::get)
            codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        codec.release()
        x.release()
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val all = out.flatMap { it.asList() }
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        return ShortArray((first * rate / s).toInt()) + ShortArray(all.size / channels) { all[it * channels] } to rate
    }

    /** Dove comincia il primo suono forte da [from] in poi, in µs; null se non c'è. */
    private fun onset(sound: Pair<ShortArray, Int>, from: Long = 0, to: Long = Long.MAX_VALUE): Long? {
        val (pcm, rate) = sound
        val a = (from * rate / s).toInt()
        val b = minOf(pcm.size.toLong(), if (to == Long.MAX_VALUE) to else to * rate / s).toInt()
        val top = (a until b).maxOfOrNull { abs(pcm[it].toInt()) } ?: return null
        if (top < 300) return null
        return (a until b).first { abs(pcm[it].toInt()) > top / 3 } * s / rate
    }

    /** Quanto sposta il codificatore, da mettere in [VoiceRecorder.DELAY]. */
    @Test fun ilCodificatoreNonSposta() {
        val shift = onset(decode(beeps("clic.m4a", 2 * s, listOf(s))))!! - s
        Log.i("VoiceTest", "codificatore: $shift us")
        assertTrue("sposta di $shift us, compensati ${VoiceRecorder.DELAY}", abs(shift - VoiceRecorder.DELAY) < 5_000)
    }

    private fun main(run: () -> Unit) = instrumentation.runOnMainSync(run)

    /** Finita una registrazione il cursore è proprio dove finisce la sua traccia: da lì in poi si deve poter andare avanti. */
    @Test fun siParteOltreLaFineDiUnAudio() {
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val photo = File(folder, "foto.png").also { MontageExport.writeBlank(it) }
        val p = VideoProject("p", "", listOf(Clip("a", photo, 0, 8 * s, still = true)), sounds = listOf(Sound("t", beeps("breve.m4a", 2 * s, listOf(s)), 0, 0, 2 * s, duck = false)))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        lateinit var preview: MontagePreview
        main { preview = MontagePreview(context, sources, scope); preview.show(p, 5 * s, emptySet()) }
        try {
            SystemClock.sleep(4_000)
            main { preview.play() }
            val until = SystemClock.elapsedRealtime() + 12_000
            var at = 0L
            while (at < 6 * s && SystemClock.elapsedRealtime() < until) {
                main { at = preview.position }
                SystemClock.sleep(40)
            }
            assertTrue("fermo a $at us", at >= 6 * s)
        } finally {
            main { preview.release() }
            scope.cancel()
            main { activity.finish() }
        }
    }

    /**
     * Da fare su un telefono, in silenzio e col volume alto: il montaggio suona dei toni, il microfono li registra dall'altoparlante, e nella registrazione messa
     * al suo posto devono cadere dove stanno nel montaggio. Dove l'altoparlante non arriva al microfono (l'emulatore) si salta il confronto.
     */
    @Test fun iToniTornanoAlLoroPosto() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        // in secondo piano Android non dà né l'audio né il microfono
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val times = listOf(3 * s, 4 * s, 5 * s, 6 * s)
        val tones = beeps("toni.m4a", 8 * s, times)
        val photo = File(folder, "foto.png").also { MontageExport.writeBlank(it) }
        val p = VideoProject("p", "", listOf(Clip("a", photo, 0, 8 * s, still = true)), sounds = listOf(Sound("t", tones, 0, 0, 8 * s, duck = false)))
        val from = 2 * s
        val file = File(folder, "voce.m4a").also { it.delete() }
        val clock = VoiceClock(from, rate)
        val recorder = VoiceRecorder(Reserved(activity), file, clock) { Log.w("VoiceTest", "fermata: $it") }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        lateinit var preview: MontagePreview
        main { preview = MontagePreview(context, sources, scope); preview.show(p, from, emptySet()) }
        try {
            SystemClock.sleep(5_000)
            assertTrue("microfono", recorder.start())
            main { preview.play() }
            val until = SystemClock.elapsedRealtime() + 12_000
            var at = 0L
            while (at < 7 * s && SystemClock.elapsedRealtime() < until) {
                main { at = preview.position; if (preview.moving) clock.video(at, System.nanoTime()) }
                SystemClock.sleep(40)
            }
            main { preview.pause() }
            assertTrue(recorder.finish())
            val voice = VoiceTakes.place(p, Sound("v", file, from, 0, 0), from, clock.start()!! + VoiceRecorder.DELAY, sources.length(file), 0)
            assertNotNull(voice)
            Log.i("VoiceTest", "video partito a ${clock.start()} us della registrazione, lunga ${sources.length(file)}")
            val sound = decode(file)
            val shifts = times.mapNotNull { t -> (t - voice!!.at + voice.start).let { onset(sound, it - 300_000, it + 300_000)?.minus(it) } }
            Log.i("VoiceTest", "scarti: $shifts us")
            assumeTrue("il microfono non sente l'altoparlante", shifts.size == times.size)
            assertTrue("scarti $shifts us", shifts.all { abs(it) < 40_000 })
        } finally {
            main { preview.release() }
            scope.cancel()
            main { activity.finish() }
        }
    }
}
