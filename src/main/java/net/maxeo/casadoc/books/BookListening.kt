package net.maxeo.casadoc.books

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.Mark
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.audio.Sleep
import net.maxeo.casadoc.l10n.UiText

/** Quando smettere da soli. */
enum class BookSleep(val label: Int, val minutes: Int = 0) {
    OFF(R.string.audio_sleep_off), QUARTER(R.string.audio_sleep_15, 15), HALF(R.string.audio_sleep_30, 30), CHAPTER(R.string.audio_chapter_end)
}

/**
 * L'ascolto di un libro aperto: con la voce del telefono ([net.maxeo.casadoc.audio.SpeechReader]) o con l'audiolibro collegato
 * ([net.maxeo.casadoc.audio.FileAudioPlayer]), sempre dal segno unico del libro. Mentre si ascolta, il segno e quello che si vede
 * nella pagina seguono la voce: frase e parola, o solo il capitolo per un audiolibro senza i tempi del testo. Dal thread principale.
 */
class BookListening(private val app: CasadocApp, private val say: (UiText) -> Unit) {
    // stato di Compose: la barra in basso guarda prima questo, e senza non vedrebbe cambiare il resto
    var session by mutableStateOf<BookSession?>(null)
        private set

    /** Chi legge adesso; null se non si ascolta (in basso c'è «Ascolta da qui»). */
    var narrator by mutableStateOf<Narrator?>(null)
        private set
    val active get() = narrator != null

    var playing by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set

    /** Dentro la parte che si sente: il capitolo, o la parte dell'audiolibro. */
    var position by mutableDoubleStateOf(0.0)
        private set
    var duration by mutableDoubleStateOf(0.0)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var sleep by mutableStateOf(BookSleep.OFF)
        private set

    /** L'audiolibro non ha i tempi del testo: si va avanti per capitoli. */
    var byChapter by mutableStateOf(false)
        private set

    private var ticker: Job? = null
    private var shown: String? = null
    private var sleepSection = -1

    // l'abbinamento e i tempi per capitolo dell'audiolibro che si sente
    private var mapped: AudioBook? = null
    private var map: List<Int> = emptyList()
    private val timed = HashMap<Int, TimedChapter?>()
    private val timing = HashSet<Int>()

    /** Comincia ad ascoltare [s] con [who] da [from]. */
    fun start(s: BookSession, who: Narrator, from: BookPlace = s.place) {
        if (session !== s) {
            stop()
            session = s
        }
        when (who) {
            Narrator.VOICE -> voice(s, from)
            Narrator.AUDIO -> audio(s, from)
        }
    }

    /** Il narratore di partenza: quello usato l'ultima volta, se c'è ancora. */
    fun preferred(s: BookSession): Narrator = when {
        s.info?.text == false -> Narrator.AUDIO
        // l'audiolibro spostato o cancellato non ferma l'ascolto: legge la voce finché non si ricollega
        s.record.audio == null && !s.narrated || s.missing.isNotEmpty() -> Narrator.VOICE
        else -> s.record.narrator ?: Narrator.AUDIO
    }

    private fun voice(s: BookSession, from: BookPlace) {
        val spoken = s.spoken ?: return say(UiText(R.string.books_voice_needs_text))
        // un lettore solo alla volta, anche nelle notifiche
        if (narrator == Narrator.AUDIO) closeAudio()
        narrator = Narrator.VOICE
        byChapter = false
        s.setNarrator(Narrator.VOICE)
        app.scope.launch {
            val at = from.onText()
            val mark = withContext(Dispatchers.IO) {
                runCatching {
                    val text = spoken.text(at.chapter)
                    Mark(text.sentenceAt(text.letter(at.at)) ?: Place(0), at.chapter)
                }.getOrNull()
            } ?: Mark(Place(0), at.chapter)
            if (session !== s || narrator != Narrator.VOICE) return@launch
            app.speech.load(spoken, s.info?.title ?: s.shownTitle, start = mark, play = true)
            follow()
        }
    }

    private fun audio(s: BookSession, from: BookPlace) {
        if (s.missing.isNotEmpty()) return say(UiText(R.string.books_audio_missing))
        val book = s.audio ?: return later(s, from)
        if (narrator == Narrator.VOICE && app.speech.document === s.spoken) app.speech.stop()
        narrator = Narrator.AUDIO
        s.setNarrator(Narrator.AUDIO)
        prepare(s, book)
        app.scope.launch {
            val (file, seconds, approximate) = withContext(Dispatchers.IO) { timeOf(s, book, from) }
            if (session !== s || narrator != Narrator.AUDIO) return@launch
            byChapter = s.info?.text == true && !book.timed
            if (approximate) say(UiText(R.string.books_from_chapter_start))
            val player = app.fileAudio
            val queue = book.files
            if (player.state.value.queue == queue) player.goTo(file, seconds) else player.open(queue[file], s.info?.title ?: s.shownTitle, queue, seconds)
            if (!player.state.value.playing) player.toggle()
            follow()
        }
    }

