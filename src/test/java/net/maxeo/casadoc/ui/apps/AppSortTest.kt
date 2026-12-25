package net.maxeo.casadoc.ui.apps

import net.maxeo.casadoc.apps.AppUsage
import net.maxeo.casadoc.apps.InstalledApp
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSortTest {
    private fun app(id: String, usage: AppUsage?) = InstalledApp(id, id, "1", false, true, emptyList(), 0, 0, usage)

    @Test fun everyMeasureHasItsOrder() {
        val all = listOf(app("a", AppUsage(100, 10, 2, null)), app("b", AppUsage(10, 90, 5, null)), app("c", AppUsage(20, 60, 50, null)), app("d", null))
        fun by(s: AppSort) = all.sortedByDescending(s::sizeOf).joinToString("") { it.id }
        assertEquals("abcd", by(AppSort.SIZE))
        assertEquals("acbd", by(AppSort.CODE))
        assertEquals("bcad", by(AppSort.DATA))
        assertEquals("cbad", by(AppSort.CACHE))
    }

    @Test fun onlyThePartsStayOutOfTheMenu() {
        assertEquals(listOf(AppSort.CODE, AppSort.DATA, AppSort.CACHE), AppSort.entries.filter { it.part })
        assertEquals(listOf(AppSort.UNUSED, AppSort.CODE, AppSort.DATA, AppSort.CACHE), AppSort.entries.filter { it.needsUsage })
    }

    @Test fun archivedAppsStayInTheirOwnFilter() {
        fun app(id: String, system: Boolean = false, enabled: Boolean = true, archived: Long? = null) =
            InstalledApp(id, id, "1", system, enabled, emptyList(), 0, 0, null, archived = archived)
        val all = listOf(app("mine"), app("android", system = true), app("off", system = true, enabled = false), app("away", enabled = false, archived = 5))
        fun by(f: AppFilter) = all.filter { f.shows(it, setOf("mine", "away")) }.map { it.id }
        assertEquals(listOf("mine"), by(AppFilter.MINE))
        assertEquals(listOf("mine"), by(AppFilter.UNUSED))
        assertEquals(listOf("android", "off"), by(AppFilter.SYSTEM))
        assertEquals(listOf("off"), by(AppFilter.DISABLED))
        assertEquals(listOf("away"), by(AppFilter.ARCHIVED))
    }

    @Test fun archivedComesLastAndOnlyWhereAndroidArchives() {
        assertEquals(AppFilter.ARCHIVED, AppFilter.available(true).last())
        assertEquals(AppFilter.entries - AppFilter.ARCHIVED, AppFilter.available(false))
    }
}
