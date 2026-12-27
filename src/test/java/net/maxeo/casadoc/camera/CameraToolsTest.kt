package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class CameraToolsTest {
    private val back = Lens("0", null, false, 90, 1280, 720, listOf(fullHd), .5f..10f, 6f, lockable = true, steady = Steady.entries)
    private val front = back.copy(id = "1", front = true, zoomRange = 1f..1f, steady = listOf(Steady.OFF), lockable = false)
    private fun scene(photo: Boolean, lens: Lens? = back, burst: Boolean = false, hasFront: Boolean = true, level: Boolean = true) =
        ToolScene(photo, burst, lens, hasFront, level)

    @Test fun siMostraSoloQuelloCheIlTelefonoSaFare() {
        assertEquals(listOf(CameraTool.LOCK, CameraTool.GRID, CameraTool.LEVEL, CameraTool.MIRROR), cameraTools(scene(true)))
        assertEquals(CameraTool.entries - setOf(CameraTool.MIRROR, CameraTool.MODE, CameraTool.MANUAL, CameraTool.FULL), cameraTools(scene(false)))
        assertEquals(listOf(CameraTool.SPEED, CameraTool.TIMER, CameraTool.GRID), cameraTools(scene(false, front, level = false)))
        assertEquals(listOf(CameraTool.LOCK, CameraTool.GRID, CameraTool.LEVEL), cameraTools(scene(true, burst = true)))
        assertFalse(CameraTool.MIRROR in cameraTools(scene(true, hasFront = false)))
        assertTrue(cameraTools(scene(false, null)).isEmpty())
    }

    @Test fun leFunzioniDelTelefonoSoloDoveCiSono() {
        val rich = back.copy(modes = mapOf(PhotoMode.NIGHT to ModeSizes(FrameSize(1440, 1080), FrameSize(4000, 3000), true)),
            fullSize = FullSize(FrameSize(8160, 6144), true), manual = ManualLimits(null, null, White.entries, 0f))
        val added = listOf(CameraTool.MODE, CameraTool.MANUAL, CameraTool.FULL)
        assertTrue(cameraTools(scene(true, rich)).containsAll(added))
        // le pagine di un PDF si fotografano sempre allo stesso modo
        assertTrue(cameraTools(scene(true, rich, burst = true)).none { it in added })
        assertEquals(added, markedTools(scene(true, rich), ToolValues(mode = PhotoMode.NIGHT, full = true, manual = true)))
        assertEquals(listOf(CameraTool.SPEED), markedTools(scene(false), ToolValues(speed = Speed.Fast(1000))))
    }

    @Test fun sullImmagineRestaSoloQuelloCheCambiaIlRisultato() {
        assertTrue(markedTools(scene(false), ToolValues()).isEmpty())
        assertEquals(listOf(CameraTool.LOCK, CameraTool.SLOW_ZOOM), markedTools(scene(false), ToolValues(locked = true, slowZoom = 3)))
        val mirror = ToolValues(mirror = true)
        assertTrue(markedTools(scene(true), mirror).isEmpty())
        assertEquals(listOf(CameraTool.MIRROR), markedTools(scene(true, front), mirror))
        assertTrue(markedTools(scene(true, front, burst = true), mirror).isEmpty())
        assertEquals(listOf(CameraTool.STEADY), markedTools(scene(false), ToolValues(steady = Steady.STRONG)))
        // una scelta che questa fotocamera non ha vale come quella di sempre
        assertTrue(markedTools(scene(false, back.copy(steady = listOf(Steady.OFF, Steady.ON))), ToolValues(steady = Steady.STRONG)).isEmpty())
    }

    @Test fun lozoomParteDagliObiettiviVeri() {
        assertEquals(listOf(.52f, 1f, 2f, 5f), zoomSteps(listOf(1f, .52f, 4.6f), .5f..30f))
        assertEquals(listOf(.56f, 1f, 3f), zoomSteps(listOf(.5f, 3f), .56f..30f))
        assertEquals(listOf(1f), zoomSteps(emptyList(), 1f..1f))
        assertEquals(listOf(1f, 2f), zoomSteps(emptyList(), 1f..8f))
        // un tele fuori dall'intervallo non si offre
        assertEquals(listOf(1f, 2f), zoomSteps(listOf(5f), 1f..4f))
    }

    @Test fun fraUnObiettivoELAltroRestaAccesoQuelloDiPrima() {
        val steps = listOf(.5f, 1f, 2f, 5f)
        assertEquals(.5f, zoomStep(steps, .7f))
        assertEquals(1f, zoomStep(steps, 1.7f))
        assertEquals(5f, zoomStep(steps, 5f))
        assertEquals(.5f, zoomStep(steps, .4f))
        assertNull(zoomStep(emptyList(), 1f))
    }

    @Test fun laLuminositaNonSuperaDueDiaframmi() {
        assertEquals(-12..12, exposureRange(-24..24, 1 / 6f))
        assertEquals(-3..3, exposureRange(-3..3, 1 / 3f))
        assertEquals(0..0, exposureRange(0..0, 0f))
    }

    @Test fun leScelteGiranoETornanoAllaPrima() {
        assertEquals(listOf(3, 10, 0), listOf(0, 3, 10).map { TIMERS.after(it) })
        assertEquals(listOf(1, 3, 5, 0), SLOW_ZOOMS.map { SLOW_ZOOMS.after(it) })
    }

    @Test fun laLivellaGuardaLAngoloRettoPiuVicino() {
        assertEquals(Tilt(0f, true), LevelReader().read(0f, 9.8f))
        assertEquals(Tilt(0f, true), LevelReader().read(9.8f, 0f))
        val tilted = LevelReader().read(1.7f, 9.65f)!!
        assertEquals(10f, tilted.degrees, .1f)
        assertFalse(tilted.straight)
        assertNull(LevelReader().read(.5f, .5f))
    }

    @Test fun ilSegnoDellaLivellaNonLampeggiaSulBordo() {
        val reader = LevelReader()
        assertTrue(reader.read(0f, 9.8f)!!.straight)
        var last: Tilt? = null
        repeat(60) { last = reader.read(.22f, 9.8f) }
        assertTrue(last!!.degrees > 1f && last!!.straight)
        assertFalse(LevelReader().read(.22f, 9.8f)!!.straight)
    }
}
