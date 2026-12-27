package net.maxeo.casadoc.backup

import net.maxeo.casadoc.backup.auto.AutoCopyMade
import net.maxeo.casadoc.backup.auto.AutoEvery
import net.maxeo.casadoc.backup.auto.AutoProblem
import net.maxeo.casadoc.backup.auto.AutoState
import net.maxeo.casadoc.backup.auto.AutoStore
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** Quando tocca a una copia, e quando ricordarla. */
class AutoStateTest {
    @get:Rule val temp = TemporaryFolder()
    private val rome = ZoneId.of("Europe/Rome")
    private fun at(text: String) = ZonedDateTime.parse("$text+00:00").withZoneSameLocal(rome).toInstant().toEpochMilli()
    private val hour = 60 * 60 * 1000L

    @Test fun calendar() {
        assertEquals(at("2027-01-01T17:00:00"), AutoEvery.DAY.after(at("2026-12-31T23:00:00"), rome))
        assertEquals(at("2027-01-07T17:00:00"), AutoEvery.WEEK.after(at("2026-12-31T23:00:00"), rome))
        // febbraio è più corto
        assertEquals(at("2027-02-28T16:00:00"), AutoEvery.MONTH.after(at("2027-01-31T22:00:00"), rome))
        // con l'ora legale resta la stessa ora del giorno
        assertEquals(at("2027-03-28T16:00:00"), AutoEvery.DAY.after(at("2027-03-27T22:00:00"), rome))
    }

    @Test fun next() {
        val now = at("2026-12-27T22:00:00")
        val on = AutoState(on = true)
        assertNull(AutoState().next(now))
        assertEquals("la prima subito", now, on.next(now))
        assertEquals(AutoEvery.WEEK.after(now - hour), on.copy(checked = now - hour).next(now))
        assertEquals("orologio rimesso indietro", now, on.copy(checked = now + 400 * 24 * hour).next(now))
        val failed = on.copy(checked = now - hour).failed(AutoProblem.OFFLINE, now)
        assertEquals("si riprova presto", now + 6 * hour, failed.next(now))
        assertEquals(1, failed.failures)
        assertEquals(2, failed.failed(AutoProblem.FULL, now).failures)
        assertNull("senza la chiave ci si ferma", on.failed(AutoProblem.KEY, now).next(now))
    }

    @Test fun cutShort() {
        val on = AutoState(on = true, checked = 1)
        // staccato dalla corrente: non è un errore
        assertEquals(on, on.cut(late = false, 5))
        val once = on.cut(late = true, 5)
        assertNull(once.problem)
        val twice = once.cut(late = true, 9)
        assertEquals(AutoProblem.TIME, twice.problem)
        assertEquals(9L, twice.tried)
    }

    @Test fun storedAndReadBack() {
        val file = File(temp.root, "backup/auto.json")
        val state = AutoState(true, SavePlace.Remote("nas", listOf(Step("", "NAS"), Step("/a\nb", "a\\b"))), AutoEvery.MONTH, 5, trash = true, metered = true, key = "k", open = false, self = "io",
            made = 1, checked = 2, problem = AutoProblem.FULL, tried = 3, failures = 4, cuts = 1, copies = listOf(AutoCopyMade("p", "/x", "x", 9, "ab", "cd")))
        assertEquals(state, AutoStore(file).update { state })
        assertEquals(state, AutoStore(file).read())
        assertEquals(listOf("auto.json"), file.parentFile!!.list()!!.toList())
        file.writeText("{rotto")
        assertFalse(AutoStore(file).read().on)
    }

    @Test fun reminder() {
        val day = BackupReminder.DAY
        val now = 1000 * day
        fun due(documents: Int = 3, first: Long = now - 8 * day, covered: Long = 0, off: Boolean = false, quiet: Long = 0) = BackupReminder.due(now, documents, first, covered, off, quiet)
        assertTrue(due())
        assertFalse("pochi documenti", due(documents = 2))
        assertFalse("la prima settimana", due(first = now - 6 * day))
        assertFalse("nessun documento visto", due(first = 0))
        assertFalse(due(covered = now - 29 * day))
        assertTrue(due(covered = now - 31 * day))
        assertFalse("spento", due(off = true))
        assertFalse("rimandato", due(quiet = now + day))
        assertTrue(due(quiet = now - day))
    }
}
