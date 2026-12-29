package net.maxeo.casadoc.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// Il registro accetta solo eventi predefiniti. Il testo segue la lingua di chi lo legge.
internal enum class LogEvent(val label: Int) {
    ANR(R.string.dev_event_anr),
    AUDIO_READ(R.string.dev_event_audio_read),
    AUDIO_SAVE(R.string.dev_event_audio_save),
    BOOK_OPEN(R.string.dev_event_book_open),
    BOOK_SHELF(R.string.dev_event_book_shelf),
    FOLDER_WATCH(R.string.dev_event_folder_watch),
    CONNECTED(R.string.dev_event_connected),
    CONNECTION(R.string.dev_event_connection),
    CONNECTION_SAVE(R.string.dev_event_connection_save),
    CONVERTED(R.string.dev_event_converted),
    CONVERSION(R.string.dev_event_conversion),
    BACKUP(R.string.dev_event_backup),
    BACKUP_CLEANUP(R.string.dev_event_backup_cleanup),
    SEEK_COPY(R.string.dev_event_seek_copy),
    JAVASCRIPT(R.string.dev_event_javascript),
    FILE_IO(R.string.dev_event_file_io),
    LOW_MEMORY(R.string.dev_event_low_memory),
    NATIVE_CRASH(R.string.dev_event_native_crash),
    REMOTE(R.string.dev_event_remote),
    PAGE(R.string.dev_event_page),
    PAUSE(R.string.dev_event_pause),
    RECORDER(R.string.dev_event_recorder),
    RECORDER_START(R.string.dev_event_recorder_start),
    RECORDING_RECOVER(R.string.dev_event_recording_recover),
    RECORDING_SAVE(R.string.dev_event_recording_save),
    AUTHENTICATION(R.string.dev_event_authentication),
    EXPORT_FOREGROUND(R.string.dev_event_export_foreground),
    FILES_START(R.string.dev_event_files_start),
    FILES_FOREGROUND(R.string.dev_event_files_foreground),
    EXPORT_START(R.string.dev_event_export_start),
    RECORDING_START(R.string.dev_event_recording_start),
    PLAYBACK_START(R.string.dev_event_playback_start),
    PLAYBACK_FOREGROUND(R.string.dev_event_playback_foreground),
    FOREGROUND(R.string.dev_event_foreground),
    STARTED(R.string.dev_event_started),
    UNCAUGHT(R.string.dev_event_uncaught),
    VIDEO_READ(R.string.dev_event_video_read),
    TRIM(R.string.dev_event_trim),
    TRIM_CHECK(R.string.dev_event_trim_check),
    WEB(R.string.dev_event_web),
    WIDGET(R.string.dev_event_widget),
    SLOW_READ(R.string.dev_event_slow_read),
    SLOW_WRITE(R.string.dev_event_slow_write),
    SLOW_NETWORK(R.string.dev_event_slow_network),
    LEFT_OPEN(R.string.dev_event_left_open)
}

internal enum class Level { CRASH, ERROR, WARNING, INFO }

internal data class Entry(val time: Long, val level: Level, val topic: String, val event: LogEvent, val trace: String = "") {
    val message get() = tr(event.label)

    fun matches(filter: Level?, query: String) =
        (filter == null || level == filter || filter == Level.ERROR && level == Level.CRASH) &&
            (topic.contains(query, true) || message.contains(query, true) || trace.contains(query, true))

    fun encode() = listOf(time, level, topic, event, trace.replace("\n", "\t")).joinToString("\t")

    companion object {
        fun decode(line: String): Entry? {
            val parts = line.split('\t', limit = 5)
            if (parts.size != 5) return null
            return Entry(parts[0].toLongOrNull() ?: return null, Level.entries.find { it.name == parts[1] } ?: return null,
                parts[2], LogEvent.entries.find { it.name == parts[3] } ?: return null, parts[4].replace('\t', '\n'))
        }
    }
}

// Anche cause e soppresse possono contenere dati privati. Non usare toString né il nome del file sorgente.
internal fun safeTrace(error: Throwable): String = buildString {
    val seen = mutableListOf<Throwable>()
    fun visit(e: Throwable, prefix: String) {
        if (seen.size >= 12 || seen.any { it === e } || length >= 16000) return
        seen.add(e)
        appendLine(prefix + e.javaClass.name)
        for (frame in e.stackTrace) {
            if (length >= 16000) break
            appendLine("  at ${frame.className}.${frame.methodName}:${frame.lineNumber}")
        }
        e.cause?.let { visit(it, "Caused by: ") }
        e.suppressed.take(12).forEach { visit(it, "Suppressed: ") }
    }
    visit(error, "")
}.trimEnd()

internal class LogFiles(private val dir: File, private val limit: Int = 1024 * 1024) {
    private val current = File(dir, "current")
    private val previous = File(dir, "previous")

