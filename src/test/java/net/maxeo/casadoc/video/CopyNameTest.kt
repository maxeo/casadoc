package net.maxeo.casadoc.video

import org.junit.Assert.assertEquals
import org.junit.Test

class CopyNameTest {
    private val names = CopyName({ "$it (copia)" }, { name, n -> "$name (copia $n)" })
    private val japanese = CopyName({ "$it（コピー）" }, { name, n -> "$name（コピー $n）" })

    @Test fun `la prima è copia, poi si contano`() {
        assertEquals("Mare (copia)", names.of("Mare", listOf("Mare")))
        assertEquals("Mare (copia 2)", names.of("Mare", listOf("Mare", "Mare (copia)")))
        assertEquals("Mare (copia 3)", names.of("Mare", listOf("Mare (copia 2)", "mare (COPIA)")))
    }

    @Test fun `la copia di una copia continua a contare`() {
        assertEquals("Mare (copia 2)", names.of("Mare (copia)", listOf("Mare", "Mare (copia)")))
        assertEquals("Mare (copia 3)", names.of("Mare (copia 2)", listOf("Mare", "Mare (copia)", "Mare (copia 2)")))
        assertEquals("海（コピー 2）", japanese.of("海（コピー）", listOf("海（コピー）")))
    }

    @Test fun `le altre parentesi e i nomi strani restano`() {
        assertEquals("Mare (2026) (copia)", names.of("Mare (2026)", listOf("Mare (2026)")))
        assertEquals(" (copia) (copia)", names.of(" (copia)", emptyList()))
        assertEquals("a\$1 (copia)", names.of("a\$1", emptyList()))
    }
}
