package net.maxeo.casadoc.library

import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.Samples.Entry
import net.maxeo.casadoc.Samples.entry
import net.maxeo.casadoc.Samples.manifest
import net.maxeo.casadoc.StudioProjects
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.video.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

class VideoDocumentsTest {
    @get:Rule val temp = TemporaryFolder()
    private val root by lazy { temp.newFolder("library") }
    private val library by lazy { Library(root) }
    private val none = Progress { _, _, _ -> }
    private val cover: CoverMaker = { _, f -> f.writeBytes(Samples.JPEG) }

    private fun file(name: String, data: ByteArray = Samples.MP4) = File(temp.root, name).apply { writeBytes(data) }

    /** Due pezzi della stessa ripresa, con l'altra fotocamera, e tutto quello che l'editor sa fare. */
    private fun project(a: File = file("a.mp4"), b: File = file("b.mp4", Samples.MP4 + 1), music: File = file("musica.mp3", Samples.MP3)): VideoProject {
        val pair = SecondView(b, -42_700, PairLook(PairLayout.INSET, .7f, .3f, true, PairShape.CIRCLE, border = PairBorder.ACCENT, first = Framing(.4f, .5f, 2f)),
            listOf(PairMove(900_000, PairLook(PairLayout.HALVES))))
        return VideoProject("p", "Prova", listOf(
            Clip("c1", a, 0, 2_000_000, second = pair, effects = listOf(Effect(EffectKind.SEPIA, 100_000, 900_000)), sound = ClipSound(-6.5f, clean = true)),
            Clip("c2", a, 3_000_000, 4_000_000, second = pair, effects = EffectKind.entries.filter { it <= EffectKind.KEY }.map { Effect(it, 3_000_000, 4_000_000, .4f, if (it == EffectKind.COLOR) ColorTuning(.1f, -.2f, .3f, -1f) else ColorTuning(), if (it == EffectKind.KEY) ColorKey(0x12AB34, .3f, .1f, 1f) else ColorKey()) }, transition = Transition(TransitionKind.WIPE, 400_000),
                framing = FramingTrack(Framing(), listOf(FramingMove(3_500_000, Framing(.2f, .3f, 1.5f))))),
        ), listOf(Title("t", "Ciao «mare»", 0, 1_000_000, .1f, .9f)), listOf(Sound("s", music, 0, 0, 3_000_000, -12f, true, recorded = true, clean = true, voice = true)))
    }

    private fun create(p: VideoProject = project(), take: Boolean = false) = library.createVideo(p, "Prova", null, take, none, cover)
    private fun leftovers() = File(root, ".temp").list().orEmpty().toList()
    private fun json(id: String) = File(library.open(id).folder, CasadocFormat.VIDEO)
    private fun text(file: File) = Json.compact(Json.parse(file.readText()))

    /** Cambia un pezzo di `video.json`, che ci dev'essere. */
    private fun change(id: String, from: String, to: String) = json(id).let {
        assertTrue(from, from in text(it))
        it.writeText(text(it).replace(from, to))
    }

    @Test fun everythingComesBackAndEachTakeIsStoredOnce() {
        val p = project()
        val id = create(p)
        val d = library.open(id)
        assertEquals("video", d.manifest.kind)
        assertEquals(3, d.manifest.attachments.size)
        assertFalse(temp.root.path in json(id).readText())
        val video = library.video(id)!!
        val names = d.manifest.attachments.associate { File(d.folder, it.file) to it.title }
        val back = mapOf("a" to p.files[0], "b" to p.files[1], "musica" to p.files[2])
        assertEquals(p, video.withFiles { back.getValue(names.getValue(it)) }.copy(id = "p", changed = 0))
        assertArrayEquals(Samples.MP4, video.files.first().readBytes())
        assertTrue(p.files.all { it.isFile })
        assertNotNull(library.list().single().cover)
        assertEquals(emptyList<String>(), leftovers())
    }

    /** La striscia B: un video e una foto sopra i pezzi, e le strisce spente. */
    private fun layered() = VideoProject("p", "Prova", listOf(Clip("c1", file("a.mp4"), 0, 2_000_000), Clip("c2", file("b.mp4", Samples.MP4 + 1), 0, 2_000_000)), overlays = listOf(
        Overlay("o1", file("volto.mp4", Samples.MP4 + 3), 500_000, 1_000_000, 2_000_000, look = PairLook(shape = PairShape.CIRCLE, feather = .4f, opacity = .8f),
            moves = listOf(PairMove(1_500_000, PairLook(PairLayout.HALVES, feather = .2f))), sound = ClipSound(-9f), effects = listOf(Effect(EffectKind.GRAY, 1_000_000, 1_400_000))),
        Overlay("o2", file("foto.jpg", Samples.JPEG), 2_500_000, 0, 1_000_000, still = true),
    ), hiddenSecond = true, mutedFirst = true)

