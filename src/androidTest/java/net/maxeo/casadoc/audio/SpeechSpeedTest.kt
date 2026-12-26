package net.maxeo.casadoc.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Quanto dura davvero una frase alle velocità di [AudioPlayer.SPEEDS]: i numeri vanno nel registro, sotto «SpeechSpeed». */
class SpeechSpeedTest {
    @Test fun quantoDuraUnaFrase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ready = CountDownLatch(1)
        val speech = TextToSpeech(context) { ready.countDown() }
        assertTrue(ready.await(20, TimeUnit.SECONDS))
        val voices = speech.voices.orEmpty().filter { !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
        Log.i(TAG, "motore ${speech.defaultEngine}, voci ${voices.groupBy { it.locale.language }.mapValues { it.value.size }}")
        val voice = voices.firstOrNull { it.locale.language == "it" } ?: voices.first { it.locale.language == Locale.ENGLISH.language }
        speech.voice = voice
        val text = if (voice.locale.language == "it") "La disposizione in prova sta in una variabile letta direttamente dagli effetti: si ridisegna lo stesso fotogramma, senza ricostruire tutto il montaggio."
        else "The layout being tried lives in a variable read directly by the effects: the same frame is drawn again, without rebuilding the whole montage."
        for (rate in listOf(0.75f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 4f, 5f)) {
            val file = File(context.cacheDir, "speed.wav")
            var done = CountDownLatch(1)
            var words = 0
            var last = 0
            speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) = done.countDown()
                @Deprecated("Vuole l'altra") override fun onError(id: String) = done.countDown()
                override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                    words++
                    last = frame
                }
            })
            speech.setSpeechRate(rate)
            val from = SystemClock.elapsedRealtime()
            speech.synthesizeToFile(text, Bundle(), file, "file$rate")
            assertTrue(done.await(60, TimeUnit.SECONDS))
            val made = SystemClock.elapsedRealtime() - from
            val wave = Wave.read(file)
            val seconds = wave.size / 2.0 / wave.channels / wave.rate
            Log.i(TAG, "%s ×%.2f: %.2f s, fatta in %d ms, %d parole, ultima al campione %d (%.2f s)".format(Locale.ROOT, voice.name, rate, seconds, made, words, last, last.toDouble() / wave.rate))
            file.delete()
            done = CountDownLatch(1)
        }
        speech.shutdown()
    }

    /** A 5× la voce la accelera l'app: quanto dura dal vivo, e se le parole arrivano una dopo l'altra lungo tutta la frase. */
    @Test fun aCinqueSiSenteDavveroPiuVeloce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val ready = CountDownLatch(1)
        val speech = TextToSpeech(context) { ready.countDown() }
        assertTrue(ready.await(20, TimeUnit.SECONDS))
        speech.voice = speech.voices.orEmpty().first { it.locale.language == "en" && !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
        val text = "The layout being tried lives in a variable read directly by the effects: the same frame is drawn again, without rebuilding the whole montage. " +
            "The second sentence follows the first one with no gap, and it is long enough to be heard on its own."
        val done = CountDownLatch(1)
        val words = ArrayList<Long>()
        var from = 0L
        var to = 0L
        val news = object : UtteranceProgressListener() {
            override fun onStart(id: String) { from = SystemClock.elapsedRealtime() }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { words += SystemClock.elapsedRealtime() - from }
            override fun onDone(id: String) {
                to = SystemClock.elapsedRealtime()
                done.countDown()
            }
            @Deprecated("Vuole l'altra") override fun onError(id: String) = done.countDown()
        }
        val fast = FastVoice(context, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build(), news)
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { fast.range(id, start, end, frame) }
            override fun onDone(id: String) { fast.done(id) }
            @Deprecated("Vuole l'altra") override fun onError(id: String) { fast.failed(id) }
        })
        speech.setSpeechRate(Stretch.engine(5f))
        fast.speak(speech, text, "0", Stretch.rest(5f))
        assertTrue(done.await(60, TimeUnit.SECONDS))
        // quanto ci mette questo telefono a suonare tre secondi: su un emulatore senza audio non sono tre secondi
        val rate = 24_000
        val track = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).build()
        track.play()
        val block = ByteArray(rate / 50 * 2)
        while (track.playbackHeadPosition == 0) track.write(block, 0, block.size)
        val begun = SystemClock.elapsedRealtime()
        val first = track.playbackHeadPosition
        while (track.playbackHeadPosition - first < rate * 3) track.write(block, 0, block.size)
        Log.i(TAG, "tre secondi di silenzio suonati in ${SystemClock.elapsedRealtime() - begun} ms")
        track.release()
        Log.i(TAG, "dal vivo a 5×: ${to - from} ms, ${words.size} parole a $words")
        assertTrue(words.size == text.split(" ").size && words.zipWithNext().all { (a, b) -> a <= b } && words.last() <= to - from)
        fast.stop()
        speech.shutdown()
        assertTrue(!FastVoice.folder(context).exists())
    }

    private companion object {
        const val TAG = "SpeechSpeed"
    }
}
