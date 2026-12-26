package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.files.PickKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Il posto scelto per salvare passa fra le finestre come testo, e torna uguale. */
class SavePlaceTest {
    private val places = listOf(
        SavePlace.Phone(File("/storage/emulated/0/Documents/Lavoro")),
        SavePlace.Downloads,
        SavePlace.Remote("a1b2", listOf(Step("", "Il mio Drive"))),
        // i nomi di là possono avere qualunque carattere
        SavePlace.Remote("c3", listOf(Step("", "Cloud"), Step("/a\\b", "riga\nnuova"), Step("x\\n", "\\"), Step("id con spazi", ""))),
    )

    @Test fun everyPlaceComesBack() {
        for (p in places) assertEquals(p, SavePlace.decode(p.encode()))
    }

    @Test fun somethingElseIsNotAPlace() {
        for (text in listOf(null, "", "phone", "phone\n", "remote\nconto", "remote\nconto\nid", "remote\n\nid\nnome", "downloads\nx", "altro\nx", "phone\\", "phone\\x\n/a")) assertNull(text, SavePlace.decode(text))
    }

    @Test fun onlyWhereOneCanSave() {
        assertEquals(SavePlace.Phone(File("/x")), SavePlace.of(Place.Folder(File("/x"))))
        assertEquals(SavePlace.Downloads, SavePlace.of(Place.Downloads))
        assertEquals(SavePlace.Remote("c", listOf(Step("", "C"))), SavePlace.of(Place.Remote("c", listOf(Step("", "C")))))
        // l'elenco dei posti condivisi non è una cartella
        assertNull(SavePlace.of(Place.Remote("c", listOf(Step("", "C"), Step(RemoteStore.SHARED, "Condivisi")))))
        for (p in listOf(Place.Recent, Place.Home, Place.Search(File("/x")))) assertNull(SavePlace.of(p))
        for (p in places) assertEquals(p, SavePlace.of(p.place()))
    }

    @Test fun theSelectorRemembersConnectionsAndDownloads() {
        for (p in listOf(Place.Downloads, Place.Remote("c", listOf(Step("", "C"), Step("/a", "a"))))) assertEquals(p, PickTrail.decode(PickTrail.encode(p), PickKind.FILES))
        assertNull(PickTrail.encode(Place.Remote("c", listOf(Step("", "C"), Step(RemoteStore.SHARED, "Condivisi")))))
    }

    @Test fun backInAConnectionStopsAtItsTop() {
        val t = PickTrail()
        val top = Place.Remote("c", listOf(Step("", "C")))
        val inside = Place.Remote("c", listOf(Step("", "C"), Step("/a", "a")))
        assertEquals(top, t.up(inside))
        assertNull(t.up(top))
        assertEquals(top, PickTrail.current(listOf(Place.Downloads, top), inside))
    }

    @Test fun aLongNameIsCutInTheMiddle() {
        assertEquals("Scre….png", cut("Screenshot_20261226-0003.png", 8))
        assertEquals("Screensh…003.png", cut("Screenshot_20261226-0003.png", 15))
        assertEquals("S…", cut("Screenshot", 1))
    }
}