    // l'audiolibro si legge appena si apre il libro: se non è ancora pronto si aspetta, con la rotella
    private fun later(s: BookSession, from: BookPlace) {
        if (s.record.audio == null && !s.narrated) return say(UiText(R.string.books_audio_preparing))
        if (narrator == Narrator.VOICE && app.speech.document === s.spoken) app.speech.stop()
        narrator = Narrator.AUDIO
        waiting = true
        app.scope.launch {
            val problem = if (s.record.audio == null) s.prepareNarration() else null
            val book = if (problem == null) withTimeoutOrNull(WAIT) { snapshotFlow { s.audio }.filterNotNull().first() } else null
            if (session !== s || narrator != Narrator.AUDIO) return@launch
            waiting = false
            if (book != null) return@launch audio(s, from)
            narrator = null
            say(problem ?: UiText(if (s.missing.isNotEmpty()) R.string.books_audio_missing else R.string.common_file_damaged))
        }
    }

    // ---------------------------------------------------------------- dal segno al tempo

    private fun prepare(s: BookSession, book: AudioBook) {
        if (mapped === book) return
        mapped = book
        timed.clear()
        timing.clear()
        val info = s.info
        map = if (info?.text != true) book.sections.indices.toList()
        else book.chapters ?: s.record.audio?.chapters?.takeIf { it.size == book.sections.size }
            ?: ChapterMatch.match(info.chapters.mapIndexed { i, t -> TextChapter(t, info.sizes[i]) }, book.parts()).chapters
    }

    /** L'abbinamento in uso: per ogni parte dell'audio il capitolo. */
    fun chapters(s: BookSession, book: AudioBook): List<Int> {
        prepare(s, book)
        return map
    }

    /** Quando l'abbinamento cambia a mano. */
    fun remap() {
        mapped = null
    }

    /** Bloccante: il file e il secondo da cui sentire [from]; vero se si comincia dall'inizio del capitolo perché non si sa di più. */
    private fun timeOf(s: BookSession, book: AudioBook, from: BookPlace): Triple<Int, Double, Boolean> {
        if (s.info?.text != true) {
            val section = book.sections.getOrElse(from.chapter) { book.sections.first() }
            return Triple(section.file, section.start + section.length * from.at, false)
        }
        val mine = map.indices.filter { map[it] == from.chapter }
        // un capitolo che l'audio non ha: si va al primo dopo che c'è
        val first = mine.firstOrNull() ?: map.indices.firstOrNull { map[it] > from.chapter } ?: 0
        val start = book.sections[first]
        if (mine.isEmpty()) return Triple(start.file, start.start, false)
        if (from.byTime) {
            var left = mine.sumOf { book.sections[it].length } * from.at
            for (i in mine) {
                val section = book.sections[i]
                if (left <= section.length) return Triple(section.file, section.start + left, false)
                left -= section.length
            }
            return Triple(start.file, start.start, false)
        }
        val chapter = timedChapter(s, book, from.chapter)
        if (chapter != null && chapter.recognized > 0) {
            val cue = chapter.cueAt(Fractions.letter(from.at, chapter.count))
            if (cue >= 0) return place(book, chapter.cues[cue].start)
        }
        return Triple(start.file, start.start, from.at > 0.02)
    }

    // da un tempo di tutto l'audiolibro al file e al secondo
    private fun place(book: AudioBook, global: Double): Triple<Int, Double, Boolean> {
        val file = book.files.indices.lastOrNull { book.global(it, 0.0) <= global } ?: 0
        return Triple(file, global - book.global(file, 0.0), false)
    }

    /** Bloccante: le righe dei tempi del capitolo, ritrovate nel testo; null se non ce ne sono. */
    private fun timedChapter(s: BookSession, book: AudioBook, chapter: Int): TimedChapter? {
        synchronized(timed) { if (timed.containsKey(chapter)) return timed[chapter] }
        val cues = ArrayList<Cue>()
        for (i in map.indices) {
            if (map[i] != chapter) continue
            val section = book.sections[i]
            for (c in book.cues.getOrNull(section.file).orEmpty()) if (c.start >= section.start - 0.05 && c.start < section.end) {
                fun g(t: Double) = book.global(section.file, t)
                cues += Cue(g(c.start), g(c.end), c.text, c.words.map { TimedWord(g(it.start), it.chars) })
            }
        }
        val letters = if (cues.isEmpty()) null else runCatching { s.spoken?.text(chapter)?.letters }.getOrNull()
        val made = letters?.let { TimedChapter(cues.sortedBy { it.start }, it) }
        synchronized(timed) { timed[chapter] = made }
        return made
    }

