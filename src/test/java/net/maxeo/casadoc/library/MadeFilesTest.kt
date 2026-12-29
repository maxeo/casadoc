package net.maxeo.casadoc.library

import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.ClipPlace
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.ReadyPhoto
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.History
import net.maxeo.casadoc.video.MadePhoto
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.ProjectPlace
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** Le immagini che l'editor fa per un progetto se ne vanno solo quando nessuno le cita più. */
class MadeFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val files by lazy { temp.newFolder("files") }
    private val library by lazy { Library(File(files, "library").also { it.mkdirs() }, projects = ProjectPlace(files)) }
    private val projects by lazy { VideoProjects(File(files, "video-projects")) }
    private val made by lazy { MadeFiles(library) }

    private fun make(text: String = "fermo") = made.make("jpg") { it.writeText(text) }
    private fun clip(f: File) = Clip(VideoProjects.newId(), f, 0, 1_000_000, still = true)

    /** L'app ripartita: di quello che si stava facendo non si sa più niente. */
    private fun restarted() = MadeFiles(library)
    private fun left() = File(files, "shots/made").list().orEmpty().toSet()

    @Test fun aFileTakesItsNameOnlyWhenWhole() {
        val f = make()
        assertEquals("fermo", f.readText())
        assertEquals(File(files, "shots/made"), f.parentFile)
        assertThrows(IllegalStateException::class.java) { made.make("jpg") { it.writeText("metà"); throw IllegalStateException() } }
        assertThrows(IOException::class.java) { made.make("jpg") { } }
        assertThrows(IllegalArgumentException::class.java) { made.make("../x") { it.writeText("x") } }
        assertEquals(setOf(f.name), left())
    }

    @Test fun aNewOneWaitsForItsProject() {
        val f = make()
        made.tidy()
        assertTrue(f.exists())
        val p = projects.create("a", listOf(clip(f)))
        made.tidy()
        assertTrue(f.exists())
        projects.save(p.copy(clips = emptyList()))
        made.tidy()
        assertEquals(emptySet<String>(), left())
        // rimasta da un'app chiusa a metà, col pezzo che si stava scrivendo
        make()
        File(files, "shots/made/x.part").writeText("metà")
        restarted().tidy()
        assertEquals(emptySet<String>(), left())
    }

    /** Annullando e ripetendo può servire ancora: resta finché l'editor è aperto. */
    @Test fun undoStepsKeepIt() {
        val first = make("prima")
        val second = make("dopo")
        var history = History(VideoProject("a", "a", listOf(clip(first))))
        val hold = made.hold { (history.past + history.now + history.future).flatMap { it.files } }
        projects.save(history.now)
        history = history.add(history.now.copy(clips = listOf(clip(second))))
        projects.save(history.now)
        made.tidy()
        history = history.undo()
        projects.save(history.now)
        made.tidy()
        assertEquals(setOf(first.name, second.name), left())
        hold.close()
        made.tidy()
        assertEquals(setOf(first.name), left())
        projects.delete("a")
        made.tidy()
        assertEquals(emptySet<String>(), left())
    }

    @Test fun twoProjectsCanShareIt() {
        val f = make()
        val a = projects.create("a", listOf(clip(f)))
        val b = projects.save(a.copy(id = VideoProjects.newId()))
        projects.delete(a.id)
        made.tidy()
        assertTrue(f.exists())
        projects.delete(b.id)
        made.tidy()
        assertEquals(emptySet<String>(), left())
    }

    /** Un progetto più nuovo o rovinato non si apre, ma le sue immagini restano sue. */
    @Test fun aProjectThatCannotBeReadKeepsItsFiles() {
        val f = make()
        val other = make()
        val p = projects.create("a", listOf(clip(f)))
        val json = File(files, "video-projects/${p.id}.json")
        val whole = json.readText()
        for (text in listOf(whole.replaceFirst("{", """{"needs": ["montaggio-3"],"""), whole.dropLast(20))) {
            json.writeText(text)
            assertEquals(emptyList<VideoProject>(), projects.list())
            restarted().tidy()
            assertEquals(setOf(f.name), left())
        }
        assertTrue(!other.exists())
    }

    @Test fun nothingGoesWhileItIsReadOrARestoreWaits() {
        val f = make()
        val now = restarted()
        now.using { now.tidy() }
        assertTrue(f.exists())
        library.list()
        val waiting = File(files, "library/restored").apply { mkdirs() }
        now.tidy()
        assertTrue(f.exists())
        waiting.delete()
        now.tidy()
        assertTrue(!f.exists())
    }

    /** Entrata in un documento, quella di fuori se ne va subito, se non è anche di un altro progetto. */
    @Test fun enteredInADocument() {
        val f = make()
        val shared = make()
        projects.create("a", listOf(clip(shared)))
        made.entered(listOf(f, shared, File("altro.mp4")))
        assertEquals(setOf(shared.name), left())
    }

    /** I livelli e la foto di partenza servono quanto il risultato: se ne vanno tutti insieme. */
    @Test fun thePartsOfAnEditedPhotoStayWithIt() {
        val (first, layers, result) = Triple(make("partenza"), make("livelli"), make("risultato"))
        val p = projects.create("a", listOf(clip(result).copy(made = MadePhoto(first, layers))))
        restarted().tidy()
        assertEquals(setOf(first.name, layers.name, result.name), left())
        projects.save(PhotoEdits.original(p, p.clips[0].id)!!)
        restarted().tidy()
        assertEquals(setOf(first.name), left())
    }

    /** Finita ma non ancora nel montaggio, la dice solo la bozza dell'editor di foto: resta anche se l'app riparte, finché la bozza c'è. */
    @Test fun aDraftKeepsWhatOnlyItKnows() {
        val drafts = Drafts(File(files, Drafts.FOLDER))
        val (photo, layers) = make("risultato") to make("livelli")
        val other = make("di nessuno")
        val p = projects.create("a", emptyList())
        val draft = PhotoProject(4, 4, listOf(Layer("a", "", Adjust(Invert))))
        val info = DraftInfo("Mare", PhotoPlace(null, clip = ClipPlace(p.id, "c")), changed = true, ready = ReadyPhoto(photo.path, layers.path))
        drafts.save("bozza", draft, info)
        repeat(2) { restarted().tidy() }
        assertEquals(setOf(photo.name, layers.name), left())
        assertTrue(!other.exists())
        assertEquals(info, drafts.load("bozza")!!.second)
        // una bozza rovinata non si riprende, ma quello che cita non si tocca; una mai scritta non dice niente
        val json = File(drafts.folder("bozza"), "project.json")
        json.writeText(json.readText().dropLast(30))
        File(files, "${Drafts.FOLDER}/vuota").mkdirs()
        restarted().tidy()
        assertEquals(setOf(photo.name, layers.name), left())
        drafts.delete("bozza")
        restarted().tidy()
        assertEquals(emptySet<String>(), left())
    }

    /** Un tentativo andato a vuoto non lascia niente, e non porta via quello degli altri. */
    @Test fun aFailedAttemptLeavesNothing() {
        val (photo, layers) = make("risultato") to make("livelli")
        val waiting = make("di un altro lavoro in corso")
        made.unused(listOf(photo, layers))
        assertEquals(setOf(waiting.name), left())
    }
}
