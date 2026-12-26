package net.maxeo.casadoc.files

import net.maxeo.casadoc.ui.files.PickTrail
import net.maxeo.casadoc.ui.files.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Il selettore: che file si vedono, e dove porta «indietro». */
class PickTest {
    @get:Rule val temp = TemporaryFolder()

    private val names = listOf("a.jpg", "B.HEIC", "c.mp4", "d.mp3", "e.pdf", "f.casadoc", "g.srt", "h.VTT", "i.zip", "senza")

    private fun seen(kind: PickKind) = names.filter(kind::accepts)

    @Test fun onlyTheRightFiles() {
        assertEquals(names, seen(PickKind.FILES))
        assertEquals(listOf("a.jpg", "B.HEIC", "c.mp4"), seen(PickKind.MEDIA))
        assertEquals(listOf("a.jpg", "B.HEIC"), seen(PickKind.PHOTOS))
        assertEquals(listOf("g.srt", "h.VTT"), seen(PickKind.SUBTITLES))
        // le cartelle sempre, anche con un nome da file
        for (k in PickKind.entries) assertTrue(k.shows(FileEntry(File("x.mp3"), true, 0, 0)))
    }

    @Test fun onlyTheRightPlaces() {
        assertEquals(listOf(Category.PHOTOS, Category.VIDEOS), PickKind.MEDIA.categories)
        assertTrue(PickKind.SUBTITLES.categories.isEmpty())
        assertNull(PickTrail.decode("kind:AUDIO", PickKind.PHOTOS))
        assertEquals(Place.Kind(Category.AUDIO), PickTrail.decode("kind:AUDIO", PickKind.FILES))
    }

    @Test fun thePlaceComesBackIfItIsStillThere() {
        val folder = temp.newFolder("Vacanze")
        for (p in listOf(Place.Recent, Place.Kind(Category.PHOTOS), Place.Folder(folder))) assertEquals(p, PickTrail.decode(PickTrail.encode(p), PickKind.PHOTOS))
        val text = PickTrail.encode(Place.Folder(folder))
        folder.delete()
        assertNull(PickTrail.decode(text, PickKind.PHOTOS))
        assertNull(PickTrail.encode(Place.Search(folder)))
        assertNull(PickTrail.encode(Place.Search(null)))
        assertNull(PickTrail.decode(null, PickKind.FILES))
    }

    private val top = File("/storage/emulated/0")
    private val downloads = File(top, "Download")

    @Test fun backStopsAtTheQuickPlace() {
        val t = PickTrail()
        t.base = downloads
        t.moved(Place.Recent, Place.Folder(downloads), top)
        val inside = Place.Folder(File(downloads, "a/b"))
        t.moved(Place.Folder(downloads), inside, top)
        assertEquals(Place.Folder(File(downloads, "a")), t.up(inside))
        assertNull(t.up(Place.Folder(downloads)))
        // salendo dal percorso sopra l'accesso rapido, «indietro» arriva alla cima della memoria
        t.moved(inside, Place.Folder(top), top)
        assertNull(t.up(Place.Folder(top)))
        t.moved(Place.Folder(top), Place.Folder(downloads), top)
        assertEquals(Place.Folder(top), t.up(Place.Folder(downloads)))
        // una cartella col nome che comincia uguale non è dentro
        t.base = downloads
        t.moved(Place.Folder(downloads), Place.Folder(File(top, "Download2")), top)
        assertEquals(top, t.base)
    }

    @Test fun aSearchGoesBackWhereItBegan() {
        val t = PickTrail()
        val from = Place.Kind(Category.PHOTOS)
        t.moved(from, Place.Search(top), null)
        t.moved(Place.Search(top), Place.Search(downloads), null)
        assertEquals(from, t.up(Place.Search(downloads)))
        assertEquals(from, t.worth(Place.Search(downloads)))
        assertNull(t.up(from))
    }

    @Test fun theNearestQuickPlaceIsTheCurrentOne() {
        val places = listOf(Place.Recent, Place.Kind(Category.PHOTOS), Place.Folder(downloads), Place.Folder(top))
        assertEquals(Place.Folder(downloads), PickTrail.current(places, Place.Folder(File(downloads, "x"))))
        assertEquals(Place.Folder(top), PickTrail.current(places, Place.Folder(File(top, "DCIM"))))
        assertEquals(Place.Recent, PickTrail.current(places, Place.Recent))
        assertNull(PickTrail.current(places, Place.Folder(File("/storage/ABCD"))))
    }
}
