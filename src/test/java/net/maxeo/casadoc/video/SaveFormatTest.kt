package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SaveFormatTest {
    private val s = 1_000_000L
    private val avc = File("/v/avc.mp4")
    private val hevc = File("/v/hevc.mp4")
    private val turned = File("/v/turned.mp4")
    private val mute = File("/v/mute.mp4")
    private val photo = File("/v/photo.jpg")
    private val info = mapOf(
        avc to SourceInfo(1920, 1080, 0, 16_000_000, false, true),
        hevc to SourceInfo(3840, 2160, 0, 40_000_000, true, true, VideoCodec.H265.mime),
        turned to SourceInfo(1920, 1080, 90, 16_000_000, false, true),
        mute to SourceInfo(1920, 1080, 0, 16_000_000, false, false),
        photo to SourceInfo(4000, 3000, 0, 8_000_000, false, false),
    )
    private fun one(f: File, length: Long = 10 * s) = VideoProject("p", "x", listOf(Clip("c", f, 0, length, still = f == photo)))
    private fun plan(f: File, format: SaveFormat, codec: VideoCodec, light: Boolean = false) = ExportPlan.of(one(f), info::get, light, format, codec)!!
    private val whole = SaveAbilities(VideoCodec.entries.toSet(), SaveFormat.entries.filter { it.group == SaveGroup.SOUND }.toSet())
    private val poor = SaveAbilities(setOf(VideoCodec.H264, VideoCodec.VP8), setOf(SaveFormat.MP3, SaveFormat.WAV))

    @Test fun siCopiaSoloSeIlCodecEQuelloScelto() {
        assertTrue(plan(avc, SaveFormat.MP4, VideoCodec.H264).plainCut)
        assertFalse(plan(avc, SaveFormat.MP4_SMALL, VideoCodec.H265).plainCut)
        assertFalse(plan(hevc, SaveFormat.MP4, VideoCodec.H264).plainCut)
        assertTrue(plan(hevc, SaveFormat.MP4_SMALL, VideoCodec.H265).plainCut)
        assertTrue(plan(avc, SaveFormat.MKV, VideoCodec.H264).plainCut)
        // un MKV girato non tutti lo raddrizzano: si ricomprime in piedi
        assertTrue(plan(turned, SaveFormat.MP4, VideoCodec.H264).plainCut)
        assertFalse(plan(turned, SaveFormat.MKV, VideoCodec.H264).plainCut)
        assertFalse(plan(avc, SaveFormat.WEBM, VideoCodec.VP9).plainCut)
        assertFalse(plan(avc, SaveFormat.GIF, VideoCodec.H264).plainCut)
        assertFalse(plan(avc, SaveFormat.MP4, VideoCodec.H264, light = true).plainCut)
    }

    @Test fun lHdrRestaSoloCopiando() {
        assertTrue(plan(hevc, SaveFormat.MP4, VideoCodec.H264).losesHdr)
        assertFalse(plan(hevc, SaveFormat.MP4_SMALL, VideoCodec.H265).losesHdr)
    }

    @Test fun ilCompattoPesaLaMetaMaNonDueVolte() {
        val same = plan(avc, SaveFormat.MP4, VideoCodec.H264)
        val small = plan(avc, SaveFormat.MP4_SMALL, VideoCodec.H265)
        assertEquals(same.bitrate / 2, small.bitrate)
        assertEquals(.5, small.bytes.toDouble() / same.bytes, .02)
        // una ripresa che è già in H.265 non ha niente da risparmiare
        assertEquals(40_000_000L, ExportPlan.of(one(hevc).copy(titles = listOf(Title("t", "ciao", 0, s, .5f, .5f))), info::get, false, SaveFormat.MP4_SMALL, VideoCodec.H265)!!.bitrate)
        assertTrue(plan(avc, SaveFormat.WEBM, VideoCodec.VP9).bytes < same.bytes)
    }

    @Test fun laGifEPiccola() {
        val gif = plan(avc, SaveFormat.GIF, VideoCodec.H264)
        assertEquals(480 to 270, gif.width to gif.height)
        assertEquals(270 to 480, plan(turned, SaveFormat.GIF, VideoCodec.H264).let { it.width to it.height })
        assertEquals(480 to 360, plan(photo, SaveFormat.GIF, VideoCodec.H264).let { it.width to it.height })
        assertTrue(SaveAbilities.fits(SaveFormat.GIF, one(avc, 30 * s)))
        assertFalse(SaveAbilities.fits(SaveFormat.GIF, one(avc, 30 * s + 1)))
        assertTrue(SaveAbilities.fits(SaveFormat.MP4, one(avc, 3000 * s)))
    }

    @Test fun siPropongonoSoloIFormatiCheSiPossonoFare() {
        assertEquals(listOf(SaveFormat.MP4, SaveFormat.MP4_SMALL, SaveFormat.MKV, SaveFormat.WEBM, SaveFormat.GIF), whole.formats(SaveGroup.VIDEO, true, false))
        assertEquals(listOf(SaveFormat.M4A, SaveFormat.MP3, SaveFormat.OPUS, SaveFormat.FLAC, SaveFormat.WAV), whole.formats(SaveGroup.SOUND, true, false))
        assertEquals(emptyList<SaveFormat>(), whole.formats(SaveGroup.SOUND, false, false))
        // senza H.265 né Opus restano gli altri
        assertEquals(listOf(SaveFormat.MP4, SaveFormat.MKV, SaveFormat.GIF), poor.formats(SaveGroup.VIDEO, true, false))
        assertEquals(listOf(SaveFormat.MP3, SaveFormat.WAV), poor.formats(SaveGroup.SOUND, true, false))
        // un Video CasaDoc lo è già
        assertEquals(listOf(SaveFormat.CASADOC, SaveFormat.XMEML, SaveFormat.FCPXML, SaveFormat.OTIO), poor.formats(SaveGroup.PROJECT, true, false))
        assertEquals(listOf(SaveFormat.XMEML, SaveFormat.FCPXML, SaveFormat.OTIO), poor.formats(SaveGroup.PROJECT, true, true))
    }

    @Test fun ilCodecVieneDallaScelta() {
        assertEquals(VideoCodec.H264, whole.codec(SaveChoice(SaveFormat.MP4, compact = true)))
        assertEquals(VideoCodec.H265, whole.codec(SaveChoice(SaveFormat.MP4_SMALL)))
        assertEquals(VideoCodec.H265, whole.codec(SaveChoice(SaveFormat.MKV, compact = true)))
        assertEquals(VideoCodec.H264, poor.codec(SaveChoice(SaveFormat.MKV, compact = true)))
        assertEquals(VideoCodec.VP9, whole.codec(SaveChoice(SaveFormat.WEBM)))
        assertEquals(VideoCodec.VP8, SaveAbilities(setOf(VideoCodec.VP8), setOf(SaveFormat.OPUS)).codec(SaveChoice(SaveFormat.WEBM)))
    }

    @Test fun lUltimaSceltaCheQuiNonSiPuoFareTornaMp4() {
        val p = one(avc)
        assertEquals(SaveFormat.WEBM, whole.possible(SaveChoice(SaveFormat.WEBM, light = true), p, true, false).format)
        assertEquals(SaveChoice(SaveFormat.MP4, light = true), poor.possible(SaveChoice(SaveFormat.WEBM, light = true), p, true, false))
        assertEquals(SaveFormat.MP4, whole.possible(SaveChoice(SaveFormat.MP3), one(mute), false, false).format)
        assertEquals(SaveFormat.MP4, whole.possible(SaveChoice(SaveFormat.GIF), one(avc, 31 * s), true, false).format)
        assertEquals(SaveFormat.MP4, whole.possible(SaveChoice(SaveFormat.CASADOC), p, true, true).format)
    }

    @Test fun siSaSeUnMontaggioSiSente() {
        fun heard(p: VideoProject) = p.heard { info[it]?.audio == true }
        assertTrue(heard(one(avc)))
        assertFalse(heard(one(mute)))
        assertFalse(heard(one(photo)))
        assertFalse(heard(one(avc).copy(mutedFirst = true)))
        assertFalse(heard(one(avc).let { p -> p.copy(clips = p.clips.map { it.copy(sound = ClipSound(muted = true)) }) }))
        val music = one(mute).copy(sounds = listOf(Sound("m", File("/v/m.mp3"), 0, 0, 5 * s, 0f, false)))
        assertTrue(heard(music))
        assertFalse(heard(music.copy(mutedSounds = setOf(music.sounds[0].track))))
        val over = one(mute).copy(overlays = listOf(Overlay("o", avc, s, 0, 2 * s)))
        assertTrue(heard(over))
        assertFalse(heard(over.copy(mutedTracks = setOf(over.overlays[0].track))))
    }

    @Test fun ilPesoDellAudio() {
        // un minuto di WAV a 48 kHz e due canali: 11,5 MB
        assertEquals(11_520_000L, soundBytes(SaveFormat.WAV, 60 * s))
        val sizes = listOf(SaveFormat.OPUS, SaveFormat.M4A, SaveFormat.MP3, SaveFormat.FLAC, SaveFormat.WAV).map { soundBytes(it, 60 * s) }
        assertEquals(sizes.sorted(), sizes)
    }
}
