package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class RecordingTest {
    @Test fun orientamentoNelleQuattroPosizioni() {
        val positions = listOf(0, 90, 180, 270)
        assertEquals(listOf(90, 0, 270, 180), positions.map { recordingRotation(90, it, false) })
        assertEquals(listOf(270, 0, 90, 180), positions.map { recordingRotation(270, it, true) })
        assertEquals(listOf(0, 270, 180, 90), positions.map { recordingRotation(0, it, false) })
    }

    @Test fun laSecondaPartePrimaOSenzaMisura() {
        assertEquals(29_500L, secondOffset(9_000_029_500_000L, 9_000_000_000_000L))
        assertEquals(0L, secondOffset(10_000L, 10_000L))
        assertEquals(0L, secondOffset(0, 4_000_000L))
        assertEquals(0L, secondOffset(4_000_000L, 0))
    }

    @Test fun ilPiccoDelMicrofonoNonEsceDallaScala() {
        assertEquals(0f, amplitude(0), 0f)
        assertEquals(.5f, amplitude(16384), .0001f)
        assertEquals(1f, amplitude(32768), 0f)
    }
}
