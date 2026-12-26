package net.maxeo.casadoc.log

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import java.net.URLDecoder
import java.util.TimeZone

class ProblemReportTest {
    private val device = ReportDevice("0.4.9", 14, "15", 35, "Prova Telefono")
    private val hard = "Riga uno\nè à ü & # ? = + % / 😀👨‍👩‍👧 `x` ```fine``` \t fine"

    private fun query(url: String, name: String) =
        URLDecoder.decode(url.substringAfter("?").split('&').first { it.startsWith("$name=") }.substringAfter('='), "UTF-8")

    @Test fun codificaTestiDifficili() {
        val encoded = ProblemReport.encode(hard)
        assertTrue(encoded.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it in "-._~%" })
        assertEquals(hard, URLDecoder.decode(encoded, "UTF-8"))
        val report = ProblemReport.build(device, hard, listOf("a & b", "#1 `c`"), fits = ProblemReport::fitsUrl)
        val url = ProblemReport.url(report)
        assertTrue(url.startsWith("https://github.com/maxeo/casadoc/issues/new?title="))
        // il corpo torna intero, a capo, accenti ed emoji compresi
        assertEquals(report.body, query(url, "body"))
        assertEquals(report.title, query(url, "title"))
        assertTrue(report.title.startsWith("CasaDoc 0.4.9: Riga uno"))
    }

    @Test fun indirizzoSottoIlLimiteARigheIntere() {
        val log = (1..400).map { "riga $it con è e 😀 e una traccia lunga ".repeat(3) + it }
        val report = ProblemReport.build(device, hard, log, fits = ProblemReport::fitsUrl)
        val url = ProblemReport.url(report)
        assertTrue(url.length <= ProblemReport.URL_LIMIT)
        assertTrue(report.left > 0)
        assertTrue(report.body.contains("${report.left} lines left out"))
        // restano le prime righe, intere, e se ne aggiunge una non ci sta più
        val block = report.body.substringAfter("```\n").substringBefore("\n```")
        assertEquals(log.take(log.size - report.left), block.lines())
        val more = ProblemReport.build(device, hard, log, upTo = log.size - report.left + 1) { true }
        assertFalse(ProblemReport.fitsUrl(more))
    }

    @Test fun descrizioneTroppoLungaSiAccorcia() {
        val report = ProblemReport.build(device, "😀".repeat(3000), listOf("riga"), fits = ProblemReport::fitsUrl)
        assertTrue(ProblemReport.fitsUrl(report))
        assertEquals(1, report.left)
        assertTrue(report.body.contains("😀…"))
    }

    @Test fun ilBloccoNonSiChiude() {
        val log = listOf("prima ```", "````", "dopo `` e `")
        val body = ProblemReport.build(device, "", log) { true }.body
        val fence = ProblemReport.fence(log.joinToString("\n"))
        assertEquals("`````", fence)
        val inside = body.substringAfter("$fence\n").substringBefore("\n$fence\n")
        assertEquals(log.joinToString("\n"), inside)
        assertFalse(inside.lines().any { it.trim().startsWith(fence) })
        assertEquals("```", ProblemReport.fence("niente apici"))
    }

    @Test fun senzaRegistro() {
        val report = ProblemReport.build(device, "", null) { true }
        assertTrue(report.body.contains("_Not included._"))
        assertFalse(report.body.contains("```"))
        assertTrue(report.body.contains("_Not described._"))
        assertEquals("CasaDoc 0.4.9: problem report", report.title)
    }

    @Test fun primaChiusureEdErrori() {
        val utc = TimeZone.getTimeZone("UTC")
        val lines = ProblemReport.lines(listOf(
            Entry(3000, Level.INFO, "CasaDoc", LogEvent.STARTED),
            Entry(1000, Level.CRASH, "CasaDoc", LogEvent.UNCAUGHT, "java.lang.IllegalStateException\n  at a.B.c:1"),
            Entry(2000, Level.ERROR, "Audio", LogEvent.AUDIO_READ),
            Entry(4000, Level.WARNING, "Video", LogEvent.VIDEO_READ),
        ), utc)
        assertEquals(listOf(
            "1970-01-01 00:00:02 ERROR Audio AUDIO_READ",
            "1970-01-01 00:00:01 CRASH CasaDoc UNCAUGHT",
            "java.lang.IllegalStateException",
            "  at a.B.c:1",
            "1970-01-01 00:00:04 WARNING Video VIDEO_READ",
            "1970-01-01 00:00:03 INFO CasaDoc STARTED",
        ), lines)
    }

    @Test fun avvisoDopoLaChiusuraUnaVoltaSola() {
        var saved = 0L
        val mark = CrashMark({ saved }) { saved = it }
        assertFalse(mark.take(true))
        mark.crashed(123)
        assertTrue(mark.take(true))
        assertFalse(mark.take(true))
        // col registro spento non si dice, e il segno non resta per dopo
        mark.crashed(456)
        assertFalse(mark.take(false))
        assertFalse(mark.take(true))
    }

    @Test fun registroSpentoNonScrive() {
        AppLog.preferences = Preferences()
        assertTrue(AppLog.kept())
        assertTrue(AppLog.enabled(Level.CRASH))
        assertFalse(AppLog.enabled(Level.INFO))
        AppLog.keep(false)
        for (level in Level.entries) assertFalse(AppLog.enabled(level))
        // le scelte per tipo restano com'erano, per quando si riaccende
        assertTrue(AppLog.wanted(Level.ERROR))
        AppLog.keep(true)
        assertTrue(AppLog.enabled(Level.ERROR))
    }

    /** Le preferenze in memoria, quanto basta al registro. */
    private class Preferences : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll() = values
        override fun getString(key: String, defValue: String?) = values[key] as String? ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String, defValue: Int) = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long) = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float) = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = values[key] as Boolean? ?: defValue
        override fun contains(key: String) = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = also { values[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = this
            override fun putInt(key: String, value: Int) = also { values[key] = value }
            override fun putLong(key: String, value: Long) = also { values[key] = value }
            override fun putFloat(key: String, value: Float) = also { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { values[key] = value }
            override fun remove(key: String) = also { values.remove(key) }
            override fun clear() = also { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }
}
