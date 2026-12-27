package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class CameraModesTest {
    private val limits = ManualLimits(50..3200, 100_000L..30_000_000_000L, White.entries, 10f)
    private val last = Exposure(200, 10_000_000)

    private val normal = FrameSize(4080, 3072)

    @Test fun ilRallentatoreSoloDoveSensoreEdEncoderCiArrivano() {
        val offered = listOf(Quality(1280, 720, 240), Quality(1920, 1080, 120), Quality(1280, 720, 120), Quality(1920, 1080, 240), Quality(720, 480, 120))
        assertEquals(listOf(Quality(1920, 1080, 120), Quality(1280, 720, 240)), slowQualities(offered) { it.height == 720 || it.fps == 120 })
        assertTrue(slowQualities(offered) { false }.isEmpty())
        assertEquals(listOf(Speed.Normal, Speed.Fast(500), Speed.Fast(1000), Speed.Fast(2000), Speed.Fast(5000)), speeds(emptyList()))
        assertEquals(Speed.Slow(120), speeds(listOf(Quality(1920, 1080, 120)))[1])
    }

    @Test fun laDurataDelVideoFinito() {
        assertEquals(40.0, Speed.Slow(120).played(10), .001)
        assertEquals(2.0, Speed.Fast(1000).played(60), .001)
        assertEquals(10.0, Speed.Normal.played(10), .001)
        assertEquals(listOf(1, 8, 15, 150), listOf(Speed.Normal, Speed.Slow(240), Speed.Fast(500), Speed.Fast(5000)).map { it.times })
    }

    @Test fun quelloLasciatoAdAutoCompensaLAltro() {
        assertNull(Manual().exposure(last, limits))
        assertEquals(Exposure(800, 2_500_000), Manual(iso = 800).exposure(last, limits))
        assertEquals(Exposure(100, 20_000_000), Manual(time = 20_000_000).exposure(last, limits))
        assertEquals(Exposure(3200, 100_000), Manual(iso = 9000, time = 1).exposure(last, limits))
        assertNull(Manual(iso = 100).exposure(last, limits.copy(iso = null)))
    }

    @Test fun oltreIlSensoreSiAmplifica() {
        assertEquals(400 to 100, amplified(400, 48..1142))
        assertEquals(1142 to 560, amplified(6400, 48..1142))
        assertEquals(48 to 100, amplified(20, 48..1142))
        assertEquals(Exposure(4000, 500_000), Manual(time = 500_000).exposure(last, limits.copy(iso = 48..18260, sensor = 48..1142)))
    }

    @Test fun nelVideoIlTempoStaDentroIlFotogramma() {
        assertEquals(33_333_333L, Manual(time = 1_000_000_000).exposure(last, limits, 33_333_333)!!.time)
        assertEquals(1_000_000_000L / 30, timeSteps(limits.time!!, 33_333_333).last())
    }

    @Test fun iPassiSonoQuelliDelleMacchineFotografiche() {
        assertEquals(listOf(50, 100, 200, 400, 800, 1600, 3200), isoSteps(50..3200))
        assertEquals(125, fraction(8_000_000))
        assertNull(fraction(2_000_000_000))
    }

    @Test fun laRisoluzionePienaSoloSeCambiaDavvero() {
        val full = FrameSize(8160, 6144)
        assertEquals(full, fullSize(listOf(normal, full), normal))
        assertNull(fullSize(listOf(normal, FrameSize(4200, 3100)), normal))
    }

    private val lens = Lens("0", null, false, 90, 1280, 960, listOf(fullHd), .5f..10f, 5f, normal, flash = true, lockable = true, exposure = -6..6,
        steady = Steady.entries, modes = mapOf(PhotoMode.NIGHT to ModeSizes(FrameSize(1440, 1080), FrameSize(4000, 3000), false)),
        fullSize = FullSize(FrameSize(8160, 6144), true), manual = limits)

    @Test fun conUnElaborazioneRestaSoloQuelloCheFunziona() {
        val night = lens.shaped(PhotoMode.NIGHT, full = true)
        assertEquals(FrameSize(4000, 3000), night.jpeg)
        assertEquals(1440, night.previewWidth)
        assertEquals(1f..1f, night.zoomRange)
        assertFalse(night.flash || night.lockable || night.atFull)
        assertNull(night.manual)
        // un'elaborazione che non c'è lascia la foto di sempre
        assertEquals(lens, lens.shaped(PhotoMode.PORTRAIT))
        assertTrue(lens.shaped(full = true).atFull)
        assertTrue(lens.shaped(speed = Speed.Slow(120)).steady.isEmpty())
        assertEquals(lens, lens.shaped(speed = Speed.Fast(1000)))
    }

    @Test fun laFotoDuranteLaRipresaNonSuperaIlVideo() {
        val sizes = listOf(normal, FrameSize(3840, 2160), FrameSize(1920, 1080), FrameSize(1280, 720))
        assertEquals(listOf(FrameSize(1920, 1080), FrameSize(1280, 720)), snapSizes(sizes, fullHd))
        assertTrue(snapSizes(listOf(normal), fullHd).isEmpty())
    }

    @Test fun conPocaMemoriaLaFotoSiRitoccaPiuPiccola() {
        assertEquals(1, decodeStep(12_000_000, 1L shl 30))
        assertEquals(2, decodeStep(50_000_000, 200L shl 20))
        assertEquals(0, burstRoom(100L shl 20))
        assertEquals(MOST, burstRoom(100L shl 30))
    }
}
