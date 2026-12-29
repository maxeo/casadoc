package net.maxeo.casadoc.content

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryBudgetTest {
    private val before = MemoryBudget.heapMb

    @After fun restore() {
        MemoryBudget.heapMb = before
    }

    @Test fun givesLessOnSmallPhones() {
        for ((heap, cells) in listOf(96 to 250_000, 128 to 250_000, 191 to 250_000, 192 to 500_000, 255 to 500_000, 256 to 1_000_000, 512 to 1_000_000)) {
            MemoryBudget.heapMb = heap
            assertEquals("$heap MB", cells, MemoryBudget.cells(1_000_000))
        }
    }
}
