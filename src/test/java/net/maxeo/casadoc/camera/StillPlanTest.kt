package net.maxeo.casadoc.camera

import net.maxeo.casadoc.CameraTarget
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StillPlanTest {
    @Test fun sceglieIlJpegQuattroTerziPiuGrandeEntroIlLimite() {
        val wanted = FrameSize(4608, 3456)
        assertEquals(wanted, jpegSize(listOf(FrameSize(5120, 3840), FrameSize(4096, 3072), wanted, FrameSize(5200, 2925))))
        assertEquals(FrameSize(1920, 1080), jpegSize(listOf(FrameSize(1920, 1080), FrameSize(1280, 720))))
        assertNull(jpegSize(listOf(FrameSize(5120, 3840))))
    }

    @Test fun anteprimaQuattroTerziEntro1280QuandoDisponibile() {
        val wanted = FrameSize(1280, 960)
        assertEquals(wanted, photoPreview(listOf(FrameSize(1280, 720), FrameSize(1600, 1200), FrameSize(640, 480), wanted)))
        assertNull(photoPreview(listOf(FrameSize(1280, 720))))
    }

    @Test fun orientamentoConSensoriOppostiEQuattroRotazioni() {
        val rotations = listOf(0, 90, 180, 270)
        assertEquals(listOf(90, 0, 270, 180), rotations.map { recordingRotation(90, it, false) })
        assertEquals(listOf(270, 0, 90, 180), rotations.map { recordingRotation(270, it, true) })
    }

    @Test fun scattoNonParteDueVolteDuranteIlSalvataggio() {
        val state = CaptureState()
        assertFalse(state.move(Phase.SHOOTING))
        assertTrue(state.move(Phase.OPENING))
        assertTrue(state.move(Phase.PREVIEW))
        assertTrue(state.move(Phase.SHOOTING))
        assertFalse(state.move(Phase.SHOOTING))
        assertFalse(state.move(Phase.STARTING))
        assertTrue(state.move(Phase.PREVIEW))
    }

    @Test fun allegatoConfermatoTornaAlDocumentoDopoIlRipristino() {
        val file = File("picture.jpg")
        val live = CameraRequest(CameraOwner.ATTACHMENT, file, "document")
        assertTrue(live.captured(file))
        assertFalse(live.captured(File("old.jpg")))
        val restored = CameraRequest.decode(live.next(CameraStep.REVIEW)!!.encode())!!
        assertEquals("document", restored.document)
        assertEquals(CameraTarget.Photo(file), restored.target)
        assertTrue(restored.result(true))
        assertFalse(restored.result(false))
        assertFalse(restored.captured(file))
        assertEquals(live, restored.next(CameraStep.LIVE))
    }

    @Test fun riservaRipristinataRiceveRisultatoUnaSolaVolta() {
        val live = CameraRequest(CameraOwner.NEW_VIDEO, File("recording.mp4"))
        assertFalse(live.result(true))
        assertNull(live.next(CameraStep.EXTERNAL))
        val fallback = live.next(CameraStep.FALLBACK)!!
        assertFalse(fallback.result(true))
        val external = CameraRequest.decode(fallback.next(CameraStep.EXTERNAL)!!.encode())!!
        assertTrue(external.result(true))
        assertFalse(external.result(false))
        assertNull(external.next(CameraStep.EXTERNAL))
    }

    @Test fun rafficaRitrovaNumeroUltimaPaginaEProssimoScatto() {
        val first = File("first.jpg")
        val next = File("next.jpg")
        val request = CameraRequest(CameraOwner.PAGES, first).withPage(next)
        val restored = CameraRequest.decode(request.encode())!!
        assertEquals(1, restored.pagesTaken)
        assertEquals(first, restored.lastPage)
        assertTrue(restored.captured(next))
        assertFalse(restored.captured(first))
    }

    @Test fun indietroDuranteRipresaApreIlProgettoAppenaSalvato() {
        val exit = ProjectExit("first")
        exit.leave()
        assertTrue(exit.leaving)
        assertEquals("first", exit.project)
        assertNull(exit.newest)
        exit.saved("new")
        assertEquals("new", exit.project)
        assertEquals("new", exit.newest)
        assertNull(ProjectExit(null).project)
    }
}
