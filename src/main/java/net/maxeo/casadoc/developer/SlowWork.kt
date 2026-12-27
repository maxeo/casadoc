package net.maxeo.casadoc.developer

import android.os.StrictMode
import android.os.strictmode.DiskReadViolation
import android.os.strictmode.DiskWriteViolation
import android.os.strictmode.NetworkViolation
import android.os.strictmode.Violation
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.util.concurrent.Executors

/** Lo stesso guaio visto tante volte: si annota la prima, la decima, la centesima… */
internal class Repeats(private val limit: Int = 500) {
    private val counts = HashMap<String, Int>()

    /** Quante volte si è visto [key], se adesso è da annotare. */
    fun seen(key: String): Int? {
        if (key !in counts && counts.size >= limit) return null
        val n = (counts[key] ?: 0) + 1
        counts[key] = n
        var step = 1
        while (step < n && step <= Int.MAX_VALUE / 10) step *= 10
        return n.takeIf { it == step }
    }
}

/** Che cosa rende uguali due segnalazioni: il genere, e i primi punti fuori da Android, Java e Kotlin (o i primi in assoluto, se non ce n'è). */
internal fun sameWork(problem: Throwable): String {
    val frames = generateSequence(problem) { it.cause }.take(8).flatMap { it.stackTrace.asSequence() }.toList()
    val own = frames.filter { f -> SYSTEM.none { f.className.startsWith(it) } }.ifEmpty { frames }
    return problem.javaClass.name + own.take(4).joinToString("") { "\n${it.className}.${it.methodName}:${it.lineNumber}" }
}

private val SYSTEM = listOf("android.", "androidx.", "java.", "javax.", "jdk.", "sun.", "kotlin.", "kotlinx.", "libcore.", "dalvik.", "com.android.")

/** Disco e rete usati dal thread principale, e risorse lasciate aperte: StrictMode li dice al registro, senza mai chiudere l'app. */
internal object SlowWork {
    private val writer by lazy { Executors.newSingleThreadExecutor { Thread(it, "CasaDoc-slow") } }
    private val repeats = Repeats()
    private var before: Pair<StrictMode.ThreadPolicy, StrictMode.VmPolicy>? = null

    /** Dal thread principale: è quello che si sorveglia. */
    fun watch(on: Boolean) {
        val (thread, vm) = before ?: (StrictMode.getThreadPolicy() to StrictMode.getVmPolicy()).also { before = it }
        StrictMode.setThreadPolicy(if (!on) thread else StrictMode.ThreadPolicy.Builder(thread).detectDiskReads().detectDiskWrites().detectNetwork().penaltyListener(writer, ::note).build())
        StrictMode.setVmPolicy(if (!on) vm else StrictMode.VmPolicy.Builder(vm).detectLeakedClosableObjects().detectLeakedSqlLiteObjects().penaltyListener(writer, ::note).build())
    }

    private fun note(violation: Violation) {
        val times = repeats.seen(sameWork(violation)) ?: return
        val event = when (violation) {
            is DiskReadViolation -> LogEvent.SLOW_READ
            is DiskWriteViolation -> LogEvent.SLOW_WRITE
            is NetworkViolation -> LogEvent.SLOW_NETWORK
            else -> LogEvent.LEFT_OPEN
        }
        AppLog.warning("StrictMode", event, violation, times)
    }
}