    @Test fun theSecondStripIsKeptWithItsFiles() {
        val p = layered()
        val id = create(p)
        val d = library.open(id)
        assertEquals(4, d.manifest.attachments.size)
        val video = library.video(id)!!
        val names = d.manifest.attachments.associate { File(d.folder, it.file) to it.title }
        val back = p.files.associateBy { it.nameWithoutExtension }
        assertEquals(p, video.withFiles { back.getValue(names.getValue(it)) }.copy(id = "p", changed = 0))
        // tolta la striscia B, riordinando se ne vanno anche i suoi file, e le strisce tornano accese
        library.saveVideo(video.copy(overlays = emptyList(), hiddenSecond = false, mutedFirst = false), emptyMap(), none)
        library.tidyVideo(id, cover)
        val plain = library.video(id)!!
        assertEquals(emptyList<Overlay>(), plain.overlays)
        assertFalse(plain.hiddenSecond || plain.mutedFirst)
        assertEquals(2, library.open(id).manifest.attachments.size)
    }

    /** Una versione che non conosce le tracce apre il documento in sola lettura; tolte, torna com'era. */
    @Test fun moreTracksAreRequiredOnlyWhileTheyAreThere() {
        val p = layered().copy(overlays = layered().overlays.mapIndexed { i, o -> o.copy(at = 500_000, track = i + 1) }, hiddenTracks = setOf(2), mutedTracks = setOf(1),
            sounds = listOf(Sound("s", file("musica.mp3", Samples.MP3), 0, 0, 1_000_000), Sound("t", file("musica.mp3", Samples.MP3), 0, 0, 1_000_000, track = 2)), mutedSounds = setOf(2))
        val id = create(p)
        fun requires() = (library.open(id).manifest.raw["richiede"] as? JsonArray)?.items.orEmpty().map { it.text }
        assertEquals(listOf(CasadocFormat.TRACKS), requires())
        assertTrue(library.open(id).manifest.unknownFeatures.isEmpty())
        val video = library.video(id)!!
        val names = library.open(id).let { d -> d.manifest.attachments.associate { File(d.folder, it.file) to it.title } }
        val back = p.files.associateBy { it.nameWithoutExtension }
        assertEquals(p, video.withFiles { back.getValue(names.getValue(it)) }.copy(id = "p", changed = 0))
        library.saveVideo(video.copy(overlays = video.overlays.take(1), sounds = video.sounds.take(1), hiddenTracks = emptySet(), mutedTracks = emptySet(), mutedSounds = emptySet()), emptyMap(), none)
        assertTrue(requires().isEmpty())
        for (field in listOf("track", "hiddenTracks", "mutedTracks", "mutedSounds")) assertFalse(field, "\"$field\"" in text(json(id)))
    }

    private fun requires(id: String) = (library.open(id).manifest.raw["richiede"] as? JsonArray)?.items.orEmpty().map { it.text }
    private fun require(id: String, vararg names: String) = File(library.open(id).folder, CasadocFormat.MANIFEST).let { f ->
        f.writeText(Json.write((Json.parse(f.readText()) as JsonObject).with("richiede", JsonArray(names.map(::JsonText)))))
    }

    /** «montaggio-2» c'è finché serve, e non tocca gli altri nomi. */
    @Test fun newsAreRequiredOnlyWhileTheyAreUsed() {
        val plain = library.open(create()).manifest.raw
        assertFalse("richiede" in plain.fields)
        assertSame(plain, library.requiring(plain, emptyList()))
        fun names(o: JsonObject) = (o["richiede"] as? JsonArray)?.items?.map { it.text }
        val both = library.requiring(plain.with("richiede", JsonArray(listOf(JsonText("caselle")))), listOf("tracce", "montaggio-2"))
        assertEquals(listOf("caselle", "tracce", "montaggio-2"), names(both))
        assertEquals(listOf("caselle", "montaggio-2"), names(library.requiring(both, listOf("montaggio-2"))))
        assertEquals(listOf("caselle"), names(library.requiring(both, emptyList())))
        assertNull(names(library.requiring(library.requiring(plain, listOf("montaggio-2")), emptyList())))
        // un documento che lo dice si apre, e salvato senza novità non lo dice più
        val id = create()
        require(id, "montaggio-2", "caselle")
        library.saveVideo(library.video(id)!!, emptyMap(), none)
        assertEquals(listOf("caselle"), requires(id))
    }

