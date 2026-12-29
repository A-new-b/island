package app.island.plus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedAdvanceTest {
    private val policy = FeedAdvance()
    private val tail = FeedAdvance.Tail("live-manual", 1, "b", "全部", "全部", "全部", "")
    private val top = FeedAdvance.Sample(tail, 2, 0, 0, 1)
    private val bottom = top.copy(firstIndex = 1, offset = 28, lastWorkIndex = 2)

    private fun drag(
        from: FeedAdvance.Sample? = top,
        to: FeedAdvance.Sample? = bottom,
        forward: Boolean = true
    ): Boolean {
        policy.begin(from)
        return policy.finish(to, forward) != null
    }

    @Test fun twoCardsAllowOneForwardContinuationAndNoAutomaticRetry() {
        var requests = 0
        // T03: V4's last >= count - 1 also accepted this reverse scroll.
        val reverse = bottom.copy(offset = 5)
        assertTrue(reverse.lastWorkIndex >= reverse.count - 1)
        repeat(3) {
            if (policy.finish(bottom, true) != null) requests++  // restoration, programmatic scroll, return
            if (drag(bottom, reverse, false)) requests++
        }
        assertEquals(0, requests)
        if (drag()) requests++
        repeat(5) {
            if (policy.finish(bottom, true) != null) requests++
            if (drag(bottom, top, false)) requests++
            if (drag()) requests++
        }
        assertEquals(1, requests)
    }

    @Test fun disabledOrCancelledDragCannotAuthorizeALaterScroll() {
        assertFalse(drag(null, bottom))
        assertFalse(drag(top, null))
        assertNull(policy.finish(bottom, true))
        policy.begin(top)
        policy.cancel()
        assertNull(policy.finish(bottom, true))
        assertTrue(drag())
        policy.cancel()
        assertFalse(drag())
    }

    @Test fun rejectStaleDirectionClampedOverscrollAndReversal() {
        assertFalse(drag(bottom, bottom))
        assertFalse(drag(bottom, bottom.copy(offset = 27)))
        assertFalse(drag(bottom, top.copy(offset = Int.MAX_VALUE, lastWorkIndex = 2)))
        assertFalse(drag(top, bottom, false))
        assertTrue(drag(bottom.copy(offset = 27), bottom))
    }

    @Test fun changingIndexCanMoveForwardEvenWhenPixelOffsetDecreases() {
        assertTrue(drag(top.copy(offset = Int.MAX_VALUE), bottom.copy(offset = 0)))
    }

    @Test fun headerAndShortFeedDoNotTriggerTooEarly() {
        assertFalse(drag(top, top.copy(offset = 2, lastWorkIndex = 0)))
        assertFalse(drag(top, top.copy(offset = 30)))
        assertTrue(drag())
        val single = top.copy(count = 1, lastWorkIndex = 0, tail = tail.copy(workId = "one"))
        assertFalse(drag(single, single.copy(offset = 10)))
        assertTrue(drag(single, single.copy(offset = 20, lastWorkIndex = 1)))
    }

    @Test fun longListRequiresAtMostOneUnseenWork() {
        val first = top.copy(count = 300)
        val middle = first.copy(firstIndex = 297, lastWorkIndex = 298)
        assertFalse(drag(first, middle))
        assertNull(policy.finish(middle.copy(lastWorkIndex = 299), true))
        assertTrue(drag(middle, middle.copy(offset = 4, lastWorkIndex = 299)))
    }

    @Test fun eachGestureAppliesOnlyToItsOriginalBatchAndConditions() {
        val changed = listOf(
            tail.copy(slot = "live-learn"), tail.copy(batch = 2), tail.copy(workId = "c"),
            tail.copy(source = "博客"), tail.copy(format = "图文"), tail.copy(topic = "摄影"),
            tail.copy(query = "街拍")
        )
        for (next in changed) assertFalse(drag(top, bottom.copy(tail = next)))
        assertFalse(drag(top, bottom.copy(count = 3)))
        assertTrue(drag())
        for (next in changed) {
            assertNull(policy.finish(bottom.copy(tail = next), true))
            assertTrue(drag(top.copy(tail = next), bottom.copy(tail = next)))
            assertFalse(drag()) // A -> B -> A does not discard the previous claim.
        }
    }

    @Test fun dragClampedAtTheLastCardCanOnlyUseLocalResults() {
        // Captured on AOSP 35. A 558 px forward drag stops with both flags cleared.
        val initial = FeedAdvance.Sample(tail, 6, 5, 13, 6)
        val end = initial.copy(offset = 571)
        policy.begin(initial)
        assertEquals(FeedAdvance.Trigger.LOCAL_ONLY, policy.finish(end, false, false, false))
        assertNull(policy.finish(end, false, false, false))
        // If nothing was cached, a later genuine forward drag may still claim this batch once.
        assertTrue(drag(initial, end))
        assertFalse(drag(initial, end))
        policy.begin(initial)
        assertNull(policy.finish(end, false, false, false))
    }

    @Test fun localFallbackNeedsForwardDistanceAndThePhysicalEnd() {
        policy.begin(top)
        assertNull(policy.finish(bottom, false, false, true))
        policy.begin(bottom)
        assertNull(policy.finish(bottom, false, false, false))
        policy.begin(bottom)
        assertNull(policy.finish(bottom.copy(offset = 1), false, false, false))
        policy.begin(top)
        assertNull(policy.finish(bottom, false, true, false))
        policy.begin(top)
        assertNull(policy.finish(bottom, true, true, false))
        val initial = top.copy(count = 6)
        policy.begin(initial)
        assertNull(policy.finish(initial.copy(firstIndex = 3, lastWorkIndex = 5), false, false, false))
        policy.begin(top)
        assertNull(policy.finish(bottom.copy(tail = tail.copy(batch = 2)), false, false, false))
        policy.begin(top)
        policy.cancel()
        assertNull(policy.finish(bottom, false, false, false))
    }

    @Test fun emptyOrInconsistentLayoutCannotSpendAnOpportunity() {
        val empty = top.copy(count = 0, lastWorkIndex = 0)
        assertFalse(drag(empty, empty.copy(offset = 1)))
        for (bad in listOf(
            bottom.copy(count = -1), bottom.copy(firstIndex = -1), bottom.copy(offset = -1),
            bottom.copy(firstIndex = 3), bottom.copy(lastWorkIndex = -1),
            bottom.copy(lastWorkIndex = 3), bottom.copy(tail = tail.copy(workId = " ")),
            bottom.copy(tail = tail.copy(slot = "")), bottom.copy(tail = tail.copy(batch = -1))
        )) {
            assertFalse(drag(bad.copy(firstIndex = 0, offset = 0), bad))
        }
        assertTrue(drag())
    }
}
