package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VideoProjectsTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1000L
    private val store by lazy { VideoProjects(File(temp.root, "video")) { time++ } }

    private val clip = Clip(
        "c1", File("/film/a.mp4"), 500_000, 3_500_000,
        second = SecondView(File("/film/b.mp4"), -42_700, PairLayout.HALVES, .25f, .5f, true),
        effects = listOf(Effect(EffectKind.SEPIA, 600_000, 900_000)), transition = Transition(TransitionKind.WIPE, 1_000_000),
        sound = ClipSound(-6.5f, clean = true),
    )

    @Test fun tornaUguale() {
        val made = store.create("Vacanze «2026»", listOf(clip, Clip("c2", File("/film/c.jpg"), 0, 3_000_000, still = true)))
        val full = store.save(made.copy(titles = listOf(Title("t", "Ciao\n\"mare\"", 0, 2_000_000, .1f, .9f)), sounds = listOf(Sound("s", File("/m.mp3"), 1, 2, 3, 1.5f, false))))
        assertEquals(full, store.load(made.id))
        assertEquals(6_000_000, full.length)
        assertEquals(listOf(0L, 3_000_000L), full.starts)
    }

    @Test fun elencoAggiuntaEliminazione() {
        val a = store.create("a")
        val b = store.create("b")
        assertEquals(listOf("b", "a"), store.list().map { it.name })
        assertEquals(listOf(clip), store.append(a.id, clip)!!.clips)
        assertEquals(listOf("a", "b"), store.list().map { it.name })
        store.delete(b.id)
        assertNull(store.append(b.id, clip))
        assertEquals(listOf(a.id), store.list().map { it.id })
    }

    @Test fun rottoOPiuNuovo() {
        val made = store.create("a", listOf(clip))
        val file = File(temp.root, "video/${made.id}.json")
        file.writeText(file.readText().replace("SEPIA", "OLOGRAMMA"))
        assertEquals(emptyList<Effect>(), store.load(made.id)!!.clips.single().effects)
        file.writeText("{")
        assertNull(store.load(made.id))
        assertTrue(store.list().isEmpty())
        assertTrue(file.exists())
        assertThrows(IllegalArgumentException::class.java) { store.load("../x") }
    }

    @Test fun seNonSiScriveNonRestaNiente() {
        val made = store.create("a", listOf(clip))
        val folder = File(temp.root, "video")
        val file = File(folder, "${made.id}.json")
        // al posto del progetto c'è una cartella piena: metterci il file nuovo non riesce
        file.delete()
        File(file, "x").mkdirs()
        assertThrows(java.io.IOException::class.java) { store.save(made) }
        assertEquals(listOf(file), folder.listFiles().orEmpty().toList())
    }
}