    /** Quello di una versione dopo resta in sola lettura, com'è. */
    @Test fun aNewerDocumentIsNotTouched() {
        val id = create()
        val p = library.video(id)!!
        require(id, "montaggio-2", "montaggio-3")
        val folder = library.open(id).folder
        fun all() = folder.walkTopDown().filter { it.isFile }.associate { it.name to it.readBytes().toList() }
        val before = all()
        assertNull(library.video(id))
        assertThrows(CasadocException::class.java) { library.saveVideo(p.copy(titles = emptyList()), emptyMap(), none) }
        library.tidyVideo(id, cover)
        assertEquals(before, all())
    }

    /** Le foto cambiate nell'editor avanzato entrano con la foto di partenza e coi livelli, e se ne vanno insieme. */
    @Test fun editedPhotosBringTheirParts() {
        val (first, layers, result) = Triple(file("mare.jpg", Samples.JPEG), file("mare.ora", Samples.JPEG + 7), file("fatta.jpg", Samples.JPEG + 8))
        val clip = Clip("f", result, 0, 2_000_000, still = true, made = MadePhoto(first, layers))
        val id = create(VideoProject("p", "Prova", listOf(Clip("a", file("a.mp4"), 0, 2_000_000), clip)))
        assertEquals(listOf("montaggio-2"), requires(id))
        fun contents(p: VideoProject) = p.clips.last().let { c -> listOf(c.file, c.made!!.original, c.made!!.layers) }.map { it.readBytes().toList() }
        val was = library.video(id)!!
        assertEquals(listOf(result, first, layers).map { it.readBytes().toList() }, contents(was))
        assertTrue(was.files.all { it.startsWith(library.open(id).folder) })
        // cambiata ancora: i file nuovi entrano, quelli di prima restano finché si può annullare
        val (two, more) = file("due.jpg", Samples.JPEG + 9) to file("due.ora", Samples.JPEG + 10)
        val next = PhotoEdits.edited(was, "f", two, more)!!
        val moved = library.saveVideo(next, emptyMap(), none)
        assertEquals(6, library.open(id).manifest.attachments.size)
        library.saveVideo(was, moved, none)
        assertEquals(was.clips, library.video(id)!!.clips)
        library.saveVideo(next, moved, none)
        library.tidyVideo(id, cover)
        assertEquals(4, library.open(id).manifest.attachments.size)
        assertEquals(listOf(two, first, more).map { it.readBytes().toList() }, contents(library.video(id)!!))
        // in un'altra libreria arriva intera
        val out = File(temp.root, "x.casadoc").also { library.export(id, it) }
        val other = Library(temp.newFolder("altra"))
        assertEquals(contents(library.video(id)!!), contents(other.video((other.import(out.inputStream()) as ImportResult.Added).id)!!))
        // tornando all'originale resta solo quella
        library.saveVideo(PhotoEdits.original(library.video(id)!!, "f")!!, emptyMap(), none)
        library.tidyVideo(id, cover)
        assertEquals(2, library.open(id).manifest.attachments.size)
        assertEquals(emptyList<String>(), requires(id))
        assertArrayEquals(first.readBytes(), library.video(id)!!.clips.last().file.readBytes())
    }

    /** La foto di partenza tolta dal telefono non ferma il montaggio: resta il risultato. */
    @Test fun aMissingOriginalDoesNotStopASave() {
        val result = file("fatta.jpg", Samples.JPEG)
        val made = MadePhoto(File(temp.root, "sparita.jpg"), file("mare.ora", Samples.JPEG + 7))
        val p = VideoProject("p", "Prova", listOf(Clip("f", result, 0, 2_000_000, still = true, made = made)))
        val id = create(p)
        assertNull(library.video(id)!!.clips.single().made)
        assertEquals(1, library.open(id).manifest.attachments.size)
        library.saveVideo(p.copy(id = id), emptyMap(), none)
        assertNull(library.video(id)!!.clips.single().made)
        assertArrayEquals(result.readBytes(), library.video(id)!!.clips.single().file.readBytes())
    }

    @Test fun takesMoveOnlyIfAllGoesWell() {
        val p = project()
        assertThrows(CancellationException::class.java) {
            library.createVideo(p, "Prova", null, true, Progress { _, _, _ -> if (!p.files[1].isFile) throw CancellationException() }, cover)
        }
        assertTrue(p.files.all { it.isFile })
        assertTrue(library.list().isEmpty())
        assertEquals(emptyList<String>(), leftovers())
        create(p, take = true)
        assertTrue(p.files.none { it.exists() })
    }

