package app.island.plus

import org.junit.Assert.*
import org.junit.Test

class CardPositionTest {
    private val keys = listOf("@head", "coffee", "book", "ai")
    private val origin = Anchor("@head", 0, 134, "book")

    @Test fun returnOnAShortWideDisplayKeepsTheOpenedWorkInsteadOfTheOldHeader() {
        assertEquals(Anchor("book", 2, 0, "book", wide = true), origin.inLayout(keys, wide = true))
        // Reading the rotated layout must not replace the original checkpoint.
        assertEquals(origin, origin.inLayout(keys, wide = false))
    }

    @Test fun changingBackToPortraitPrefersTheSelectedCardToAnEarlierNeighbour() {
        val opened = Anchor("coffee", 1, 270, "ai", wide = true)
        assertEquals(Anchor("ai", 3, 0, "ai"), opened.inLayout(keys, wide = false))
        val reorder = listOf("@head", "book", "ai", "coffee")
        assertEquals(opened.copy(index = 3), opened.inLayout(reorder, wide = true))
    }

    @Test fun plainRotationDoesNotCarryADeepPixelOffsetIntoADifferentHeightCard() {
        val anchor = Anchor("coffee", 1, 530)
        assertEquals(Anchor("coffee", 1, wide = true), anchor.inLayout(keys, wide = true))
        assertEquals(anchor, anchor.inLayout(keys, wide = false))
        val gone = Anchor("missing", 23, 950, "removed")
        assertEquals(Anchor("ai", 3, wide = true), gone.inLayout(keys, wide = true))
        assertEquals(Anchor("@head", wide = true), gone.inLayout(listOf("@head"), wide = true))
    }

    @Test fun wideCheckpointsRoundTripAndExistingPortraitRecordsNeedNoRewrite() {
        val old = Snapshot("sample-manual", """{"home":{"key":"@head","offset":134,"opened":"book"}}""")
        val loaded = LocalFormat.decode(listOf(old))
        assertEquals(origin, loaded.profile.home)
        val wide = Anchor("coffee", 1, 42, "book", wide = true)
        val updated = loaded.update(loaded.profile.copy(
            saved = wide, relatedReturn = RelatedReturn(listOf(Demo.items.first()), wide, "全部")
        ))
        val restored = LocalFormat.decode(LocalFormat.encode(updated))
        assertEquals(updated, restored)
        assertEquals(wide, restored.profile.relatedReturn!!.anchor)
        assertEquals(Anchor("book", 2, 0, "book"), restored.profile.saved.inLayout(keys, false))
    }
}
