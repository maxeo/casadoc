package net.maxeo.casadoc.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

class CreationDatesTest {
    private fun millis(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private class Item(val name: String, val date: Long?)

    private fun order(descending: Boolean, items: List<Item>) = items.sortedWith(byDate(descending, Item::date, compareBy { it.name })).map { it.name }

    @Test fun senzaDataInFondoInTuttiEDueIVersi() {
        val items = listOf(Item("c", null), Item("vecchio", 1), Item("a", null), Item("nuovo", 3), Item("medio", 2), Item("b", null))
        assertEquals(listOf("vecchio", "medio", "nuovo", "a", "b", "c"), order(false, items))
        assertEquals(listOf("nuovo", "medio", "vecchio", "a", "b", "c"), order(true, items))
        // a parità di data decide il nome
        assertEquals(listOf("x", "y"), order(true, listOf(Item("y", 5), Item("x", 5))))
    }

    @Test fun iFileSenzaDataStannoInFondoAncheConLeCartellePrima() {
        fun entry(name: String, created: Long, folder: Boolean = false) = FileEntry(File(name), folder, 0, 100, created = created)
        val all = listOf(entry("z.txt", FileEntry.UNKNOWN), entry("b.jpg", 2), entry("Cartella", FileEntry.UNKNOWN, true), entry("a.jpg", 1), entry("m.txt", 0))
        fun names(descending: Boolean) = FileList.sort(all, SortOrder(SortBy.CREATED, descending)).map { it.name }
        assertEquals(listOf("Cartella", "a.jpg", "b.jpg", "m.txt", "z.txt"), names(false))
        assertEquals(listOf("Cartella", "b.jpg", "a.jpg", "m.txt", "z.txt"), names(true))
    }

    @Test fun loScattoDiUnaFoto() {
        val rome = ZoneId.of("Europe/Rome")
        assertEquals(millis("2019-05-06T07:08:09+02:00"), CreationDates.exifMoment("2019:05:06 07:08:09", null, rome))
        // col fuso scritto vale quello
        assertEquals(millis("2019-05-06T07:08:09-03:00"), CreationDates.exifMoment("2019:05:06 07:08:09", "-03:00", rome))
        assertEquals(LocalDateTime.of(2019, 5, 6, 7, 8, 9).atZone(rome).toInstant().toEpochMilli(), CreationDates.exifMoment(" 2019:05:06 07:08:09 ", "boh", rome))
        assertNull(CreationDates.exifMoment("0000:00:00 00:00:00", null, rome))
        assertNull(CreationDates.exifMoment("    :  :     :  :  ", null, rome))
        assertNull(CreationDates.exifMoment(null, "+01:00", rome))
    }

    @Test fun laDataDiUnVideo() {
        assertEquals(millis("2019-05-06T07:08:09Z"), CreationDates.videoMoment("20190506T070809.000Z"))
        assertEquals(millis("2019-05-06T07:08:09Z"), CreationDates.videoMoment("20190506T070809"))
        assertEquals(millis("2019-05-06T07:08:09+02:00"), CreationDates.videoMoment("2019-05-06T07:08:09+02:00"))
        // i video senza data dicono 1904 o 1970
        assertNull(CreationDates.videoMoment("19040101T000000.000Z"))
        assertNull(CreationDates.videoMoment("19700101T000000.000Z"))
        assertNull(CreationDates.videoMoment(""))
        assertNull(CreationDates.videoMoment("ieri"))
    }

    @Test fun siLeggeSoloQuelloCheServeUnaVolta() {
        val asked = ArrayList<String>()
        val dates = CreationDates { f -> asked += f.name; if (f.name.startsWith("senza")) null else 7_000L }
        val photo = FileEntry(File("/foto/a.jpg"), false, 10, 100)
        val list = listOf(
            photo, FileEntry(File("/foto/b.mp4"), false, 10, 100), FileEntry(File("/foto/c.jpg"), false, 10, 100),
            FileEntry(File("/foto/senza.png"), false, 10, 100), FileEntry(File("/foto/nota.txt"), false, 10, 100), FileEntry(File("/foto/Album"), true, 0, 100),
        )
        val index = mapOf("/foto/c.jpg".replace('/', File.separatorChar) to 9_000L)
        val filled = runBlocking { dates.fill(list, index) }
        assertEquals(listOf(7_000L, 7_000L, 9_000L, FileEntry.UNKNOWN, FileEntry.UNKNOWN, FileEntry.UNKNOWN), filled.map { it.created })
        // quello che sa l'indice, i file che non sono foto o video e le cartelle non si leggono
        assertEquals(listOf("a.jpg", "b.mp4", "senza.png"), asked)
        // la seconda volta viene dalla cache, finché il file non cambia
        runBlocking { dates.fill(list, index) }
        assertEquals(3, asked.size)
        runBlocking { dates.fill(listOf(photo.copy(modified = 200))) }
        assertEquals(4, asked.size)
        // chi ha già la data non si rilegge
        assertEquals(filled, runBlocking { dates.fill(filled) })
        assertEquals(4, asked.size)
    }
}