    // ---------------------------------------------------------------- seguire quello che si sente

    private fun follow() {
        if (ticker?.isActive == true) return
        ticker = app.scope.launch {
            while (isActive && narrator != null) {
                tick()
                delay(TICK)
            }
        }
    }

    private fun tick() {
        val s = session ?: return
        when (narrator) {
            Narrator.VOICE -> tickVoice(s)
            Narrator.AUDIO -> tickAudio(s)
            null -> Unit
        }
    }

    private fun tickVoice(s: BookSession) {
        val speech = app.speech
        val state = speech.state.value
        playing = state.playing
        waiting = state.waiting
        position = speech.position()
        duration = state.duration
        speed = state.speed
        sleep = when (speech.sleeping) {
            Sleep.QUARTER -> BookSleep.QUARTER
            Sleep.HALF -> BookSleep.HALF
            Sleep.PAGE -> BookSleep.CHAPTER
            else -> BookSleep.OFF
        }
        val spoken = s.spoken ?: return
        if (speech.document !== spoken) return
        val section = speech.paragraphs?.firstOrNull()?.page ?: return
        val text = spoken.ready(section) ?: return
        val here = speech.here() ?: return
        val letter = text.letterOf(here.place)
        if (letter != null && speech.started) s.heard(BookPlace(section, text.fraction(letter)), text.sentenceText(here.place))
        val word = speech.word?.takeIf { !it.isEmpty() }?.let { text.range(speech.paragraph, it) }
        show(s, section, text.sentence(here.place), word)
    }

    private fun tickAudio(s: BookSession) {
        val book = mapped ?: return
        val state = app.fileAudio.state.value
        playing = state.playing
        waiting = false
        speed = state.speed
        val file = book.files.indexOfFirst { it.path == state.file?.path }
        if (file < 0) return
        val seconds = app.fileAudio.position()
        val index = book.sectionAt(file, seconds)
        val section = book.sections[index]
        position = (seconds - section.start).coerceAtLeast(0.0)
        duration = section.length
        if (sleep == BookSleep.CHAPTER && sleepSection >= 0 && index != sleepSection && playing) {
            app.fileAudio.pause()
            chooseSleep(BookSleep.OFF)
        }
        if (sleep != BookSleep.CHAPTER && sleep != BookSleep.OFF && state.sleepAt == null) sleep = BookSleep.OFF
        if (s.info?.text != true) {
            s.heard(BookPlace(index, if (duration > 0) position / duration else 0.0, true))
            return
        }
        val chapter = map.getOrElse(index) { -1 }
        if (chapter < 0) return show(s, -1, null, null)
        val timedText = synchronized(timed) { timed[chapter] }
        if (timedText == null && synchronized(timed) { !timed.containsKey(chapter) } && timing.add(chapter)) {
            app.scope.launch(Dispatchers.IO) { timedChapter(s, book, chapter) }
        }
        val global = book.global(file, seconds)
        if (timedText != null && timedText.recognized > 0) {
            val cue = Timings.current(timedText.cues, global)
            val sentence = timedText.sentences.getOrNull(cue)
            if (sentence != null) s.heard(BookPlace(chapter, Fractions.of(sentence.first, timedText.count)), timedText.cues[cue].text)
            show(s, chapter, sentence, if (sentence == null) null else timedText.word(cue, global))
            return
        }
        // senza tempi: dentro il capitolo si sa solo quanto tempo è passato
        val mine = map.indices.filter { map[it] == chapter }
        val total = mine.sumOf { book.sections[it].length }
        val before = mine.takeWhile { it != index }.sumOf { book.sections[it].length }
        s.heard(BookPlace(chapter, if (total > 0) ((before + position) / total).coerceIn(0.0, 1.0) else 0.0, true))
        show(s, -1, null, null)
    }

    private fun show(s: BookSession, part: Int, sentence: IntRange?, word: IntRange?) {
        val now = "$part $sentence $word $playing"
        if (now == shown) return
        shown = now
        s.mark(part, sentence, word, playing)
    }

