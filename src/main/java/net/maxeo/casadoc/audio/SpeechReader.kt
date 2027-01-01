package net.maxeo.casadoc.audio

import net.maxeo.casadoc.CasadocApp
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Library
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Legge ad alta voce un testo ([SpokenDocument]) con la voce del telefono: un paragrafo per volta, col seguente già in coda, e di un
 * testo in più sezioni una per volta, passando da sé a quella dopo. Usa solo voci installate: quelle in rete manderebbero fuori il testo dei documenti. Come [AudioPlayer] tiene acceso
 * un servizio mentre legge, e i due si fermano a vicenda col focus audio. Si usa dal thread principale.
 */
class SpeechReader(private val context: Context, private val away: Away? = null) : Listening {
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    /** Il testo che si ascolta, e la sezione che se ne ha in mano: [paragraphs] sono i suoi, null finché si legge dal file. */
    var document: SpokenDocument? = null
        private set
    var paragraphs by mutableStateOf<List<Paragraph>?>(null)
        private set

    /** Il paragrafo che si legge, o da cui si riprende; -1 se non c'è un testo. */
    var paragraph by mutableStateOf(-1)
        private set

    /** I caratteri della parola che si sente in [paragraph]; null se la voce non lo dice. */
    var word by mutableStateOf<IntRange?>(null)
        private set

    /** C'è un punto da cui si riprende: si è già ascoltato qualcosa. */
    var started by mutableStateOf(false)
        private set

    /** La voce manca o si è fermata: perché, da mostrare così com'è. */
    var problem by mutableStateOf<UiText?>(null)
        private set

    /** Come [problem], ma anche se non si è ancora chiesto di ascoltare. */
    var missing by mutableStateOf<UiText?>(null)
        private set

    /** Le voci installate per la lingua del testo, dopo che si è preparato tutto. */
    var voices by mutableStateOf<List<Voice>>(emptyList())
        private set
    var voice by mutableStateOf<Voice?>(null)
        private set
    val timer = SleepTimer(SystemClock::elapsedRealtime)

    /** La scelta di [timer], che la schermata deve veder cambiare. */
    var sleeping by mutableStateOf(Sleep.OFF)
        private set

    private val main = Handler(Looper.getMainLooper())
    private val preferences = context.getSharedPreferences("speech", Context.MODE_PRIVATE)
    internal val bookmarks = (context.applicationContext as? CasadocApp)?.bookmarks ?: Bookmarks(File(context.filesDir, "spoken.txt"))
    private var reading: Reading? = null

    /** La sezione di [paragraphs]: cambia insieme a loro. */
    var section = 0
        private set

    // cresce a ogni sezione chiesta; finché [loading] non ci si può muovere
    @Volatile private var opening = 0
    var loading by mutableStateOf(false)
        private set
    private var speech: TextToSpeech? = null
    private var ready = false

    // oltre un certo punto la voce non accelera più: ci pensa lei
    private var fast: FastVoice? = null

    // cresce a ogni ripartenza: le notizie di quello che si è interrotto non contano
    private var turn = 0
    private val said = HashMap<String, Pair<Int, Utterance>>()
    private var queued = -1
    private var resumeAfterFocus = false

    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(::focusChanged).build()

