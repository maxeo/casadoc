package net.maxeo.casadoc.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InstalledAppTest {
    private val day = 86_400_000L
    private val now = 1000 * day

    private fun app(installed: Long, opened: Long?, system: Boolean = false, known: Boolean = true) =
        InstalledApp("a.b", "App", "1", system, true, emptyList(), installed, installed, if (known) AppUsage(10, 20, 5, opened) else null)

    @Test fun findsTheAppsNobodyOpens() {
        assertTrue(app(now - 400 * day, now - 31 * day).unused(now))
        assertTrue(app(now - 400 * day, null).unused(now))
        assertFalse(app(now - 400 * day, now - 29 * day).unused(now))
        assertFalse(app(now - 400 * day, now - 31 * day).unused(now, 60))
        // appena installata: non ha ancora avuto il tempo
        assertFalse(app(now - 2 * day, null).unused(now))
        assertFalse(app(now - 400 * day, null, system = true).unused(now))
        assertFalse(app(now - 400 * day, null, known = false).unused(now))
    }

    @Test fun sizeCountsTheDataWhenKnown() {
        assertEquals(30, app(0, null).size)
        assertEquals(0, app(0, null, known = false).size)
    }

    private fun weighed(usage: AppUsage?) = InstalledApp("a.b", "App", "1", false, true, emptyList(), 0, 0, usage)

    @Test fun thePartsAddUpToTheTotal() {
        // la seconda ha più cache che dati, della terza non si sa niente
        val all = listOf(weighed(AppUsage(100, 50, 20, null)), weighed(AppUsage(10, 5, 8, null)), weighed(null))
        val s = AppSpace.of(all)!!
        assertEquals(listOf(110L, 30L, 25L), listOf(s.code, s.data, s.cache))
        assertEquals(all.sumOf { it.size }, s.code + s.data + s.cache)
        assertNull(AppSpace.of(listOf(weighed(null))))
        assertNull(AppSpace.of(emptyList()))
        // Android può dare anche un numero sotto zero
        assertEquals(0, AppUsage(1, -5, 3, null).let { it.own + it.cache })
    }

    @Test fun appsBuiltIntoAndroidDoNotFillTheStorage() {
        // quella del test sta fuori da /data, come le app di serie
        val apk = File.createTempFile("app", ".apk").apply { writeBytes(ByteArray(50)); deleteOnExit() }
        fun app(usage: AppUsage?) = InstalledApp("a.b", "App", "1", true, true, listOf(apk), 0, 0, usage)
        assertEquals(listOf(50L, 50L, 0L), app(null).let { listOf(it.size, it.builtIn, it.stored) })
        val all = listOf(app(null), app(AppUsage(8, 20, 5, null)))
        assertEquals(28, all.sumOf { it.stored })
        assertEquals(28, AppSpace.of(all) { it.stored }!!.let { it.code + it.data + it.cache })
    }

    @Test fun cacheSaysHowMuchGoesAtOnce() {
        val before = AppCache.of(listOf(weighed(AppUsage(1, 50, 40, null, 30)), weighed(AppUsage(1, 5, 5, null, 9)), weighed(null)))!!
        assertEquals(45, before.size)
        assertEquals(35L, before.shared)
        // conta solo quella che Android svuota: l'altra intanto può crescere
        assertEquals(33, before.freed(AppCache(60, 2)))
        assertEquals(0, before.freed(AppCache(60, 50)))
        // prima di Android 12 si confronta tutta
        assertNull(AppCache.of(listOf(weighed(AppUsage(1, 50, 40, null))))!!.shared)
        assertEquals(15, AppCache(40, null).freed(AppCache(25, null)))
        assertNull(AppCache.of(listOf(weighed(null))))
    }
}
