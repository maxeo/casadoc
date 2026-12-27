package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class CameraPlanTest {
    private val uhd = Quality(3840, 2160, 30)
    private val hd60 = fullHd.copy(fps = 60)
    private val back = Lens("0", null, false, 90, 1280, 720, listOf(fullHd, hd60, uhd), .5f..5f, 6f)
    private val front = back.copy(id = "1", front = true, orientation = 270, qualities = listOf(fullHd))
    private val cameras = listOf(back, front)
    private val sizes = setOf(1920 to 1080, 3840 to 2160)

    @Test fun servonoMisuraProfiloEdEncoder() {
        fun available(
            outputs: Set<Pair<Int, Int>> = sizes,
            profile: (Int) -> Boolean = { true },
            encoder: (Int, Int, Int) -> Boolean = { _, _, _ -> true },
        ) = supportedQualities(outputs, setOf(30), profile, { _, _ -> 33_333_334L }, encoder)

        assertEquals(listOf(fullHd, uhd), available())
        assertEquals(listOf(fullHd), available(setOf(1280 to 720, 1920 to 1080)))
        assertEquals(listOf(fullHd), available(profile = { it == 1080 }))
        assertEquals(listOf(uhd), available(encoder = { width, _, _ -> width == 3840 }))
    }

    @Test fun hdComeRiservaSeNonCeUnaQualitaSuperiore() {
        val sizes = setOf(1280 to 720, 1920 to 1080)
        fun available(encoder: (Int, Int, Int) -> Boolean) =
            supportedQualities(sizes, setOf(30), { true }, { _, _ -> 33_333_334L }, encoder)

        assertEquals(listOf(fullHd), available { _, _, _ -> true })
        assertEquals(listOf(hd), available { width, _, _ -> width == 1280 })
        assertTrue(available { _, _, _ -> false }.isEmpty())
    }

    @Test fun sessantaSoloConFrequenzaEDurataCompatibili() {
        fun available(nanos: Long, rates: Set<Int> = setOf(30, 60)) =
            supportedQualities(setOf(1920 to 1080), rates, { true }, { _, _ -> nanos }, { _, _, _ -> true })

        assertEquals(listOf(fullHd, hd60), available(16_666_667))
        assertEquals(listOf(fullHd), available(16_666_667, setOf(30)))
        assertEquals(listOf(fullHd), available(0))
        assertEquals(listOf(fullHd), available(33_333_334))
        assertTrue(available(40_000_000).isEmpty())
    }

    @Test fun dietroEDavantiRichiedonoLoStessoInsiemeConcorrenteEFullHd() {
        val split = setOf(setOf("0", "2"), setOf("1", "2"))
        assertTrue(CameraPlan(cameras, emptyList(), split).pairs.isEmpty())
        val together = setOf(setOf("1", "0"))
        val unsupported = front.copy(qualities = listOf(uhd))
        assertTrue(CameraPlan(listOf(back, unsupported), emptyList(), together).pairs.isEmpty())
        assertEquals(mapOf(Duo.BACK_FRONT to cameras), CameraPlan(cameras, emptyList(), together).pairs)
    }

    @Test fun undeclaredPairIsOnlyAGuess() {
        val guess = CameraPlan(cameras, emptyList(), emptySet(), undeclared = true)
        assertEquals(mapOf(Duo.BACK_FRONT to cameras), guess.pairs)
        assertEquals(setOf(Duo.BACK_FRONT), guess.guessed)
        assertNull(guess.standby(back, null, guess.guessed))
        assertTrue(CameraPlan(cameras, emptyList(), setOf(setOf("0", "1")), undeclared = true).guessed.isEmpty())
        assertTrue(CameraPlan(listOf(back), emptyList(), emptySet(), undeclared = true).pairs.isEmpty())
    }

    @Test fun sceglieLeFocaliEstremeDellaStessaFotocamera() {
        val wide = back.copy(physical = "3", focal = 2f)
        val middle = back.copy(physical = "2")
        val tele = back.copy(physical = "4", focal = 19f)
        val other = tele.copy(id = "5", physical = "6", focal = 24f)
        val slow = wide.copy(physical = "7", focal = 1f, qualities = emptyList())
        fun pairs(vararg physical: Lens) = CameraPlan(cameras, physical.toList(), emptySet()).pairs

        assertTrue(pairs(wide, other, slow).isEmpty())
        assertTrue(pairs(wide, wide.copy(physical = "8")).isEmpty())
        assertEquals(mapOf(Duo.WIDE_TELE to listOf(wide, tele)), pairs(middle, tele, wide, other, slow, tele.copy(physical = "6")))
    }

    @Test fun ilSecondoVideoPuoScendereInFullHdMaNonCambiareFrequenza() {
        assertEquals(back.qualities, qualitiesFor(listOf(back)))
        assertEquals(listOf(fullHd, uhd), qualitiesFor(cameras))
        assertEquals(listOf(uhd, fullHd), tracksFor(cameras, uhd))
        assertEquals(listOf(uhd, uhd), tracksFor(listOf(back, front.copy(qualities = listOf(fullHd, uhd))), uhd))
    }

    @Test fun tastiZoomSoloNellIntervalloInclusiGliEstremi() {
        assertEquals(listOf(.5f, 1f, 2f), back.zoomButtons)
        assertEquals(listOf(.5f, 1f, 2f, 5f), back.copy(magnifications = listOf(.5f, 5f)).zoomButtons)
        assertEquals(listOf(.56f, 1f, 2f), back.copy(zoomRange = .56f..4.99f).zoomButtons)
        assertEquals(listOf(1f), front.copy(zoomRange = 1f..1f).zoomButtons)
    }

    @Test fun unaRipresaDevePassareDalSalvataggioPrimaDiChiudere() {
        val state = CaptureState()
        assertFalse(state.move(Phase.STARTING))
        assertEquals(Phase.CLOSED, state.phase)
        assertTrue(state.move(Phase.OPENING))
        assertTrue(state.move(Phase.PREVIEW))
        assertTrue(state.move(Phase.STARTING))
        assertFalse(state.move(Phase.STARTING))
        assertTrue(state.move(Phase.RECORDING))
        assertFalse(state.move(Phase.CLOSED))
        assertFalse(state.move(Phase.OPENING))
        assertEquals(Phase.RECORDING, state.phase)
        assertTrue(state.move(Phase.SAVING))
        assertFalse(state.move(Phase.SAVING))
        assertTrue(state.move(Phase.CLOSED))
    }

    @Test fun distingueAvvioLentoDaFotogrammiBloccati() {
        assertFalse(frameStalled(900, 0, 5899))
        assertTrue(frameStalled(900, 0, 5900))
        assertFalse(frameStalled(900, 5900, 8399))
        assertTrue(frameStalled(900, 5900, 8400))
    }

    @Test fun fermaPrimaDiEsaurireLoSpazio() {
        val reserve = 128L * 1024 * 1024
        assertNull(interruption(false, false, reserve))
        assertEquals(Interruption.SPACE, interruption(false, false, reserve - 1))
        assertEquals(Interruption.CALL, interruption(false, true, reserve))
        assertEquals(Interruption.HEAT, interruption(true, false, reserve))
    }

    @Test fun riapreDopoCambioCameraOAvvioFallito() {
        val state = CaptureState()
        for (next in listOf(Phase.OPENING, Phase.PREVIEW, Phase.OPENING, Phase.PREVIEW, Phase.STARTING, Phase.CLOSED)) {
            assertTrue(state.move(next))
        }
        assertFalse(state.move(Phase.RECORDING))
        assertTrue(state.move(Phase.OPENING))
        assertTrue(state.move(Phase.PREVIEW))
    }
}