    /** La pagina si è ricaricata (rotazione, tema): il segno va rimesso. */
    fun redraw() {
        shown = null
    }

    // ---------------------------------------------------------------- comandi

    fun toggle() = when (narrator) {
        Narrator.VOICE -> app.speech.toggle()
        Narrator.AUDIO -> app.fileAudio.toggle()
        null -> Unit
    }

    fun skip(seconds: Double) = when (narrator) {
        Narrator.VOICE -> app.speech.skip(seconds)
        Narrator.AUDIO -> app.fileAudio.skip(seconds)
        null -> Unit
    }

    /** Al secondo [seconds] della parte che si sente. */
    fun seek(seconds: Double) {
        when (narrator) {
            Narrator.VOICE -> app.speech.seek(seconds)
            Narrator.AUDIO -> {
                val book = mapped ?: return
                val state = app.fileAudio.state.value
                val file = book.files.indexOfFirst { it.path == state.file?.path }.takeIf { it >= 0 } ?: return
                app.fileAudio.seek(book.sections[book.sectionAt(file, app.fileAudio.position())].start + seconds)
            }
            null -> Unit
        }
    }

    fun chooseSpeed(value: Float) {
        speed = value
        app.speech.setSpeed(value)
        app.fileAudio.setSpeed(value)
    }

    fun chooseSleep(choice: BookSleep) {
        sleep = choice
        when (narrator) {
            Narrator.VOICE -> app.speech.setTimer(when (choice) {
                BookSleep.OFF -> Sleep.OFF
                BookSleep.QUARTER -> Sleep.QUARTER
                BookSleep.HALF -> Sleep.HALF
                BookSleep.CHAPTER -> Sleep.PAGE
            })
            Narrator.AUDIO -> {
                app.fileAudio.sleepIn(choice.minutes.takeIf { it > 0 })
                val book = mapped
                val state = app.fileAudio.state.value
                val file = book?.files?.indexOfFirst { it.path == state.file?.path } ?: -1
                sleepSection = if (choice == BookSleep.CHAPTER && book != null && file >= 0) book.sectionAt(file, app.fileAudio.position()) else -1
            }
            null -> Unit
        }
    }

    /** Si passa all'altro narratore dal punto a cui si è. */
    fun switch(s: BookSession, to: Narrator) {
        if (to == narrator) return
        val from = s.place
        if (to == Narrator.VOICE && from.byTime && from.at > 0.02) say(UiText(R.string.books_from_chapter_start))
        start(s, to, from)
    }

    /** Una frase toccata: si riparte da lì. */
    fun tapped(s: BookSession, at: BookPlace) {
        if (session !== s || narrator == null) return
        when (narrator) {
            Narrator.VOICE -> {
                val text = s.spoken?.ready(at.chapter)
                val place = text?.sentenceAt(text.letter(at.at))
                if (text == null || place == null) return start(s, Narrator.VOICE, at)
                app.speech.jump(Mark(place, at.chapter))
                if (!app.speech.state.value.playing) app.speech.play()
            }
            Narrator.AUDIO -> {
                val book = mapped ?: return
                // di un capitolo non ancora sentito i tempi si leggono adesso, fuori dal thread principale
                if (book.timed && synchronized(timed) { !timed.containsKey(at.chapter) }) return start(s, Narrator.AUDIO, at)
                val chapter = synchronized(timed) { timed[at.chapter] }
                if (chapter == null || chapter.recognized == 0) return say(UiText(R.string.books_by_chapter))
                val cue = chapter.cueAt(Fractions.letter(at.at, chapter.count)).takeIf { it >= 0 } ?: return
                val (file, seconds) = place(book, chapter.cues[cue].start)
                app.fileAudio.goTo(file, seconds)
                if (!app.fileAudio.state.value.playing) app.fileAudio.toggle()
            }
            null -> Unit
        }
    }

    private fun closeAudio() {
        if (mapped?.files?.map { it.path } == app.fileAudio.state.value.queue.map { it.path }) app.fileAudio.close()
    }

    /** Si smette di ascoltare: si esce dal libro. */
    fun stop() {
        val s = session ?: return
        ticker?.cancel()
        ticker = null
        when (narrator) {
            Narrator.VOICE -> if (app.speech.document === s.spoken) app.speech.stop()
            Narrator.AUDIO -> closeAudio()
            null -> Unit
        }
        s.mark(-1, null, null, false)
        narrator = null
        playing = false
        shown = null
        mapped = null
        sleep = BookSleep.OFF
        sleepSection = -1
        session = null
    }

    private companion object {
        const val TICK = 200L
        const val WAIT = 20_000L
    }
}