    @Synchronized fun append(entry: Entry) {
        val bytes = (entry.encode() + "\n").toByteArray()
        if (bytes.size > limit) return
        dir.mkdirs()
        if (current.length() + bytes.size > limit) {
            Files.move(current.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        current.appendBytes(bytes)
    }

    @Synchronized fun read() = listOf(previous, current).filter { it.exists() }
        .flatMap { file -> file.useLines { lines -> lines.mapNotNull(Entry::decode).toList() } }
        .asReversed().sortedByDescending { it.time }

    @Synchronized fun size() = current.length() + previous.length()
    @Synchronized fun clear() {
        for (file in listOf(previous, current)) check(file.delete() || !file.exists())
    }
}

/** Il segno di una chiusura improvvisa, per avvisare alla riapertura: lo lascia solo una chiusura scritta nel registro, e vale una volta. */
internal class CrashMark(private val read: () -> Long, private val write: (Long) -> Unit) {
    fun crashed(time: Long) = write(time)

    /** C'è stata una chiusura da dire: il segno si toglie comunque, e col registro spento non si dice niente. */
    fun take(kept: Boolean): Boolean {
        if (read() == 0L) return false
        write(0)
        return kept
    }
}

internal object AppLog {
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(128),
        { task -> Thread(task, "CasaDoc-log") }, ThreadPoolExecutor.DiscardPolicy())
    private lateinit var files: LogFiles
    // interna per le prove, che ne usano una finta
    internal lateinit var preferences: android.content.SharedPreferences

    // la quiete dopo il controllo delle uscite precedenti, che può lasciare il segno di una chiusura
    private val ready = CountDownLatch(1)
    private lateinit var mark: CrashMark

    /** Il registro si scrive: l'interruttore che vedono tutti. Spento, le righe già scritte restano finché non si svuota. */
    internal fun kept() = preferences.getBoolean("keep", true)
    internal fun keep(on: Boolean) = preferences.edit().putBoolean("keep", on).apply()

    /** Il tipo scelto nelle opzioni sviluppatore, a registro acceso. */
    internal fun wanted(level: Level) = preferences.getBoolean(level.name, level != Level.INFO)
    internal fun enabled(level: Level) = kept() && wanted(level)
    internal fun enable(level: Level, on: Boolean) = preferences.edit().putBoolean(level.name, on).apply()
    internal fun read() = runCatching { files.read() }.getOrDefault(emptyList())
    internal fun size() = runCatching { files.size() }.getOrDefault(0L)
    internal fun clear() = runCatching { files.clear() }.isSuccess

    fun start(context: Context) {
        preferences = context.getSharedPreferences("developer", Context.MODE_PRIVATE)
        files = LogFiles(File(context.filesDir, "diagnostics"))
        mark = CrashMark({ preferences.getLong("crashed", 0) }) { preferences.edit().putLong("crashed", it).commit() }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                runCatching {
                    if (enabled(Level.CRASH)) {
                        val time = System.currentTimeMillis()
                        write(Entry(time, Level.CRASH, "CasaDoc", LogEvent.UNCAUGHT, safeTrace(error)))
                        mark.crashed(time)
                    }
                }
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        if (Build.VERSION.SDK_INT >= 30) worker.execute {
            runCatching {
                val last = preferences.getLong("lastExit", 0)
                val exits = context.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(null, 0, 0).filter { it.timestamp > last }.sortedBy { it.timestamp }
                for (exit in exits) {
                    val reason = when (exit.reason) {
                        ApplicationExitInfo.REASON_ANR -> LogEvent.ANR
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> LogEvent.NATIVE_CRASH
                        ApplicationExitInfo.REASON_LOW_MEMORY -> LogEvent.LOW_MEMORY
                        else -> continue
                    }
                    if (enabled(Level.CRASH)) {
                        write(Entry(exit.timestamp, Level.CRASH, "Android", reason))
                        // ANR e memoria finita li decide il sistema: non si avvisa
                        if (reason == LogEvent.NATIVE_CRASH) mark.crashed(exit.timestamp)
                    }
                }
                exits.lastOrNull()?.let { preferences.edit().putLong("lastExit", it.timestamp).commit() }
            }
            ready.countDown()
        } else ready.countDown()
        info("CasaDoc", LogEvent.STARTED)
    }

    /** Alla riapertura: l'app si era chiusa per un errore, e lo si dice una volta sola. Da chiamare fuori dal thread principale. */
    internal fun takeCrash(): Boolean = runCatching {
        ready.await(5, TimeUnit.SECONDS)
        mark.take(kept())
    }.getOrDefault(false)

    // Solo argomenti e messaggi costanti, mai valori forniti dall'utente o dalle librerie.
    fun error(topic: String, message: LogEvent, exception: Throwable? = null) = submit(Level.ERROR, topic, message, exception)
    /** [times]: quante volte è già successo, per chi non annota ogni volta. */
    fun warning(topic: String, message: LogEvent, exception: Throwable? = null, times: Int = 1) = submit(Level.WARNING, topic, message, exception, times)
    fun info(topic: String, message: LogEvent, exception: Throwable? = null) = submit(Level.INFO, topic, message, exception)

    private fun submit(level: Level, topic: String, message: LogEvent, error: Throwable?, times: Int = 1) {
        val time = System.currentTimeMillis()
        runCatching {
            worker.execute {
                runCatching {
                    if (enabled(level)) write(Entry(time, level, topic, message, (if (times > 1) "×$times\n" else "") + error?.let(::safeTrace).orEmpty()))
                }
            }
        }
    }

    private fun write(entry: Entry) {
        val priority = when (entry.level) {
            Level.INFO -> Log.INFO
            Level.WARNING -> Log.WARN
            else -> Log.ERROR
        }
        Log.println(priority, entry.topic, entry.event.name + "\n" + entry.trace)
        files.append(entry)
    }
}
