@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Oltre [ENGINE]× la voce del telefono non accelera più: misurata, una frase a 5× dura quanto a 4×. Quello che manca lo si toglie
 * dall'audio già detto, senza cambiarne il tono.
 */
object Stretch {
    const val ENGINE = 4f

    /** La velocità da chiedere alla voce, e quante volte va accelerato quello che dice. */
    fun engine(speed: Float) = minOf(speed, ENGINE)
    fun rest(speed: Float) = speed / engine(speed)

    /** [pcm] a 16 bit e un canale, [by] volte più veloce. */
    fun apply(pcm: ByteArray, rate: Int, by: Float): ByteArray {
        if (by < 1.001f || pcm.isEmpty()) return pcm
        val sonic = SonicAudioProcessor()
        sonic.setSpeed(by)
        sonic.configure(AudioProcessor.AudioFormat(rate, 1, C.ENCODING_PCM_16BIT))
        sonic.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val out = java.io.ByteArrayOutputStream((pcm.size / by).toInt() + 4096)
        fun take() {
            while (true) {
                val some = sonic.output
                if (!some.hasRemaining()) return
                out.write(ByteArray(some.remaining()).also(some::get))
            }
        }
        val block = ByteBuffer.allocateDirect(16_384).order(ByteOrder.nativeOrder())
        for (at in 0 until (pcm.size and 1.inv()) step block.capacity()) {
            block.clear()
            block.put(pcm, at, minOf(block.capacity(), (pcm.size and 1.inv()) - at)).flip()
            while (block.hasRemaining()) {
                sonic.queueInput(block)
                take()
            }
        }
        sonic.queueEndOfStream()
        take()
        sonic.reset()
        return out.toByteArray()
    }
}

/** Le parole di un pezzo e il campione in cui cominciano. */
class WordMark(val start: Int, val end: Int, val frame: Int)

object WordMarks {
    private val WORD = Regex("\\S+")

    /** Quelle date dalla voce, se sono credibili: non tutte dicono davvero dove cade una parola nel file. */
    fun of(text: String, frames: Int, given: List<WordMark>): List<WordMark> =
        if (given.size > 1 && given.zipWithNext().all { (a, b) -> a.frame <= b.frame } && given.last().frame in frames / 3 until frames) given else guess(text, frames)

    /** Se no si divide il tempo secondo la lunghezza delle parole; dopo una virgola c'è una pausa. */
    fun guess(text: String, frames: Int): List<WordMark> {
        val words = WORD.findAll(text).toList()
        val long = words.map { w -> w.value.length + 1.5 + if (w.value.last() in ",;:") 3.0 else 0.0 }
        val total = long.sum()
        var before = 0.0
        return words.mapIndexed { i, w -> WordMark(w.range.first, w.range.last + 1, (frames * before / total).toInt()).also { before += long[i] } }
    }

    /** Un paragrafo in frasi, così si comincia a sentire prima; quelle corte stanno insieme. */
    fun split(text: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var from = 0
        for (m in END.findAll(text)) if (m.range.last + 1 - from >= SHORT && text.length - m.range.last > SHORT / 2) {
            out += from..m.range.last
            from = m.range.last + 1
        }
        if (from < text.length) out += from..text.lastIndex
        return out
    }

    private const val SHORT = 40
    private val END = Regex("[.!?…:;][\"'»”)]*\\s+|[。！？；]")
}

/**
 * Dice i testi più veloce di quanto sappia la voce del telefono: li fa scrivere in un file, frase per frase, li accelera ([Stretch]) e li
 * suona uno di seguito all'altro. A [listener] arrivano le stesse notizie della voce, quando si sentono davvero.
 */
class FastVoice(context: Context, private val attributes: AudioAttributes, private val listener: UtteranceProgressListener) {
    private class Piece(val id: String, val text: String, val from: Int, val first: Boolean, val last: Boolean, val by: Float, val file: File, val player: Player) {
        val marks = ArrayList<WordMark>()
    }

    private class Sound(val piece: Piece, val rate: Int, val pcm: ByteArray, val marks: List<WordMark>)

    private val folder = folder(context)
    private val pieces = ConcurrentHashMap<String, Piece>()
    private var player: Player? = null
    private var count = 0

    /** Mette [text] in coda; la voce [engine] è già impostata a [Stretch.engine]. */
    fun speak(engine: TextToSpeech, text: String, id: String, by: Float): Int {
        folder.mkdirs()
        val mine = player ?: Player().also {
            player = it
            it.start()
        }
        val parts = WordMarks.split(text)
        for ((i, part) in parts.withIndex()) {
            val key = "$PREFIX${count++}"
            val piece = Piece(id, text.substring(part), part.first, i == 0, i == parts.lastIndex, by, File(folder, "$key.wav"), mine)
            pieces[key] = piece
            if (engine.synthesizeToFile(piece.text, Bundle(), piece.file, key) != TextToSpeech.SUCCESS) return TextToSpeech.ERROR
        }
        return TextToSpeech.SUCCESS
    }