    @Test fun aFileOutsideTheLibraryLeavesTheTakesWhereTheyAre() {
        val p = project()
        val out = File(temp.root, "fuori.casadoc")
        library.writeVideo(p, "Prova", out, Progress { _, _, _ -> assertTrue(p.files.all { it.isFile }) }, cover)
        assertTrue(p.files.all { it.isFile })
        assertTrue(library.list().isEmpty())
        assertEquals(emptyList<String>(), leftovers())
        val id = (library.import(out.inputStream()) as ImportResult.Added).id
        assertEquals(2, library.video(id)!!.clips.size)
    }

    @Test fun savingKeepsTheTakesAndTidyingDropsWhatIsNotUsed() {
        val id = create()
        val before = library.video(id)!!
        val music = before.sounds.single().file
        val stamp = before.files.first().lastModified()
        json(id).writeText(json(id).readText().replaceFirst("{", "{\"nuovo\":{\"x\":1},"))
        val photo = file("mare.jpg", Samples.JPEG)
        val next = before.copy(name = "Altro nome", clips = before.clips + Clip("c3", photo, 0, 3_000_000, still = true), sounds = emptyList())
        val moved = library.saveVideo(next, emptyMap(), none)
        assertTrue(music.isFile)
        assertTrue("\"nuovo\"" in json(id).readText())
        val saved = library.video(id)!!
        assertEquals("Altro nome", saved.name)
        assertEquals(moved.getValue(photo), saved.clips.last().file)
        assertEquals(stamp, saved.files.first().lastModified())
        assertTrue(photo.isFile)
        // si annulla: la musica c'è ancora, e la foto non entra due volte rifacendo
        library.saveVideo(before, moved, none)
        assertEquals(music, library.video(id)!!.sounds.single().file)
        library.saveVideo(next, moved, none)
        assertEquals(4, library.open(id).manifest.attachments.size)
        library.tidyVideo(id, cover)
        assertFalse(music.exists())
        assertEquals(3, library.open(id).manifest.attachments.size)
        assertFalse("unused" in json(id).readText())
        val out = File(temp.root, "x.casadoc").also { library.export(id, it) }
        assertEquals(3, CasadocReader().read(out.inputStream()).manifest.attachments.size)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun theEditorOpensDocumentsLikeProjects() {
        val id = create()
        val copying = ArrayList<Float?>()
        val store = StudioProjects(File(temp.root, "video"), library, cover) { copying += it }
        val own = store.create("Mio")
        assertEquals(listOf(own.id), store.list().map { it.id })
        val take = file("nuova.mp4", Samples.MP4 + 2)
        assertEquals(3, store.append(id, Clip("n", take, 0, 1_000_000))!!.clips.size)
        assertNull(copying.last())
        assertEquals(File(library.open(id).folder, "attachments"), store.moved(id).getValue(take).parentFile)
        store.finish(id)
        assertTrue(store.moved(id).isEmpty())
        assertEquals(3, store.load(id)!!.clips.size)
    }

    @Test fun trashRenameAndSharingWorkLikeOtherDocuments() {
        val id = create()
        library.rename(id, "Vacanza")
        assertEquals("Vacanza", library.video(id)!!.name)
        library.trash(id)
        assertNull(library.video(id))
        library.restore(id)
        assertEquals("Vacanza", library.video(id)!!.name)
    }

    @Test fun aBrokenMontageStillShowsTheTakes() {
        val id = create()
        val good = text(json(id))
        val e = library.open(id)
        for (bad in listOf("{", "[]", good.replace("\"version\":1", "\"version\":2"), good.replace("\"start\":0,\"end\":2000000", "\"start\":5,\"end\":5"),
            good.replace("\"c2\"", "\"c1\""), good.replaceFirst(Regex("\"source\":\"[^\"]+\""), "\"source\":\"../../x\""))) {
            assertNotEquals(good, bad)
            json(id).writeText(bad)
            assertNull(library.open(id).video)
            val out = File(temp.newFolder(), "rotto.casadoc").also { library.export(id, it) }
            val other = Library(temp.newFolder())
            val read = other.open((other.import(out.inputStream()) as ImportResult.Added).id)
            assertNull(read.video)
            assertEquals(e.manifest.attachments.size, read.manifest.attachments.size)
            assertThrows(CasadocException::class.java) { other.saveText(read.id, "x") }
        }
        // in un'altra tipologia resta un errore
        val wrong = Samples.archive(manifest(kind = "raccolta"), entry("testo.md", "x"), entry("video.json", "{"))
        assertThrows(CasadocException::class.java) { CasadocReader().read(wrong.inputStream()) }
    }

    @Test fun missingFilesAndUnknownThingsAreSkipped() {
        val id = create()
        val first = library.video(id)!!.files.first()
        change(id, "\"sepia\"", "\"hologram\"")
        change(id, first.nameWithoutExtension, "sparito")
        val video = library.video(id)!!
        assertEquals(emptyList<Effect>(), video.clips.first().effects)
        assertFalse(video.files.first().exists())
        // tempi fuori da ogni misura: si lascia la scritta, non il video
        change(id, "\"start\":0,\"end\":1000000,\"x\"", "\"start\":0,\"end\":9000000000000000000,\"x\"")
        assertTrue(library.video(id)!!.titles.isEmpty())
    }

    /** Il lettore della 0.4.8.1 non conosce la tipologia, come questo con un nome inventato: le stesse voci passano dalla stessa strada. */
    @Test fun olderAppsShowTextAndTakes() {
        val id = create()
        val folder = library.open(id).folder
        val m = text(File(folder, "casadoc.json")).replace("\"tipologia\":\"video\"", "\"tipologia\":\"futura\"")
        val entries = folder.walkTopDown().filter { it.isFile && it.name != "casadoc.json" }.map { Entry(it.relativeTo(folder).invariantSeparatorsPath, it.readBytes()) }
        val data = Samples.archive(entry("casadoc.json", m), *entries.toList().toTypedArray())
        val other = Library(temp.newFolder())
        val old = other.open((other.import(data.inputStream()) as ImportResult.Added).id)
        assertEquals("futura", old.manifest.kind)
        assertTrue(old.text!!.startsWith("# Prova"))
        assertEquals(3, old.manifest.attachments.size)
        assertFalse(old.canEdit)
        val out = File(temp.root, "o.casadoc").also { other.export(old.id, it) }
        assertEquals(CasadocReader().read(data.inputStream()).digest, CasadocReader().read(out.inputStream()).digest)
    }

    /** Il colore e gli stili passano il verificatore, che vuole il nome delle novità nel manifesto. */
    @Test fun theToolChecksColorsAndStyles() {
        val tool = File(System.getProperty("casadoc.tool") ?: "")
        assumeTrue(tool.isFile && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val effects = listOf(
            Effect(EffectKind.GRADE, 0, 2_000_000, grade = listOf(Graded(Light(.2f, .3f)), Graded(Levels(Range(10, 1.2f, 240)), .5f), Graded(Curves()), Graded(HueSaturation()),
                Graded(Balance()), Graded(BlackWhite(tint = 0xe1d3b3)), Graded(Exposure(.5f)), Graded(Mixer()), Graded(Filter(Mood.CINEMA), .6f))),
            Effect(EffectKind.STYLE, 0, 2_000_000, style = Trick.MOSAIC, size = .6f),
        )
        val id = create(layered().let { p -> p.copy(clips = p.clips.map { it.copy(effects = effects) }) })
        assertEquals(listOf("montaggio-2"), requires(id))
        val out = File(temp.root, "g.casadoc").also { library.export(id, it) }
        val p = ProcessBuilder("node", tool.path, "verifica", out.path).redirectErrorStream(true).start()
        val log = p.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        assertEquals(log, 0, p.exitValue())
        assertFalse(log, "avviso" in log)
    }

    @Test fun theToolChecksVideos() {
        val tool = File(System.getProperty("casadoc.tool") ?: "")
        fun verify(id: String): Pair<Int, String> {
            val out = File(temp.root, "v.casadoc").also { library.export(id, it) }
            val p = ProcessBuilder("node", tool.path, "verifica", out.path).redirectErrorStream(true).start()
            val log = p.inputStream.readBytes().toString(Charsets.UTF_8)
            assertTrue(p.waitFor(60, TimeUnit.SECONDS))
            return p.exitValue() to log
        }
        assumeTrue(tool.isFile && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val id = create()
        val (code, log) = verify(id)
        assertEquals(log, 0, code)
        assertTrue(log, "video, versione 1: 2 pezzi, 3.0 secondi, 1 scritte, 1 audio" in log)
        assertFalse(log, "avviso" in log)
        val two = create(layered())
        verify(two).let { (code, log) ->
            assertEquals(log, 0, code)
            assertFalse(log, "avviso" in log)
        }
        val more = create(layered().let { p -> p.copy(overlays = p.overlays.mapIndexed { i, o -> o.copy(at = 500_000, track = i + 1) }) })
        verify(more).let { (code, log) ->
            assertEquals(log, 0, code)
            assertFalse(log, "avviso" in log)
        }
        // una foto cambiata nell'editor avanzato, coi suoi file; senza dichiararla o su un video non va
        val photo = create(VideoProject("p", "Prova", listOf(Clip("f", file("fatta.jpg", Samples.JPEG), 0, 2_000_000, still = true, made = MadePhoto(file("mare.jpg", Samples.JPEG + 1), file("mare.ora", Samples.JPEG + 2))))))
        verify(photo).let { (code, log) ->
            assertEquals(log, 0, code)
            assertFalse(log, "avviso" in log)
        }
        change(photo, "\"still\":true", "\"still\":false")
        assertEquals(1, verify(photo).first)
        change(photo, "\"still\":false", "\"still\":true")
        require(photo)
        assertEquals(1, verify(photo).first)
        // con la velocità il pezzo sopra dura la metà: quello dopo comincia dove finisce, e a velocità normale ci starebbe sopra
        val fast = create(layered().let { p -> p.copy(overlays = p.overlays.first().let { o -> listOf(o.copy(id = "x", at = 0, start = 0, end = 1_000_001, speed = 2f), o.copy(id = "y", at = 500_000, start = 0, end = 400_000)) }) })
        verify(fast).let { (code, log) ->
            assertEquals(log, 0, code)
            assertFalse(log, "avviso" in log)
        }
        for (wrong in listOf("1", "9", "0.1", "\"2\"")) {
            change(fast, "\"speed\":2.0", "\"speed\":$wrong")
            assertEquals(wrong, 1, verify(fast).first)
            change(fast, "\"speed\":$wrong", "\"speed\":2.0")
        }
        require(fast)
        assertEquals(1, verify(fast).first)
        // due pezzi uno sull'altro nella stessa traccia, e tracce non dichiarate
        change(more, "\"track\":2", "\"track\":1")
        assertEquals(1, verify(more).first)
        change(two, "\"at\":2500000", "\"at\":1000000")
        assertEquals(1, verify(two).first)
        change(id, "\"sepia\"", "\"hologram\"")
        assertEquals(1, verify(id).first)
    }

    private val zone = HiddenZone("z", 0, 1_000_000, ZoneKind.BLUR, ZoneShape.OVAL, listOf(PairPoint(.1f, .2f)), listOf(ZoneKey(0, .5f, .5f), ZoneKey(900_000, .75f, .5f)))
    private fun hiding(vararg zones: HiddenZone, name: String = "h.mp4") = VideoProject("p", "Prova", listOf(Clip("c", file(name), 0, 2_000_000, zones = zones.toList())))

    /** Una zona nascosta che non si capisce non si salta: il documento si apre, ma non si modifica né si esporta. */
    @Test fun aHiddenZoneThatIsNotUnderstoodLocksTheDocument() {
        val id = create(hiding(zone))
        assertEquals(listOf("montaggio-2"), requires(id))
        assertEquals(listOf(zone), library.open(id).video!!.clips[0].zones)
        for ((from, to) in listOf("\"blur\"" to "\"keep\"", "\"x\":0.75" to "\"x\":75", "\"at\":900000" to "\"at\":0", "\"zones\":[" to "\"zones\":[4,")) {
            change(id, from, to)
            val d = library.open(id)
            assertNull(to, d.video)
            assertEquals(1, d.manifest.attachments.size)
            assertTrue(to, runCatching { library.video(id) }.getOrNull() == null)
            change(id, to, from)
        }
        // una versione che non conosce il nome del requisito la trova di sola lettura
        require(id, "montaggio-3")
        assertNull(library.open(id).video)
    }

    /** L'immagine di prima farebbe vedere quello che adesso è nascosto: se ne va subito, e chiudendo ne arriva una nuova o nessuna. */
    @Test fun hidingSomethingDropsTheOldCover() {
        val id = create(hiding())
        val picture = File(library.open(id).folder, VideoDocument.COVER)
        assertTrue(picture.isFile)
        val p = library.video(id)!!
        library.saveVideo(p.copy(name = "Altro nome"), emptyMap(), none)
        assertTrue(picture.isFile)
        library.saveVideo(p.copy(clips = p.clips.map { it.copy(zones = listOf(zone)) }), emptyMap(), none)
        assertFalse(picture.exists())
        library.tidyVideo(id, cover)
        assertTrue(picture.isFile)
        // se la nuova non si riesce a fare non resta quella vecchia
        library.tidyVideo(id) { _, _ -> error("niente immagine") }
        assertFalse(picture.exists())
        val out = File(temp.root, "senza.casadoc").also { library.export(id, it) }
        assertEquals(1, CasadocReader().read(out.inputStream()).manifest.attachments.size)
    }

    @Test fun theToolChecksHiddenZones() {
        val tool = File(System.getProperty("casadoc.tool") ?: "")
        assumeTrue(tool.isFile && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        fun verify(id: String): Pair<Int, String> {
            val out = File(temp.root, "z.casadoc").also { library.export(id, it) }
            val p = ProcessBuilder("node", tool.path, "verifica", out.path).redirectErrorStream(true).start()
            val log = p.inputStream.readBytes().toString(Charsets.UTF_8)
            assertTrue(p.waitFor(60, TimeUnit.SECONDS))
            return p.exitValue() to log
        }
        val round = List(32) { i -> (Math.PI * i / 16).let { PairPoint(ZonePoints.tidy(.2f * kotlin.math.cos(it).toFloat()), ZonePoints.tidy(.1f * kotlin.math.sin(it).toFloat())) } }
        val free = HiddenZone("f", -5, 9, ZoneKind.COVER, ZoneShape.FREE, round, listOf(ZoneKey(0, .5f, .5f, 2f, 359f, round.map { PairPoint(it.x / 2, it.y) })))
        val base = hiding(zone, free)
        val id = create(base.copy(clips = base.clips.map { it.copy(second = SecondView(file("k.mp4", Samples.MP4 + 1), 5, zones = listOf(free))) }))
        verify(id).let { (code, log) ->
            assertEquals(log, 0, code)
            assertFalse(log, "avviso" in log)
        }
        for ((from, to) in listOf("\"blur\"" to "\"keep\"", "\"oval\"" to "\"star\"", "\"x\":0.75" to "\"x\":75", "\"at\":900000" to "\"at\":0", "\"points\":[0.1,0.2]" to "\"points\":[0.0,0.2]", "\"points\":[0.1,0.2]" to "\"points\":[0.1]")) {
            change(id, from, to)
            assertEquals(to, 1, verify(id).first)
            change(id, to, from)
        }
        require(id)
        assertEquals(1, verify(id).first)
    }

    /** I ritocchi entrano nel documento col loro file, chiedono la versione nuova, e lo strumento da computer li controlla. */
    @Test fun retouchedFramesGoInTheDocument() {
        val picture = file("r.jpg", Samples.JPEG)
        val patch = FramePatch("r", picture, 900_000, 800_000, 1_500_000, listOf(100_000))
        val p = VideoProject("p", "Prova", listOf(Clip("c", file("h.mp4"), 0, 2_000_000, patches = listOf(patch))))
        val id = create(p)
        val inside = library.open(id).video!!.clips[0].patches.single()
        assertEquals(patch, inside.copy(file = picture))
        assertTrue(inside.file.startsWith(library.open(id).folder) && inside.file.readBytes().contentEquals(Samples.JPEG))
        fun patches(from: String, to: String): List<FramePatch> {
            change(id, from, to)
            return library.open(id).video!!.clips[0].patches.also { change(id, to, from) }
        }
        assertEquals(emptyList<FramePatch>(), patches("\"end\":1500000", "\"end\":700000"))
        assertEquals(emptyList<FramePatch>(), patches("\"seen\":[100000]", "\"seen\":[-4]"))
        val tool = File(System.getProperty("casadoc.tool") ?: "")
        assumeTrue(tool.isFile && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false))
        fun verify(): Pair<Int, String> {
            val out = File(temp.root, "r.casadoc").also { library.export(id, it) }
            val run = ProcessBuilder("node", tool.path, "verifica", out.path).redirectErrorStream(true).start()
            val log = run.inputStream.readBytes().toString(Charsets.UTF_8)
            assertTrue(run.waitFor(60, TimeUnit.SECONDS))
            return run.exitValue() to log
        }
        verify().let { (code, log) -> assertEquals(log, 0, code); assertFalse(log, "avviso" in log) }
        for ((from, to) in listOf("\"end\":1500000" to "\"end\":700000", "\"seen\":[100000]" to "\"seen\":[-4]", "\"at\":900000" to "\"at\":null")) {
            change(id, from, to)
            assertEquals(to, 1, verify().first)
            change(id, to, from)
        }
    }

    /** «Tieni», nell'app e nel verificatore: chi non la capisce non apre il montaggio. */
    @Test fun aKeptPartIsCheckedLikeAHiddenZone() {
        val keep = net.maxeo.casadoc.video.Keep(ZoneShape.OVAL, listOf(PairPoint(.1f, .2f)), listOf(ZoneKey(0, .5f, .5f), ZoneKey(900_000, .75f, .5f)), .25f)
        val base = hiding(zone)
        val id = create(base.copy(clips = base.clips.map { it.copy(zones = emptyList(), keep = keep) }))
        assertEquals(listOf("montaggio-2"), requires(id))
        assertEquals(keep, library.open(id).video!!.clips[0].keep)
        val tool = File(System.getProperty("casadoc.tool") ?: "")
        val node = tool.isFile && runCatching { ProcessBuilder("node", "--version").start().waitFor() == 0 }.getOrDefault(false)
        fun verify(): Int {
            val out = File(temp.root, "k.casadoc").also { library.export(id, it) }
            val p = ProcessBuilder("node", tool.path, "verifica", out.path).redirectErrorStream(true).start()
            p.inputStream.readBytes()
            assertTrue(p.waitFor(60, TimeUnit.SECONDS))
            return p.exitValue()
        }
        if (node) assertEquals(0, verify())
        for ((from, to) in listOf("\"oval\"" to "\"star\"", "\"x\":0.75" to "\"x\":75", "\"at\":900000" to "\"at\":99000000000000000", "\"soft\":0.25" to "\"soft\":7", "\"points\":[0.1,0.2]" to "\"points\":[0.1]")) {
            change(id, from, to)
            assertNull(to, library.open(id).video)
            if (node) assertEquals(to, 1, verify())
            change(id, to, from)
        }
        require(id)
        if (node) assertEquals(1, verify())
        assumeTrue(node)
    }

    @Test fun aPlainTakeNeedsNoExport() {
        val f = File("a.mp4")
        val plain = VideoProject("p", "x", listOf(Clip("1", f, 35_500, 2_000_000), Clip("2", f, 2_000_000, 3_000_000)))
        assertEquals(f, plain.asRecorded)
        assertNull(plain.copy(clips = plain.clips.reversed()).asRecorded)
        assertNull(plain.copy(clips = plain.clips.map { it.copy(effects = listOf(Effect(EffectKind.GRAY, 0, 1_000_000))) }).asRecorded)
        assertNull(plain.copy(clips = plain.clips.map { it.copy(second = SecondView(File("b.mp4"), 0)) }).asRecorded)
        assertNull(plain.copy(clips = plain.clips.map { it.copy(file = File("${it.id}.mp4")) }).asRecorded)
        assertNull(VideoProject("p", "x").asRecorded)
    }

    /** La seconda fotocamera accesa due volte: cinque pezzi di fila della prima ripresa e due file della seconda. */
    @Test fun aTakeCanHaveManyPiecesAndFiles() {
        val folder = temp.newFolder("shots")
        fun shot(name: String, extra: Int) = File(folder, name).apply { writeBytes(Samples.MP4 + extra.toByte()) }
        val main = shot("abc.mp4", 0)
        val (one, two) = shot("abc-second.mp4", 1) to shot("abc-second-2.mp4", 2)
        val seconds = listOf(null, one, null, two, null)
        val clips = seconds.mapIndexed { i, f -> Clip("c$i", main, i * 1_000_000L, (i + 1) * 1_000_000L, second = f?.let { SecondView(it, -i * 1_000_000L) }) }
        val p = VideoProject("p", "Prova", clips)
        assertNull(p.asRecorded)
        assertEquals(main, p.copy(clips = clips.map { it.copy(second = null) }).asRecorded)

        val out = File(temp.root, "ripresa.casadoc")
        library.writeVideo(p, "Prova", out, none, cover)
        assertEquals(3, CasadocReader().read(out.inputStream()).manifest.attachments.size)
        assertTrue(p.files.all { it.isFile })
        // annullando prima dell'ultimo file tornano tutti
        assertThrows(CancellationException::class.java) {
            library.createVideo(p, "Prova", null, true, Progress { _, _, _ -> if (!one.isFile) throw CancellationException() }, cover)
        }
        assertTrue(p.files.all { it.isFile })
        val video = library.video(create(p, take = true))!!
        assertEquals(3, video.files.size)
        assertEquals(clips.map { it.second?.offset }, video.clips.map { it.second?.offset })
        assertEquals(1, video.clips.map { it.file }.distinct().size)
        assertArrayEquals(Samples.MP4 + 2, video.clips[3].second!!.file.readBytes())
        assertTrue(p.files.none { it.exists() })
    }
}