    // cuffie staccate: si ferma, non parte dall'altoparlante
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pause()
    }
    private var listening = false

    private val commands = SpeechSession(context, this, away == null)
    override val session get() = commands.session

    /**
     * Prepara un testo (se non è già quello) senza cominciare a leggerlo, e da qui lo chiude lui. Riparte da dove si era rimasti o,
     * la prima volta, dalla pagina [page], al punto [at] fra 0 e 1.
     */
    fun load(document: SpokenDocument, title: String, page: Int = 0, at: Double = 0.0, start: Mark? = null, play: Boolean = false) {
        val old = this.document
        if (old?.key == document.key) {
            if (old !== document) thread { document.close() }
            start?.let(::jump)
            if (play && !_state.value.playing) play()
            return
        }
        stop()
        document.before?.let { bookmarks.rename(it, document.key) }
        playOnArrive = play
        this.document = document
        _state.value = PlayerState(title = title, speed = preferences.getFloat(SPEED, 1f))
        val saved = (start ?: bookmarks[document.key])?.takeIf { it.section < document.sections }
        started = saved != null
        go(saved?.section ?: document.sectionOf(page), 1, saved?.place, {
            // non c'è niente da dire: si vede quello che c'è
            started = false
            thread {
                val shown = read(document, document.sectionOf(page))
                main.post { if (this.document === document) paragraphs = shown }
            }
        }) {
            if (saved == null) {
                it.toPage(page)
                if (at > 0) it.seek(it.duration * at)
            }
        }
    }

    /** Prende la sezione [to] o, se non c'è niente da dire, la prima che ne ha andando di [by] in [by]; [none] se non ce n'è. */
    private fun go(to: Int, by: Int, place: Place? = null, none: () -> Unit, found: (Reading) -> Unit = {}) {
        val from = document ?: return
        val mine = ++opening
        loading = true
        turn++
        said.clear()
        hush()
        thread {
            var at = to
            var next: Reading? = null
            while (at in 0 until from.sections && mine == opening) {
                next = Reading(read(from, at), place.takeIf { at == to }).takeIf { !it.isEmpty }
                if (next != null) break
                at += by
            }
            val read = next
            val section = at
            main.post {
                // leggendo si è riaperto un testo che intanto si era chiuso
                if (document !== from) thread { from.close() }
                if (mine != opening) return@post
                loading = false
                if (read == null) return@post none()
                found(read)
                arrived(from, section, read)
            }
        }
    }

    private fun arrived(from: SpokenDocument, section: Int, next: Reading) {
        reading = next
        this.section = section
        paragraphs = next.paragraphs
        moved(null)
        _state.value = _state.value.copy(key = from.key, duration = next.duration, subtitle = if (!from.paged) from.name(section) else tr(R.string.audio_reading_aloud))
        if (started) keep()
        if (speech == null) prepare()
        if (_state.value.playing) say()
        else if (playOnArrive) play()
        playOnArrive = false
        commands.publish()
    }

    // il testo si legge in un altro thread: «play» aspetta che arrivi
    private var playOnArrive = false

    // una sezione rovinata non ferma le altre
    private fun read(from: SpokenDocument, section: Int): List<Paragraph> = try {
        from.read(section)
    } catch (e: Exception) {
        emptyList()
    } catch (e: OutOfMemoryError) {
        emptyList()
    } catch (e: StackOverflowError) {
        emptyList()
    }

    override fun position(): Double = reading?.seconds ?: 0.0

    override fun toggle() = if (_state.value.playing || _state.value.waiting) pause() else play()

    fun play() {
        if (reading == null) return
        problem = null
        if (ready) start()
        else {
            _state.value = _state.value.copy(waiting = true)
            if (speech == null) prepare()
        }
    }

    /** Legge dall'inizio di un paragrafo. */
    fun playFrom(paragraph: Int) {
        move { it.moveTo(Place(paragraph)) }
        if (!_state.value.playing) play()
    }

    override fun pause() {
        resumeAfterFocus = false
        halt()
        audio.abandonAudioFocusRequest(focus)
    }

    override fun seek(seconds: Double) = move { it.seek(seconds) }
    override fun skip(seconds: Double) = move { it.skip(seconds) }

    /** L'inizio della frase a cui si è; null se non c'è un testo. */
    fun here(): Mark? = reading?.let { r -> Mark(Reading(r.paragraphs, r.place).also { it.toSentence() }.place, section) }

    /** Alla frase dopo o a quella prima, anche nella sezione accanto. */
    fun sentence(by: Int) {
        val was = reading?.place ?: return
        move { it.sentence(by) }
        if (reading?.place == was) beside(by) { if (by < 0) it.seek(it.duration) }
    }

    /** All'inizio della pagina dopo o di quella prima. */
    fun page(by: Int) {
        val from = document ?: return
        val last = if (by < 0) section == 0 else section == from.sections - 1
        when {
            !from.paged -> if (by < 0 && last) move { it.page(by) } else beside(by) { }
            last || reading?.isLast(by) != true -> move { it.page(by) }
            // indietro si va all'ultima pagina con del testo del gruppo prima
            else -> beside(by) { r -> if (by < 0) r.paragraphs.lastOrNull { !it.silent }?.let { r.toPage(it.page) } }
        }
    }

    /** Legge dal punto [mark], anche se era ferma. */
    fun playFrom(mark: Mark) {
        jump(mark)
        if (!_state.value.playing) play()
    }

    /** Al punto [mark], anche in un'altra sezione: chi ha già il suo segno (il lettore di libri) dice da dove si riprende. */
    fun jump(mark: Mark) {
        val from = document ?: return
        if (mark.section !in 0 until from.sections) return
        started = true
        if (mark.section == section && reading != null) move { it.moveTo(mark.place) }
        else go(mark.section, 1, mark.place, none = ::back) { }
    }

    /** Sposta da dove si comincerà, se non si è ancora ascoltato niente: non è un punto da ricordare. */
    fun aim(place: Place) {
        if (started || loading) return
        reading?.moveTo(place)
        moved(null)
    }

    /** All'inizio della pagina [page], o della prima dopo che abbia del testo. */
    fun toPage(page: Int) {
        val from = document ?: return
        val by = from.sectionOf(page) - section
        if (from.paged && by == 0) move { it.toPage(page) } else beside(by) { if (from.paged) it.toPage(page) }
    }

    private fun beside(by: Int, found: (Reading) -> Unit) {
        val from = document ?: return
        if (loading || by == 0 || section + by !in 0 until from.sections) return
        started = true
        go(section + by, if (by < 0) -1 else 1, none = ::back, found = found)
    }

    // di là non c'era niente da dire: si resta dov'eravamo
    private fun back() {
        if (_state.value.playing) say()
    }

    private fun move(change: (Reading) -> Unit) {
        val r = reading ?: return
        if (loading) return
        change(r)
        moved(null)
        started = true
        keep()
        if (_state.value.playing) say()
        commands.publish()
    }

    override fun setSpeed(speed: Float) {
        _state.value = _state.value.copy(speed = speed)
        preferences.edit().putFloat(SPEED, speed).apply()
        if (_state.value.playing) say()
        commands.publish()
    }

    fun choose(voice: Voice) {
        this.voice = voice
        preferences.edit().putString(VOICE + voice.locale.language, voice.name).apply()
        speech?.voice = voice
        if (_state.value.playing) say()
    }

    fun setTimer(choice: Sleep) {
        arm(choice)
        timer.left?.let { main.postDelayed(sleep, it) }
        // il paragrafo già in coda può essere della pagina dopo
        if (_state.value.playing) say()
    }

    private val sleep = Runnable {
        arm(Sleep.OFF)
        pause()
    }

    private fun arm(choice: Sleep) {
        main.removeCallbacks(sleep)
        timer.set(choice)
        sleeping = choice
    }

    /** Se si sta leggendo uno di quei file, che entrano in cassaforte, smette e non ne tiene il segno. */
    fun forget(paths: Set<String>) {
        val key = document?.takeIf { Library.sameOwner(it.file?.path, paths) }?.key ?: return
        // fermandosi lo scriverebbe
        stop()
        bookmarks[key] = null
    }

    /** Toglie il testo (si esce dal documento). */
    override fun stop() {
        val old = document ?: return
        opening++
        loading = false
        pause()
        arm(Sleep.OFF)
        main.removeCallbacksAndMessages(null)
        speech?.shutdown()
        speech = null
        fast?.stop()
        fast = null
        ready = false
        reading = null
        document = null
        // può essere ancora in corso la lettura di una sezione: chiudere aspetta che finisca
        thread { old.close() }
        paragraphs = null
        section = 0
        started = false
        paragraph = -1
        word = null
        problem = null
        missing = null
        voices = emptyList()
        voice = null
        _state.value = PlayerState(speed = _state.value.speed)
        commands.end()
    }

    // ---------------------------------------------------------------- voce

    private fun prepare() {
        val shown = paragraphs ?: return
        var mine: TextToSpeech? = null
        mine = TextToSpeech(context.applicationContext) { status ->
            // la risposta può arrivare prima che il costruttore finisca, o quando il testo non c'è più
            main.post {
                if (speech !== mine) return@post
                if (status != TextToSpeech.SUCCESS) return@post fail(UiText(R.string.audio_no_voice))
                thread {
                    // riconoscere la lingua può metterci un po'
                    val languages = Voices.languages(context, document?.language, shown)
                    main.post { if (speech === mine) speak(languages) }
                }
            }
        }
        speech = mine
    }

    private fun speak(languages: List<Locale>) {
        val s = speech ?: return
        val (language, usual, fit) = languages.map { Voices.of(s, it) }.let { all -> all.firstOrNull { it.installed.isNotEmpty() } ?: all.last() }
        val chosen = preferences.getString(VOICE + language.language, null)
        val best = fit.firstOrNull { it.name == chosen } ?: fit.firstOrNull { it.name == usual?.name } ?: fit.maxByOrNull { it.quality }
            ?: return fail(UiText(R.string.audio_no_voice_for, language.getDisplayLanguage(Formats.locale)))
        missing = null
        voices = fit
        voice = best
        s.voice = best
        s.setAudioAttributes(attributes)
        val news = object : UtteranceProgressListener() {
            override fun onStart(id: String) = on(id) { p, _ -> begun(p) }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) = on(id) { p, u ->
                val shown = u.shown(start, end)
                reading?.moveTo(Place(p, shown.first))
                moved(shown)
            }
            override fun onDone(id: String) = on(id) { p, _ -> if (p == queued) ended() }
            @Deprecated("Vuole l'altra, ma va scritta") override fun onError(id: String) = onError(id, TextToSpeech.ERROR)
            override fun onError(id: String, code: Int) = on(id) { _, _ -> fail(SpeechExport.VOICE_STOPPED) }
        }
        val quick = FastVoice(context, attributes, news)
        fast?.stop()
        fast = quick
        // quello che la voce scrive nei file per andare più veloce non si sente ancora: le sue notizie arrivano da [quick]
        s.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) = news.onStart(id)
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) {
                if (!quick.range(id, start, end, frame)) news.onRangeStart(id, start, end, frame)
            }
            override fun onDone(id: String) {
                if (!quick.done(id)) news.onDone(id)
            }
            @Deprecated("Vuole l'altra, ma va scritta") override fun onError(id: String) = onError(id, TextToSpeech.ERROR)
            override fun onError(id: String, code: Int) {
                if (!quick.failed(id)) news.onError(id, code)
            }
        })
        ready = true
        if (_state.value.waiting) start()
    }

    private fun on(id: String, block: (Int, Utterance) -> Unit) {
        main.post { if (id == FastVoice.ERROR && _state.value.playing) fail(SpeechExport.VOICE_STOPPED) else said[id]?.let { (p, u) -> block(p, u) } }
    }

    private fun start() {
        _state.value = _state.value.copy(waiting = false)
        if (away?.mayPlay?.invoke() == false || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        resumeAfterFocus = false
        started = true
        reading?.toSentence()
        if (!listening) {
            ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
            listening = true
        }
        _state.value = _state.value.copy(playing = true)
        say()
        commands.publish()
        if (away == null && _state.value.playing) PlaybackService.start(context, SpeechService::class.java)
    }

    /** Dal punto a cui si è, buttando quello che era in coda. */
    private fun say() {
        if (loading) return
        val place = reading?.place ?: return
        turn++
        said.clear()
        speech?.setSpeechRate(Stretch.engine(_state.value.speed))
        if (add(place, TextToSpeech.QUEUE_FLUSH)) addNext()
    }

    private fun add(place: Place, mode: Int): Boolean {
        val words = SpokenText.say(reading!!.paragraphs[place.paragraph].text, place.offset)
        val id = "$turn-${place.paragraph}"
        said[id] = place.paragraph to words
        queued = place.paragraph
        val s = speech
        val rest = Stretch.rest(_state.value.speed)
        if (mode == TextToSpeech.QUEUE_FLUSH) hush()
        if (s != null && (if (rest > 1) fast?.speak(s, words.text, id, rest) else s.speak(words.text, mode, null, id)) == TextToSpeech.SUCCESS) return true
        fail(SpeechExport.VOICE_STOPPED)
        return false
    }

    // il paragrafo dopo quello che si sta leggendo: così fra i due non c'è un buco
    private fun addNext() {
        val r = reading ?: return
        val next = r.after(queued) ?: return
        if (!timer.stops(r.paragraphs[queued].page, r.paragraphs[next].page)) add(Place(next), TextToSpeech.QUEUE_ADD)
    }

    private fun begun(p: Int) {
        val r = reading ?: return
        if (p == r.place.paragraph) return
        r.moveTo(Place(p))
        moved(null)
        keep()
        if (p == queued) addNext()
        commands.publish()
    }

    // finito l'ultimo paragrafo in coda: o la sezione, o la pagina se si è chiesto di fermarsi lì
    private fun ended() {
        val r = reading ?: return
        val next = r.after(queued)
        val stopping = next != null || timer.choice == Sleep.END
        if (stopping) {
            arm(Sleep.OFF)
            pause()
        }
        if (next != null) {
            r.moveTo(Place(next))
            moved(null)
            keep()
        } else if (section + 1 < document!!.sections) go(section + 1, 1, none = ::finished)
        else finished()
    }

    // il testo è finito: la prossima volta si ricomincia
    private fun finished() {
        val from = document ?: return
        arm(Sleep.OFF)
        pause()
        bookmarks[from.key] = null
        started = false
        if (section > 0) return go(0, 1, none = {})
        reading?.let { it.moveTo(Place(it.after(-1) ?: 0)) }
        moved(null)
        commands.publish()
    }

    private fun hush() {
        speech?.stop()
        fast?.stop()
    }

    private fun moved(word: IntRange?) {
        paragraph = reading?.place?.paragraph ?: -1
        this.word = word
    }

    private fun keep() = _state.value.key?.let { bookmarks[it] = reading?.let { r -> Mark(r.place, section) } }

    private fun halt() {
        val was = _state.value.playing
        turn++
        said.clear()
        hush()
        if (listening) {
            context.unregisterReceiver(noisy)
            listening = false
        }
        _state.value = _state.value.copy(playing = false, waiting = false)
        if (was) keep()
        commands.publish()
    }

    private fun fail(message: UiText) {
        missing = message
        // chi non ha chiesto di ascoltare non deve sapere che la voce manca
        if (_state.value.playing || _state.value.waiting) problem = message
        pause()
        ready = false
        speech?.shutdown()
        speech = null
        fast?.stop()
        fast = null
    }

    private fun focusChanged(change: Int) = when (change) {
        AudioManager.AUDIOFOCUS_GAIN -> if (resumeAfterFocus) play() else Unit
        AudioManager.AUDIOFOCUS_LOSS -> pause()
        // una telefonata o un avviso: si riprende da soli quando finisce
        else -> if (_state.value.playing) {
            halt()
            resumeAfterFocus = true
        } else Unit
    }

    override val outside = (context.applicationContext as CasadocApp).let { app ->
        OutsideGate({ app.lock.engaged }) { val file = document?.file; withContext(Dispatchers.IO) { app.lock.isLocked(file) } }
            .also { it.follow(away?.scope ?: app.scope, state.map { s -> s.key }, app.revision, commands::publish) }
    }

    private companion object {
        const val SPEED = "speed"
        const val VOICE = "voice."
    }
}