    /** Tace subito; la voce va fermata a parte. */
    fun stop() {
        player?.cancel()
        player = null
        pieces.clear()
        folder.deleteRecursively()
    }

    /** Le notizie della voce sui file: vero se [key] è di qui. */
    fun range(key: String, start: Int, end: Int, frame: Int): Boolean {
        pieces[key]?.marks?.add(WordMark(start, end, frame))
        return key.startsWith(PREFIX)
    }

    fun failed(key: String): Boolean {
        pieces.remove(key)?.let { listener.onError(it.id, TextToSpeech.ERROR) }
        return key.startsWith(PREFIX)
    }

    fun done(key: String): Boolean {
        val piece = pieces.remove(key) ?: return key.startsWith(PREFIX)
        try {
            val (rate, whole) = Wave.mono(piece.file)
            // fra una frase e l'altra la voce lascia un silenzio che a questa velocità sembra una pausa
            val (from, to) = loud(whole)
            val pcm = Stretch.apply(whole.copyOfRange(from * 2, to * 2), rate, piece.by)
            val frames = pcm.size / 2
            val given = piece.marks.map { WordMark(it.start, it.end, ((it.frame - from).coerceAtLeast(0) / piece.by).toInt()) }
            piece.player.sounds.put(Sound(piece, rate, pcm, WordMarks.of(piece.text, frames, given)))
        } catch (e: IOException) {
            listener.onError(piece.id, TextToSpeech.ERROR_OUTPUT)
        } finally {
            piece.file.delete()
        }
        return true
    }

    // da dove a dove si sente qualcosa, con un po' di margine
    private fun loud(pcm: ByteArray): Pair<Int, Int> {
        val n = pcm.size / 2
        fun at(i: Int) = kotlin.math.abs(pcm[i * 2].toInt() and 0xff or (pcm[i * 2 + 1].toInt() shl 8)) > QUIET
        val first = (0 until n).firstOrNull(::at) ?: return 0 to n
        val last = (n - 1 downTo first).first(::at)
        return maxOf(0, first - EDGE) to minOf(n, last + EDGE * 4)
    }

    private inner class Player : Thread("CasadocFastVoice") {
        val sounds = LinkedBlockingQueue<Sound>()
        @Volatile private var over = false
        @Volatile private var track: AudioTrack? = null
        private val news = ArrayDeque<Pair<Long, () -> Unit>>()
        private var written = 0L

        fun cancel() {
            over = true
            // il silenzio dev'essere immediato, il resto lo libera il suo thread
            runCatching { track?.pause() }
        }

        override fun run() {
            try {
                while (!over) {
                    val sound = sounds.poll(if (news.isEmpty()) 50 else 0, TimeUnit.MILLISECONDS)
                    if (sound != null) play(sound)
                    // finita la coda il silenzio spinge fuori quello che è rimasto nel buffer
                    else if (news.isNotEmpty()) write(ByteArray(track!!.sampleRate / STEPS * 2))
                }
            } catch (e: IllegalStateException) {
                if (!over) listener.onError(ERROR, TextToSpeech.ERROR_OUTPUT)
            } finally {
                runCatching { track?.release() }
            }
        }

        private fun play(sound: Sound) {
            val piece = sound.piece
            val t = track ?: open(sound.rate).also { track = it }
            if (piece.first) news += written to { listener.onStart(piece.id) }
            for (m in sound.marks) news += written + m.frame to { listener.onRangeStart(piece.id, piece.from + m.start, piece.from + m.end, m.frame) }
            val step = t.sampleRate / STEPS * 2
            for (at in sound.pcm.indices step step) {
                if (over) return
                write(if (at + step <= sound.pcm.size) sound.pcm.copyOfRange(at, at + step) else sound.pcm.copyOfRange(at, sound.pcm.size))
            }
            if (piece.last) news += written to { listener.onDone(piece.id) }
        }

        private fun write(some: ByteArray) {
            val t = track!!
            if (t.write(some, 0, some.size) < 0) throw IllegalStateException()
            written += some.size / 2
            val heard = t.playbackHeadPosition.toLong() and 0xffffffffL
            // finché è a zero il telefono non ha ancora cominciato a suonare
            while (!over && heard > 0 && news.isNotEmpty() && news.first().first <= heard) news.removeFirst().second()
        }

        private fun open(rate: Int): AudioTrack {
            val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            return AudioTrack.Builder().setAudioAttributes(attributes).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(least, rate / 5 * 2))
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).build().apply { play() }
        }
    }

    companion object {
        private const val PREFIX = "fast-"

        /** L'errore di chi suona, che non è di un testo solo. */
        const val ERROR = "error"
        private const val QUIET = 300
        private const val EDGE = 200

        /** Ogni quanto si guarda che cosa si sente: cinquanta volte al secondo. */
        private const val STEPS = 50

        /** I pezzi possono dire cose private: si tolgono appena detti, e quando l'app si riapre. */
        fun folder(context: Context) = File(context.cacheDir, "speech-live")
    }
}
