package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class PartnerPlacementTest {
    @Test fun noOverlapWithLongReasonsOrActionsAtLargeType() {
        val text = listOf(83..638, 928..1530)
        for (y in 0..790) {
            val next = PartnerPlacement.unobstructed(y, 790, 98, text)
            assertTrue(next in 638..790)
        }
        assertEquals(-1, PartnerPlacement.unobstructed(300, 745, 98, listOf(-10..900)))
    }

    @Test fun clearsSavedMoreButtonAndPreservesGoodPositions() {
        val actions = listOf(630..740)
        assertEquals(740, PartnerPlacement.top(646, 1059, 98, actions))
        assertEquals(420, PartnerPlacement.top(420, 1059, 98, actions))
        assertEquals(532, PartnerPlacement.top(590, 1059, 98, actions))
    }

    @Test fun fitsAroundMultipleRowsOrKeepsAnOnScreenFallback() {
        assertEquals(0, PartnerPlacement.top(-10, 40, 52, listOf(0..100)))
        val rows = listOf(0..145, 320..380, 470..540)
        for (y in 0..500) {
            val v = PartnerPlacement.top(y, 500, 52, rows)
            assertTrue(v in 0..500)
            assertTrue(rows.none { v < it.last && v + 52 > it.first })
        }
    }
}
