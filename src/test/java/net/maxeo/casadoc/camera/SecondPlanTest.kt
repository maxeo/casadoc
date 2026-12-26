package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class SecondPlanTest {
    private val uhd = Quality(3840, 2160, 30)
    private val hd60 = fullHd.copy(fps = 60)
    private val back = Lens("0", null, false, 90, 1280, 720, listOf(fullHd, hd60, uhd), .5f..5f, 6f)
    private val front = back.copy(id = "1", front = true, orientation = 270, qualities = listOf(fullHd))
    private val wide = back.copy(physical = "3", focal = 2f, qualities = listOf(fullHd))
    private val tele = back.copy(physical = "4", focal = 19f, qualities = listOf(fullHd))
    private val plan = CameraPlan(listOf(back, front), listOf(wide, tele), setOf(setOf("0", "1")))

    @Test fun laPrimaRestaQuellaCheSiVede() {
        assertEquals(listOf(back, front), plan.together(back, Duo.BACK_FRONT))
        assertEquals(listOf(front, back), plan.together(front, Duo.BACK_FRONT))
        assertEquals(listOf(back, tele), plan.together(back, Duo.WIDE_TELE))
        assertEquals(listOf(wide, tele), plan.together(wide, Duo.WIDE_TELE))
        assertNull(plan.together(front, Duo.WIDE_TELE))
        assertNull(plan.together(back.copy(id = "9"), Duo.BACK_FRONT))
    }

    @Test fun laCoppiaProntaTieneContoDiQuellaUsataEDiQuelleCheNonVanno() {
        assertEquals(Duo.BACK_FRONT, plan.standby(back, null, emptySet())!!.first)
        assertEquals(Duo.WIDE_TELE, plan.standby(back, Duo.WIDE_TELE, emptySet())!!.first)
        assertEquals(Duo.WIDE_TELE, plan.standby(back, null, setOf(Duo.BACK_FRONT))!!.first)
        assertEquals(Duo.BACK_FRONT, plan.standby(front, Duo.WIDE_TELE, emptySet())!!.first)
        assertNull(plan.standby(front, null, setOf(Duo.BACK_FRONT)))
        assertNull(CameraPlan(listOf(back, front), emptyList(), emptySet()).standby(back, null, emptySet()))
    }

    @Test fun ogniQualitaDiceSeValeAncheConDue() {
        val lenses = listOf(back, front)
        assertEquals(listOf(QualityChoice(fullHd, fullHd), QualityChoice(hd60, null), QualityChoice(uhd, fullHd)), qualityChoices(back, lenses, null))
        // il telefono toglie il 4K
        assertEquals(listOf(fullHd), qualityChoices(back, lenses, setOf(fullHd)).filter { it.second != null }.map { it.quality })
        // un sì del telefono non aggiunge quello che una fotocamera non registra
        assertNull(qualityChoices(back, lenses, setOf(fullHd, hd60, uhd))[1].second)
        assertTrue(qualityChoices(back, emptyList(), null).all { it.second == null })
        assertTrue(qualityChoices(back, lenses, emptySet()).all { it.second == null })
        assertEquals(listOf(QualityChoice(fullHd, fullHd)), qualityChoices(front, listOf(front, back), null))
    }

    @Test fun iTestiDeiLimitiDiconoCheCosaScegliere() {
        val only = qualityChoices(back, listOf(back, front), setOf(fullHd))
        assertEquals(fullHd, bestForTwo(only, uhd))
        assertEquals("4K" to "Full HD", qualityNames(uhd, fullHd))
        assertEquals("Full HD · 60" to "Full HD · 30", qualityNames(hd60, fullHd))
        assertNull(bestForTwo(qualityChoices(back, emptyList(), null), uhd))
        val both = qualityChoices(back, listOf(back, front.copy(qualities = listOf(fullHd, hd60))), setOf(fullHd, hd60))
        assertEquals(hd60, bestForTwo(both, uhd.copy(fps = 60)))
        assertEquals("HD", hd.size())
    }

    @Test fun accenderePassaDallaPreparazioneSpegnereDallaChiusura() {
        val state = SecondState()
        assertFalse(state.move(Second.STARTING))
        state.reset(Second.OFF)
        assertFalse(state.move(Second.STOPPING))
        assertTrue(state.move(Second.STARTING))
        assertFalse(state.move(Second.STARTING))
        assertTrue(state.move(Second.ON))
        assertFalse(state.move(Second.STARTING))
        assertTrue(state.move(Second.STOPPING))
        assertFalse(state.move(Second.ON))
        assertTrue(state.move(Second.OFF))
        assertFalse(state.move(Second.OFF))
        // un errore mentre si prepara
        assertTrue(state.move(Second.STARTING))
        assertTrue(state.move(Second.STOPPING))
        assertTrue(state.move(Second.GONE))
        assertFalse(Second.entries.any(state::move))
        // in anteprima basta un passo
        state.reset(Second.OFF)
        assertTrue(state.move(Second.ON))
        assertTrue(state.move(Second.OFF))
    }
}
